// What the Worker keeps once the last assistant is disconnected (#21).
import { test, after } from "node:test";
import assert from "node:assert/strict";
// The test entry point shows what the Worker keeps.
process.env.WORKER_ENTRY = "test/worker.js";
const { connect, kept, dispose, initialize, phone, rpc, secret, share } =
  await import("./client.js");

after(dispose);

const call = async (client, name, args) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: args }))
    .structuredContent;
const list = (client, args = {}) => call(client, "list_alarms", args);
const grantOf = async (client) =>
  (await initialize(client.access_token))._meta.grant_id;
const disconnect = async (client) =>
  (await phone(client.key, "revoke", { grant_id: await grantOf(client) }))
    .status;

const airport = {
  alarm_id: "a1",
  revision: 2,
  enabled: true,
  scheduled_at: "2099-01-15T01:30:00Z",
  label: "Airport",
  created_by: "user",
  last_modified_by: "user",
  last_modified_at: "2026-12-14T18:05:00Z",
  last_time_changed_by: "user",
  external_source: "calendar",
  external_id: "flight-ai101",
  metadata: { terminal: "2" },
};

test("while another assistant stays paired, it still reads the phone's saved list", async () => {
  const key = secret();
  const leaving = await connect("210001", key);
  const staying = await connect("210002", key);
  assert.equal(
    (await share(leaving, { version: 1, alarms: [airport] })).status,
    200,
  );
  assert.equal(await disconnect(leaving), 200);
  const { alarms } = await list(staying);
  assert.deepEqual(alarms, [airport]);
});

test("after the last assistant goes, pairing again never shows the old list", async () => {
  const key = secret();
  const only = await connect("210003", key);
  assert.equal(
    (await share(only, { version: 1, alarms: [airport] })).status,
    200,
  );
  assert.equal(await disconnect(only), 200);
  const returning = await connect("210004", key);
  // Nothing is known until the phone sends a fresh list.
  assert.deepEqual(await list(returning), {
    alarms: null,
    synced_at: null,
    warning: "Current alarms are unavailable.",
  });
  const fresh = { ...airport, label: "Airport, terminal 3", revision: 3 };
  assert.equal(
    (await share(returning, { version: 2, alarms: [fresh] })).status,
    200,
  );
  const { alarms, warning } = await list(returning);
  assert.deepEqual(alarms, [fresh]);
  assert.equal(warning, undefined);
});

test("after the last assistant goes, the Worker keeps no alarm details, only what guards against replays", async () => {
  const key = secret();
  const only = await connect("210005", key);
  assert.equal((await phone(key, "register", { token: "device" })).status, 200);
  assert.equal(
    (await share(only, { version: 1, alarms: [airport] })).status,
    200,
  );
  // A creation the phone has not fetched, with a reference and metadata.
  const waiting = await call(only, "set_alarm", {
    idempotency_key: "flight",
    date: "2099-01-15",
    time: "07:00",
    time_zone: "Asia/Kolkata",
    label: "Airport",
    external_source: "calendar",
    external_id: "flight-ai101",
    metadata: { terminal: "2" },
  });
  assert.equal(waiting.status, "queued");
  // A change to the shared alarm, and a cancellation of it, both still waiting.
  const moving = await call(only, "update_alarm", {
    idempotency_key: "move",
    alarm_id: "a1",
    expected_revision: 2,
    changes: { label: "Airport, terminal 3" },
  });
  assert.equal(moving.status, "queued");
  const stopping = await call(only, "cancel_alarm", {
    idempotency_key: "stop",
    alarm_id: "a1",
    expected_revision: 2,
  });
  assert.equal(stopping.status, "queued");
  assert.equal(await disconnect(only), 200);
  const { saved, requests, updates, cancels } = await kept(key);
  // Google's request to wait and the reads' allowance protect the phone's pushes.
  assert.deepEqual(
    saved.filter(
      (name) => !["throttled_until", "read_pushes_used_until"].includes(name),
    ),
    [],
  );
  for (const row of [...requests, ...updates, ...cancels])
    assert.deepEqual(row, {
      request_id: row.request_id,
      payload: null,
      key: null,
      digest: null,
    });
  assert.deepEqual(
    [...requests, ...updates, ...cancels].map((row) => row.request_id).sort(),
    [waiting.request_id, moving.request_id, stopping.request_id].sort(),
  );
});

test("after pairing again, receipts the phone saved for the old assistant are still received", async () => {
  const key = secret();
  const only = await connect("210006", key);
  const waiting = await call(only, "set_alarm", {
    idempotency_key: "flight",
    date: "2099-01-15",
    time: "07:00",
    time_zone: "Asia/Kolkata",
    external_source: "calendar",
    external_id: "flight-ai101",
  });
  // The phone fetched the creation and found its reference already set, but
  // its receipt never reached the Worker before the assistant was disconnected.
  const [command] = (await (await phone(key, "fetch")).json()).commands;
  assert.equal(command.request_id, waiting.request_id);
  assert.equal(await disconnect(only), 200);
  await connect("210007", key);
  const receipt = await phone(key, "ack", {
    request_id: waiting.request_id,
    alarm_id: waiting.alarm_id,
    sequence: 1,
    status: "existing",
    existing_alarm_id: "a1",
    revision: 2,
    applied_at: new Date().toISOString(),
  });
  assert.equal(receipt.status, 200);
  // The phone has nothing of the old assistant's left to fetch.
  assert.deepEqual((await (await phone(key, "fetch")).json()).commands, []);
});

test("after pairing again, an alarm is known only from the phone's fresh list", async () => {
  const key = secret();
  const only = await connect("210008", key);
  const created = await call(only, "set_alarm", {
    idempotency_key: "flight",
    date: "2099-01-15",
    time: "07:00",
    time_zone: "Asia/Kolkata",
    label: "Airport",
  });
  const ack = (body) => phone(key, "ack", body);
  const fetched = async () =>
    (await (await phone(key, "fetch")).json()).commands;
  assert.equal((await fetched()).length, 1);
  assert.equal(
    (
      await ack({
        request_id: created.request_id,
        alarm_id: created.alarm_id,
        sequence: 1,
        status: "applied",
        revision: 1,
        applied_at: new Date().toISOString(),
      })
    ).status,
    200,
  );
  const renamed = await call(only, "update_alarm", {
    idempotency_key: "rename",
    alarm_id: created.alarm_id,
    expected_revision: 1,
    changes: { label: "Airport, terminal 3" },
  });
  const [rename] = await fetched();
  assert.equal(rename.request_id, renamed.request_id);
  assert.equal(
    (
      await ack({
        request_id: renamed.request_id,
        alarm_id: created.alarm_id,
        operation: "update_alarm",
        sequence: rename.sequence,
        status: "applied",
        revision: 2,
        applied_at: new Date().toISOString(),
      })
    ).status,
    200,
  );
  assert.equal(await disconnect(only), 200);
  const returning = await connect("210009", key);
  const change = (idempotency_key) =>
    call(returning, "update_alarm", {
      idempotency_key,
      alarm_id: created.alarm_id,
      expected_revision: 2,
      changes: { label: "Gate 12" },
    });
  // Nothing the old assistant learned speaks for the alarm any more.
  const early = await change("early");
  assert.equal(early.status, "failed");
  assert.equal(early.code, "unknown_alarm");
  assert.deepEqual(await fetched(), []);
  const airport = {
    alarm_id: created.alarm_id,
    revision: 2,
    enabled: true,
    scheduled_at: "2099-01-15T01:30:00Z",
    label: "Airport, terminal 3",
    created_by: "user",
    last_modified_by: "user",
    last_modified_at: "2026-12-14T18:05:00Z",
    last_time_changed_by: "user",
  };
  assert.equal(
    (await share(returning, { version: 1, alarms: [airport] })).status,
    200,
  );
  assert.equal((await change("fresh")).status, "queued");
  const [command] = await fetched();
  assert.equal(command.operation, "update_alarm");
  // A change never reuses a sequence the phone already saw.
  assert.ok(command.sequence > rename.sequence);
});

test("after pairing again, an alarm known only from the old pairing's lists is unknown, not gone (#115)", async () => {
  const key = secret();
  const only = await connect("210020", key);
  assert.equal(
    (await share(only, { version: 1, alarms: [airport] })).status,
    200,
  );
  assert.equal(await disconnect(only), 200);
  const returning = await connect("210021", key);
  assert.equal(
    (await share(returning, { version: 2, alarms: [] })).status,
    200,
  );
  // The Worker forgot what it learned for the old assistant, so it cannot
  // vouch that this ID ever named an alarm.
  assert.deepEqual(
    await call(returning, "cancel_alarm", {
      idempotency_key: "c1",
      alarm_id: "a1",
      expected_revision: 2,
    }),
    { status: "failed", code: "unknown_alarm", next_action: "correct_input" },
  );
});
