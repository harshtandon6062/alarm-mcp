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
    if (this.running) return { wait: "running", finished };
    if (this.wakeUpAt() === null) return { wait: null, finished };
    return { wait: at === null ? null : at - real(), finished };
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
    if (url.pathname === "/test/codes")
      return Response.json(await env.PAIRING.getByName("codes").held());
    if (url.pathname !== "/test/clock") return worker.fetch(request, env, ctx);
    const { installation, skip, total } = await request.json();
    if (total !== undefined) skipped = total;
    if (!installation) return Response.json(null);
    const commands = env.COMMANDS.getByName(installation);
    if (skip) await commands.skip(skip);
    return Response.json(await commands.remaining());
  },
};
