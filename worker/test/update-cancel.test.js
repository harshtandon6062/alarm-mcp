// update_alarm (#15) and cancel_alarm (#16) on the same alarm.
import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/worker.js";
const { connect, rpc, phone, share, dispose } = await import("./client.js");

after(dispose);

const call = async (client, name, input) =>
  (
    await rpc(client.access_token, "tools/call", {
      name,
      arguments: input,
    })
  ).structuredContent;

async function fetchCommands(client, count) {
  for (let i = 0; i < 60; i++) {
    const { commands } = await (await phone(client.key, "fetch")).json();
    if (commands.length >= count) return commands;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("No commands");
}

const alarm = {
  alarm_id: "a1",
  revision: 2,
  enabled: true,
  scheduled_at: "2099-01-15T01:30:00Z",
  label: "Airport",
  created_by: "user",
  last_modified_by: "user",
  last_modified_at: "2026-12-14T18:05:00Z",
  last_time_changed_by: "user",
};

test("Claude discovers both update_alarm and cancel_alarm", async () => {
  const client = await connect("151501");
  const { tools } = await rpc(client.access_token, "tools/list");
  const names = tools.map(({ name }) => name);
  assert.ok(names.includes("update_alarm"));
  assert.ok(names.includes("cancel_alarm"));
});

test("an update and a cancellation for one alarm take one sequence in order", async () => {
  const client = await connect("151502");
  await share(client, { version: 1, alarms: [alarm] });
  const updating = call(client, "update_alarm", {
    idempotency_key: "u1",
    alarm_id: "a1",
    expected_revision: 2,
    changes: { label: "Taxi" },
  });
  await fetchCommands(client, 1);
  const cancelling = call(client, "cancel_alarm", {
    idempotency_key: "c1",
    alarm_id: "a1",
    expected_revision: 2,
  });
  const commands = await fetchCommands(client, 2);
  const sequences = Object.fromEntries(
    commands.map(({ operation, sequence }) => [operation, sequence]),
  );
  assert.deepEqual(sequences, { update_alarm: 2, cancel_alarm: 3 });
  assert.equal((await updating).status, "queued");
  assert.equal((await cancelling).status, "queued");
});

test("a key used by one tool cannot be reused by the other", async () => {
  const client = await connect("151503");
  await share(client, { version: 1, alarms: [alarm] });
  // Both are refused before the phone, so nothing waits.
  const cancel = await call(client, "cancel_alarm", {
    idempotency_key: "k1",
    alarm_id: "a1",
    expected_revision: 1,
  });
  assert.equal(cancel.code, "stale_revision");
  assert.deepEqual(
    await call(client, "update_alarm", {
      idempotency_key: "k1",
      alarm_id: "a1",
      expected_revision: 1,
      changes: { label: "Taxi" },
    }),
    {
      status: "failed",
      code: "idempotency_key_reused",
      next_action: "correct_input",
    },
  );
  const updated = await call(client, "update_alarm", {
    idempotency_key: "k2",
    alarm_id: "a1",
    expected_revision: 1,
    changes: { label: "Taxi" },
  });
  assert.equal(updated.code, "stale_revision");
  assert.deepEqual(
    await call(client, "cancel_alarm", {
      idempotency_key: "k2",
      alarm_id: "a1",
      expected_revision: 1,
    }),
    {
      status: "failed",
      code: "idempotency_key_reused",
      next_action: "correct_input",
    },
  );
});
