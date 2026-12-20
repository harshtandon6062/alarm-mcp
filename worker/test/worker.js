// The production Worker on a clock that tests can move forward.
import { connection } from "../src/connection.js";
import worker from "../src/index.js";
import { Commands as Production } from "../src/commands.js";
import { Pairing as Codes } from "../src/pairing.js";

const real = Date.now.bind(Date);
let skipped = 0;
Date.now = () => real() + skipped;
const logs = [];
console.log = (...args) => logs.push(args);

export class Commands extends Production {
  constructor(ctx, env) {
    super(ctx, env);
    // workerd keeps its own time, so it gets the real instant to wait for.
    const { storage } = ctx;
    const setAlarm = storage.setAlarm.bind(storage);
    storage.setAlarm = (at) => setAlarm(at - skipped);
  }
  async alarm(info) {
    this.running = true;
    try {
      await super.alarm?.(info);
    } finally {
      this.running = false;
      // Lets a test wait until the wake-up it moved the clock to has ended,
      // push included, however slow the runner is (#108).
      this.finished = (this.finished ?? 0) + 1;
    }
  }
  // Advance retry tests only to actual pushes, not storage-only maintenance.
  async remaining() {
    const at = await this.ctx.storage.getAlarm();
    const finished = this.finished ?? 0;
    // Whether the timer is due but has not run yet, cleanup included (#95).
    const due = at !== null && at <= real();
    if (this.running) return { wait: "running", finished, due };
    if (this.wakeUpAt() === null) return { wait: null, finished, due };
    return { wait: at === null ? null : at - real(), finished, due };
  }
  // What the Worker still keeps of each request's details, for checks on retention (#19).
  stored() {
    return Object.fromEntries(
      ["requests", "updates"].map((table) => [
        table,
        this.sql
          .exec(`SELECT request_id,payload FROM ${table} ORDER BY rowid`)
          .toArray(),
      ]),
    );
  }
  // Which saved values and request details remain, for checks after the last
  // assistant goes (#21).
  kept() {
    const rows = (table) =>
      this.sql
        .exec(
          `SELECT request_id,${table === "cancels" ? "NULL AS payload" : "payload"},key,digest FROM ${table} ORDER BY rowid`,
        )
        .toArray()
        .map(({ request_id, payload, key, digest }) => ({
          request_id,
          payload,
          key,
          digest: digest === null ? null : "kept",
        }));
    return {
      saved: [...this.ctx.storage.kv.list()].map(([name]) => name).sort(),
      requests: rows("requests"),
      updates: rows("updates"),
      cancels: rows("cancels"),
    };
  }
  // Runs one housekeeping pass and reports the SQLite rows it read, and which
  // helper rows (receipts offered, settlement times, targets) remain, for the
  // free-tier capacity checks.
  housekeeping() {
    const exec = this.sql.exec;
    let read = 0;
    const cursors = [];
    this.sql.exec = (...args) => {
      const cursor = exec.apply(this.sql, args);
      cursors.push(cursor);
      return cursor;
    };
    try {
      this.housekeep();
    } finally {
      this.sql.exec = exec;
    }
    for (const cursor of cursors) read += cursor.rowsRead;
    const ids = (table) =>
      this.sql
        .exec(`SELECT request_id FROM ${table} ORDER BY request_id`)
        .toArray()
        .map(({ request_id }) => request_id);
    return {
      read,
      requests: ids("requests"),
      offered: ids("offered"),
      ended: ids("ended"),
    };
  }
  // Makes the installation look as if it was paired before #95 recorded the
  // phone's contacts.
  forgetContact() {
    this.ctx.storage.kv.delete("contact");
  }
  // Whether the installation keeps nothing at all: no saved value and no row
  // in any table, for the checks on abandoned installations (#95).
  nothingKept() {
    if ([...this.ctx.storage.kv.list()].length) return false;
    const tables = this.sql
      .exec(
        "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '_cf_%'",
      )
      .toArray();
    return tables.every(
      ({ name }) =>
        this.sql.exec(`SELECT 1 FROM "${name}" LIMIT 1`).toArray().length === 0,
    );
  }
  async skip(ms) {
    const at = await this.ctx.storage.getAlarm();
    skipped += ms;
    if (at !== null) await this.ctx.storage.setAlarm(at - ms + skipped);
  }
}

export class Pairing extends Codes {
  // Which pairing codes the Worker still holds, for checks that a replaced
  // code goes back into use (#109).
  held() {
    return this.sql
      .exec("SELECT code FROM phones ORDER BY code")
      .toArray()
      .map(({ code }) => code);
  }
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    // Production buffers uploads before routing. Pause the phone handler's
    // JSON read instead, so a disconnect can finish while it awaits the body.
    if (request.headers.has("x-test-delay-json")) {
      const read = request.json.bind(request);
      request.json = async () => {
        await fetch("https://fixture.example/reading");
        return read();
      };
      return connection.fetch(request, env, ctx);
    }
    if (url.pathname === "/test/logs") return Response.json(logs.splice(0));
    if (url.pathname === "/test/stored")
      return Response.json(
        await env.COMMANDS.getByName(
          url.searchParams.get("installation"),
        ).stored(),
      );
    if (url.pathname === "/test/kept")
      return Response.json(
        await env.COMMANDS.getByName(
          url.searchParams.get("installation"),
        ).kept(),
      );
    if (url.pathname === "/test/nothing-kept")
      return Response.json(
        await env.COMMANDS.getByName(
          url.searchParams.get("installation"),
        ).nothingKept(),
      );
    if (url.pathname === "/test/forget-contact")
      return Response.json(
        await env.COMMANDS.getByName(
          url.searchParams.get("installation"),
        ).forgetContact(),
      );
    if (url.pathname === "/test/codes")
      return Response.json(await env.PAIRING.getByName("codes").held());
    if (url.pathname === "/test/housekeeping")
      return Response.json(
        await env.COMMANDS.getByName(
          url.searchParams.get("installation"),
        ).housekeeping(),
      );
    if (url.pathname !== "/test/clock") return worker.fetch(request, env, ctx);
    const { installation, skip, total } = await request.json();
    if (total !== undefined) skipped = total;
    if (!installation) return Response.json(null);
    const commands = env.COMMANDS.getByName(installation);
    if (skip) await commands.skip(skip);
    return Response.json(await commands.remaining());
  },
};
