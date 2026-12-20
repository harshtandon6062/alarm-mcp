// Measures what each user action costs on Cloudflare, for the free-tier capacity
// review. Run from worker/: WORKER_ENTRY=test/meter.js node test/meter.measure.js
// Local workerd, SQLite and KV only; Google sign-in and FCM are intercepted.
import {
  connect,
  rpc,
  phone,
  form,
  initialize,
  dispose,
  google,
  send,
} from "./client.js";

const meter = async () => (await send("/meter")).json();
const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

// A phone that answers every wake-up as the app does: DeliveryWorker sends
// receipts, fetches, applies, sends receipts and the list; a changed list then
// makes SnapshotWorker fetch and send the list again.
let client;
let answering = true;
let inFlight = 0;
let lastActivity = Date.now();
const alarms = new Map();
let version = 0;
async function syncList(as_of) {
  return phone(client.key, "sync", {
    version: ++version,
    as_of,
    alarms: [...alarms.values()],
  });
}
async function contact() {
  const reply = await (await phone(client.key, "fetch")).json();
  let changed = false;
  for (const command of reply.commands) {
    const applied_at = new Date().toISOString();
    const { operation, request_id, alarm_id, sequence } = command;
    if (operation === "set_alarm") {
      alarms.set(alarm_id, {
        alarm_id,
        revision: 1,
        enabled: true,
        scheduled_at: command.changes.scheduled_at,
        created_by: command.grant_id,
        last_modified_by: command.grant_id,
        last_modified_at: applied_at,
        last_time_changed_by: command.grant_id,
        ...(command.changes.metadata && { metadata: command.changes.metadata }),
      });
      await phone(client.key, "ack", {
        request_id,
        alarm_id,
        status: "applied",
        sequence: 1,
        revision: 1,
        applied_at,
      });
    } else if (operation === "update_alarm") {
      const alarm = alarms.get(alarm_id);
      alarm.revision = command.expected_revision + 1;
      if (command.changes.scheduled_at)
        alarm.scheduled_at = command.changes.scheduled_at;
      await phone(client.key, "ack", {
        operation,
        request_id,
        alarm_id,
        status: "applied",
        sequence,
        revision: alarm.revision,
        applied_at,
      });
    } else if (operation === "cancel_alarm") {
      alarms.delete(alarm_id);
      await phone(client.key, "ack", {
        operation,
        request_id,
        alarm_id,
        status: "applied",
        sequence,
        revision: command.expected_revision + 1,
        applied_at,
      });
    }
    changed = true;
  }
  await syncList(reply.as_of);
  if (changed) {
    const again = await (await phone(client.key, "fetch")).json();
    await syncList(again.as_of);
  }
}
google.fetch = async (request) => {
  const url = new URL(request.url);
  if (url.host === "oauth2.googleapis.com")
    return Response.json({ access_token: "ya29.test", expires_in: 3600 });
  if (url.host === "fcm.googleapis.com") {
    if (answering) {
      inFlight++;
      setTimeout(
        () =>
          contact()
            .catch(console.error)
            .finally(() => {
              inFlight--;
              lastActivity = Date.now();
            }),
        50,
      );
    }
    return Response.json({ name: "projects/fake/messages/1" });
  }
  throw new Error("Unexpected " + url);
};

const call = async (name, args) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: args }))
    .structuredContent;
let n = 0;
const setArgs = (extra = {}) => ({
  idempotency_key: "k" + ++n,
  date: "2099-01-" + String(1 + (n % 28)).padStart(2, "0"),
  time: "07:00",
  time_zone: "Asia/Kolkata",
  ...extra,
});
async function idle() {
  await pause(100);
  while (inFlight || Date.now() - lastActivity < 300) await pause(50);
}

const results = [];
async function measure(name, action, after = idle) {
  await idle();
  await meter();
  const started = Date.now();
  const value = await action();
  await after();
  results.push({ name, ...(await meter()), wall_ms: Date.now() - started });
  return value;
}
const appOpen = async () => {
  await phone(client.key, "register", { token: "fcm-token-1" });
  inFlight++;
  await contact().finally(() => inFlight--);
  lastActivity = Date.now();
};

await measure("pairing (code, Allow, token exchange)", async () => {
  client = await connect("424242");
});
await measure(
  "phone first contact after Allow (register + fetch + sync)",
  appOpen,
);
await measure("session start (initialize + tools/list)", async () => {
  await initialize(client.access_token);
  await rpc(client.access_token, "tools/list");
});
await measure("token refresh", async () => {
  const response = await form("/token", {
    client_id: client.client_id,
    grant_type: "refresh_token",
    refresh_token: client.refresh_token,
  });
  const body = await response.json();
  if (!body.access_token)
    throw new Error("refresh failed " + JSON.stringify(body));
  client = { ...client, ...body };
});

let kept = 0;
for (const size of [0, 35, 140]) {
  while (kept < size) {
    await call("set_alarm", setArgs());
    kept++;
  }
  await idle();
  const tag = "[" + size + " kept] ";
  const made = await measure(tag + "set_alarm, phone answers by push", () =>
    call("set_alarm", setArgs()),
  );
  kept++;
  await measure(tag + "list_alarms, fresh list", () => call("list_alarms", {}));
  await pause(61000);
  await measure(tag + "list_alarms, stale list (push, phone answers)", () =>
    call("list_alarms", {}),
  );
  await measure(tag + "update_alarm, phone answers by push", () =>
    call("update_alarm", {
      idempotency_key: "u" + size,
      alarm_id: made.alarm_id,
      expected_revision: 1,
      changes: { label: "Gym" },
    }),
  );
  await measure(tag + "cancel_alarm, phone answers by push", () =>
    call("cancel_alarm", {
      idempotency_key: "c" + size,
      alarm_id: made.alarm_id,
      expected_revision: 2,
    }),
  );
  await measure(tag + "phone app open, nothing pending", appOpen);
  await measure(
    tag + "phone list change (SnapshotWorker fetch + sync)",
    async () => {
      const again = await (await phone(client.key, "fetch")).json();
      await syncList(again.as_of);
    },
  );
  answering = false;
  await measure(
    tag + "set_alarm, phone silent (10 s wait, queued)",
    () => call("set_alarm", setArgs()),
    () => pause(300),
  );
  await measure(
    tag + "first FCM retry while phone silent (DO alarm)",
    () => pause(25000),
    () => pause(100),
  );
  answering = true;
  await measure(tag + "phone app open, one pending creation", appOpen);
  kept++;
}

for (const r of results) {
  console.log(
    JSON.stringify({
      name: r.name,
      worker_requests: r.worker_requests,
      paths: r.worker_paths,
      kv: r.kv,
      kv_puts: r.kv_puts,
      do_requests: r.do_requests + r.do_alarms,
      do_calls: r.do_calls,
      do_alarms: r.do_alarms,
      rows_read: r.sql_rows_read + r.kv_api_rows_read,
      rows_written:
        r.sql_rows_written + r.kv_api_rows_written + r.set_alarm_rows_written,
      rows_by_call: r.rows_by_call,
      constructors: r.constructors,
      subrequests: r.subrequests,
      do_active_ms: r.active_ms,
      wall_ms: r.wall_ms,
    }),
  );
}
await dispose();
