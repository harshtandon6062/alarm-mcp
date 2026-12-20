// Counts the Cloudflare resources the production Worker uses, for the
// free-tier capacity review. It wraps the production code without changing it:
// Worker requests, OAuth KV operations, Durable Object requests (each RPC call
// and alarm), SQLite rows read and written (cursor counters, plus the
// documented one row per key-value get/put/delete and per setAlarm), outbound
// subrequests and the wall-clock time each Durable Object spends active.
// GET /meter returns the counters and resets them.
import worker from "../src/index.js";
import { Commands as ProductionCommands } from "../src/commands.js";
import { Pairing as ProductionPairing } from "../src/pairing.js";

const fresh = () => ({
  worker_requests: 0,
  worker_paths: {},
  kv: { get: 0, put: 0, delete: 0, list: 0 },
  kv_puts: {},
  do_requests: 0,
  do_calls: {},
  do_alarms: 0,
  sql_rows_read: 0,
  sql_rows_written: 0,
  kv_api_rows_read: 0,
  kv_api_rows_written: 0,
  set_alarm_rows_written: 0,
  constructors: 0,
  subrequests: {},
  active_ms: 0,
  rows_by_call: {},
  statements: {},
});
let current = "constructor";
const byCall = (field, n = 1) => {
  const entry = (counters.rows_by_call[current] ??= { read: 0, written: 0 });
  entry[field] += n;
};
let counters = fresh();
const cursors = [];
const bump = (map, key) => (map[key] = (map[key] ?? 0) + 1);

const realFetch = globalThis.fetch;
globalThis.fetch = (input, init) => {
  bump(counters.subrequests, new URL(input.url ?? input).host);
  return realFetch(input, init);
};

function meterStorage(ctx) {
  const { storage } = ctx;
  const exec = storage.sql.exec.bind(storage.sql);
  storage.sql.exec = (...args) => {
    const cursor = exec(...args);
    cursors.push([
      cursor,
      current,
      String(args[0]).replace(/\s+/g, " ").slice(0, 110),
    ]);
    return cursor;
  };
  const { kv } = storage;
  for (const [method, field] of [
    ["get", "kv_api_rows_read"],
    ["put", "kv_api_rows_written"],
    ["delete", "kv_api_rows_written"],
  ]) {
    const original = kv[method].bind(kv);
    kv[method] = (...args) => {
      counters[field]++;
      byCall(method === "get" ? "read" : "written");
      return original(...args);
    };
  }
  for (const method of ["setAlarm", "deleteAlarm"]) {
    const original = storage[method].bind(storage);
    storage[method] = (...args) => {
      counters.set_alarm_rows_written++;
      byCall("written");
      return original(...args);
    };
  }
}

// Wall-clock time while any call is running in an object, shared by concurrent
// calls as Cloudflare bills it.
function meterClass(Production) {
  class Metered extends Production {
    constructor(ctx, env) {
      meterStorage(ctx);
      counters.constructors++;
      super(ctx, env);
      this.depth = 0;
    }
  }
  for (const name of Object.getOwnPropertyNames(Production.prototype)) {
    if (name === "constructor") continue;
    const original = Production.prototype[name];
    if (typeof original !== "function") continue;
    Metered.prototype[name] = function (...args) {
      if (name === "alarm") counters.do_alarms++;
      if (this.depth++ === 0) {
        this.since = Date.now();
        current = Production.name + "." + name;
      }
      const end = () => {
        if (--this.depth === 0) counters.active_ms += Date.now() - this.since;
      };
      let result;
      try {
        result = original.apply(this, args);
      } catch (error) {
        end();
        throw error;
      }
      if (result instanceof Promise) return result.finally(end);
      end();
      return result;
    };
  }
  return Metered;
}
export const Commands = meterClass(ProductionCommands);
export const Pairing = meterClass(ProductionPairing);

function meterNamespace(namespace, label) {
  return new Proxy(namespace, {
    get(target, property) {
      const value = Reflect.get(target, property);
      if (property !== "getByName") return value?.bind?.(target) ?? value;
      return (name) => {
        const stub = target.getByName(name);
        return new Proxy(stub, {
          get(stubTarget, method) {
            const call = Reflect.get(stubTarget, method);
            if (typeof call !== "function") return call;
            return (...args) => {
              counters.do_requests++;
              bump(counters.do_calls, label + "." + String(method));
              return Reflect.apply(call, stubTarget, args);
            };
          },
        });
      };
    },
  });
}

function meterKv(namespace) {
  return new Proxy(namespace, {
    get(target, property) {
      const value = Reflect.get(target, property);
      if (typeof value !== "function") return value;
      return (...args) => {
        if (property === "getWithMetadata") counters.kv.get++;
        else if (property in counters.kv) counters.kv[property]++;
        if (property === "put")
          bump(counters.kv_puts, String(args[0]).split(":")[0]);
        return Reflect.apply(value, target, args);
      };
    },
  });
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (url.pathname === "/meter") {
      // Cursors finish counting once their statement has run to completion.
      for (const [cursor, call, text] of cursors.splice(0)) {
        const st = (counters.statements[text] ??= {
          runs: 0,
          read: 0,
          written: 0,
        });
        st.runs++;
        st.read += cursor.rowsRead;
        st.written += cursor.rowsWritten;
        counters.sql_rows_read += cursor.rowsRead;
        counters.sql_rows_written += cursor.rowsWritten;
        const entry = (counters.rows_by_call[call] ??= { read: 0, written: 0 });
        entry.read += cursor.rowsRead;
        entry.written += cursor.rowsWritten;
      }
      const result = counters;
      counters = fresh();
      return Response.json(result);
    }
    counters.worker_requests++;
    bump(counters.worker_paths, url.pathname);
    const metered = {
      ...env,
      OAUTH_KV: meterKv(env.OAUTH_KV),
      COMMANDS: meterNamespace(env.COMMANDS, "Commands"),
      PAIRING: meterNamespace(env.PAIRING, "Pairing"),
    };
    return worker.fetch(request, metered, ctx);
  },
};
