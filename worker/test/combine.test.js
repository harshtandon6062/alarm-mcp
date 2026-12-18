// Combining pending changes (#17): edits fold into a creation the phone has not
// fetched, a cancellation drops its own assistant's unsent edits, and every
// request keeps its own outcome, deadline and assistant.
import { test, after } from "node:test";
import assert from "node:assert/strict";
import { connect, rpc, phone, dispose, share, initialize } from "./client.js";

after(dispose);

const airport = {
  idempotency_key: "k1",
  date: "2099-01-15",
  time: "07:00",
  time_zone: "Asia/Kolkata",
  label: "Airport",
};
const call = async (client, name, input) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: input }))
    .structuredContent;
const set = (client, input = airport) => call(client, "set_alarm", input);
const update = (client, input) => call(client, "update_alarm", input);
const cancel = (client, input) => call(client, "cancel_alarm", input);
const list = (client, input) => call(client, "list_alarms", input);
const fetched = async (client) =>
  (await (await phone(client.key, "fetch")).json()).commands;
async function fetchUntil(client, count) {
  for (let i = 0; i < 40; i++) {
    const commands = await fetched(client);
    if (commands.length >= count) return commands;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("No command");
}
const answer = (client, command, fields) =>
  phone(client.key, "ack", {
    request_id: command.request_id,
    alarm_id: command.alarm_id,
    operation: command.operation,
    sequence: command.sequence,
    applied_at: new Date().toISOString(),
    ...fields,
  });
const grantOf = async (client) =>
  (await initialize(client.access_token))._meta.grant_id;

test("an edit to a creation the phone never fetched reaches the phone inside that creation", async () => {
  const client = await connect("170001");
  const queued = await set(client);
  assert.equal(queued.status, "queued");
  const renaming = update(client, {
    idempotency_key: "u1",
    target_request_id: queued.request_id,
    changes: { label: "Taxi" },
  });
  const commands = await fetchUntil(client, 1);
  // One command carries the final intent, so the phone sets the alarm once.
  assert.deepEqual(commands, [
    {
      operation: "set_alarm",
      request_id: queued.request_id,
      alarm_id: queued.alarm_id,
      grant_id: await grantOf(client),
      sequence: 1,
      expected_revision: null,
      deadline: "2099-01-15T01:30:00Z",
      changes: { scheduled_at: "2099-01-15T01:30:00Z", label: "Taxi" },
    },
  ]);
  assert.equal(
    (await answer(client, commands[0], { status: "applied", revision: 1 }))
      .status,
    200,
  );
  const renamed = await renaming;
  // Each request keeps its own outcome.
  assert.deepEqual(renamed, {
    request_id: renamed.request_id,
    alarm_id: queued.alarm_id,
    status: "confirmed",
    revision: 1,
    target_request_id: queued.request_id,
    next_action: "none",
  });
  assert.deepEqual((await list(client, { request_id: queued.request_id })).request, {
    request_id: queued.request_id,
    alarm_id: queued.alarm_id,
    status: "confirmed",
    revision: 1,
    next_action: "none",
  });
  assert.deepEqual(
    (await list(client, { request_id: renamed.request_id })).request,
    renamed,
  );
  // A replay of either key returns its first outcome and sends nothing more.
  assert.deepEqual(
    await update(client, {
      idempotency_key: "u1",
      target_request_id: queued.request_id,
      changes: { label: "Taxi" },
    }),
    renamed,
  );
  assert.deepEqual(await fetched(client), []);
});
