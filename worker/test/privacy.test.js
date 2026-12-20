// Worker logs never carry what a person or assistant wrote about an alarm (#26).
import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.CAPTURE_WORKER_LOGS = "1";
const { connect, rpc, phone, share, send, dispose, initialize, workerLogs } =
  await import("./client.js");
after(dispose);

const tool = async (client, name, input) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: input }))
    .structuredContent;

test("an alarm's label, reference, metadata and time stay out of Worker logs through its life, bad input and disconnection", async () => {
  const assistant = await connect("260001");
  const other = await connect("260002", assistant.key);
  const set = tool(assistant, "set_alarm", {
    idempotency_key: "PrivateKey26",
    date: "2099-01-15",
    time: "07:13",
    time_zone: "Asia/Kolkata",
    label: "PrivateLabel26",
    external_source: "calendar:PrivateSource26",
    external_id: "PrivateEvent26",
    reference_time: "2099-01-15T07:43:00+05:30",
    offset_minutes: 30,
    metadata: { note: "PrivateNote26" },
  });
  let command;
  for (let i = 0; i < 60 && !command; i++) {
    [command] = (await (await phone(assistant.key, "fetch")).json()).commands;
    if (!command) await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.ok(command, "The phone received the creation");
  const { request_id, alarm_id, grant_id } = command;
  await phone(assistant.key, "ack", {
    request_id,
    alarm_id,
    sequence: 1,
    status: "applied",
    revision: 1,
    applied_at: new Date().toISOString(),
  });
  assert.equal((await set).status, "confirmed");
  const alarm = {
    alarm_id,
    revision: 1,
    enabled: true,
    scheduled_at: "2099-01-15T01:43:00Z",
    label: "PrivateLabel26",
    created_by: grant_id,
    last_modified_by: grant_id,
    last_modified_at: new Date().toISOString(),
    last_time_changed_by: grant_id,
    external_source: "calendar:PrivateSource26",
    external_id: "PrivateEvent26",
    reference_time: "2099-01-15T02:13:00Z",
    offset_minutes: 30,
    metadata: { note: "PrivateNote26" },
  };
  assert.equal(
    (await share(assistant, { version: 1, alarms: [alarm] })).status,
    200,
  );
  assert.equal((await tool(other, "list_alarms", {})).alarms.length, 1);

  // Input the Worker refuses, from the assistant and from the phone.
  await tool(assistant, "set_alarm", {
    idempotency_key: "PrivateKey26b",
    date: "2099-01-15",
    time: "07:13",
    time_zone: "Asia/Kolkata",
    label: "PrivateLabel26".repeat(10),
    metadata: { nested: { note: "PrivateNote26" } },
  });
  await tool(assistant, "update_alarm", {
    idempotency_key: "PrivateKey26c",
    alarm_id,
    expected_revision: 9,
    changes: { label: "PrivateRename26" },
  });
  await share(assistant, {
    version: 2,
    alarms: [{ ...alarm, metadata: { nested: { note: "PrivateNote26" } } }],
  });
  await phone(assistant.key, "sync", "PrivateLabel26 is not JSON");
  await send("/phone/sync", {
    method: "POST",
    headers: {
      authorization: "Bearer " + assistant.key,
      "content-type": "application/json",
    },
    body: '{"label":"PrivateLabel26"',
  });
  await send("/mcp", {
    method: "POST",
    headers: {
      authorization: "Bearer " + assistant.access_token,
      "content-type": "application/json",
    },
    body: '{"label":"PrivateLabel26"',
  });

  // A queued change, its cancellation and a disconnection.
  await tool(assistant, "update_alarm", {
    idempotency_key: "PrivateKey26d",
    alarm_id,
    expected_revision: 1,
    changes: { label: "PrivateRename26", metadata: { note: "PrivateNote26b" } },
  });
  await tool(assistant, "cancel_alarm", {
    idempotency_key: "PrivateKey26e",
    alarm_id,
    expected_revision: 1,
  });
  await initialize(assistant.access_token);
  await phone(assistant.key, "revoke", { grant_id });
  await tool(other, "list_alarms", {});

  // Logs reach the test asynchronously.
  await new Promise((resolve) => setTimeout(resolve, 500));
  const output = workerLogs.join("\n");
  for (const secret of [
    "PrivateKey26",
    "PrivateLabel26",
    "PrivateRename26",
    "PrivateSource26",
    "PrivateEvent26",
    "PrivateNote26",
    "07:13",
    "01:43",
    "2099-01-15",
    "Asia/Kolkata",
    alarm_id,
  ])
    assert.ok(!output.includes(secret), `Worker logs include ${secret}`);
});
