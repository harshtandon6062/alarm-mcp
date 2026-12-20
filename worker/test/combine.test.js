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
  // Waiting for each answer keeps the order of requests and fetches certain.
  const queuedEdit = await update(client, {
    idempotency_key: "u1",
    target_request_id: queued.request_id,
    changes: { label: "Taxi" },
  });
  assert.deepEqual(queuedEdit, {
    request_id: queuedEdit.request_id,
    alarm_id: queued.alarm_id,
    status: "queued",
    target_request_id: queued.request_id,
    next_action: "none",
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
  const renamed = (await list(client, { request_id: queuedEdit.request_id }))
    .request;
  // Each request keeps its own outcome.
  assert.deepEqual(renamed, {
    request_id: queuedEdit.request_id,
    alarm_id: queued.alarm_id,
    status: "confirmed",
    revision: 1,
    target_request_id: queued.request_id,
    next_action: "none",
  });
  assert.deepEqual(
    (await list(client, { request_id: queued.request_id })).request,
    {
      request_id: queued.request_id,
      alarm_id: queued.alarm_id,
      status: "confirmed",
      revision: 1,
      next_action: "none",
    },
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

test("folded edits keep the latest value of each field and the earlier deadline", async () => {
  const client = await connect("170002");
  const queued = await set(client);
  const target_request_id = queued.request_id;
  // Moving later cannot let the creation apply after its first time.
  const later = await update(client, {
    idempotency_key: "u1",
    target_request_id,
    changes: {
      date: "2099-01-15",
      time: "08:00",
      time_zone: "Asia/Kolkata",
      label: null,
      metadata: { trip: 1 },
    },
  });
  const renamed = await update(client, {
    idempotency_key: "u2",
    target_request_id,
    changes: { label: "Taxi", metadata: { trip: 2 } },
  });
  const commands = await fetchUntil(client, 1);
  assert.equal(commands.length, 1);
  assert.equal(commands[0].deadline, "2099-01-15T01:30:00Z");
  assert.deepEqual(commands[0].changes, {
    scheduled_at: "2099-01-15T02:30:00Z",
    label: "Taxi",
    metadata: { trip: 2 },
  });
  await answer(client, commands[0], { status: "applied", revision: 1 });
  for (const { request_id } of [later, renamed])
    assert.deepEqual((await list(client, { request_id })).request, {
      request_id,
      alarm_id: queued.alarm_id,
      status: "confirmed",
      revision: 1,
      target_request_id,
      next_action: "none",
    });
  // A later change to the alarm itself runs until its new ring time.
  update(client, {
    idempotency_key: "u3",
    alarm_id: queued.alarm_id,
    expected_revision: 1,
    changes: { label: "Cab" },
  });
  const [next] = await fetchUntil(client, 1);
  assert.equal(next.operation, "update_alarm");
  assert.equal(next.deadline, "2099-01-15T02:30:00Z");
});

test("an edit cannot remove the creation's time or move it into the past", async () => {
  const client = await connect("170003");
  const queued = await set(client);
  const target_request_id = queued.request_id;
  assert.deepEqual(
    await update(client, {
      idempotency_key: "u1",
      target_request_id,
      changes: { date: "2001-01-15", time: "07:00", time_zone: "Asia/Kolkata" },
    }),
    { status: "failed", code: "expired", next_action: "correct_input" },
  );
  // Another assistant's creation is not one this assistant can name.
  const other = await connect("170004", client.key);
  assert.deepEqual(
    await update(other, {
      idempotency_key: "u2",
      target_request_id,
      changes: { label: "Taxi" },
    }),
    { status: "failed", code: "unknown_request", next_action: "correct_input" },
  );
  // An alarm still needs its expected revision.
  assert.deepEqual(
    await update(other, {
      idempotency_key: "u4",
      alarm_id: queued.alarm_id,
      changes: { label: "Taxi" },
    }),
    { status: "failed", code: "invalid_input", next_action: "correct_input" },
  );
  // Selectors cannot be mixed.
  const mixed = await rpc(other.access_token, "tools/call", {
    name: "update_alarm",
    arguments: {
      idempotency_key: "u3",
      target_request_id,
      alarm_id: queued.alarm_id,
      expected_revision: 1,
      changes: { label: "Taxi" },
    },
  });
  assert.equal(mixed.structuredContent.status, "failed");
  const commands = await fetchUntil(client, 1);
  assert.equal(commands.length, 1);
  assert.deepEqual(commands[0].changes, {
    scheduled_at: "2099-01-15T01:30:00Z",
    label: "Airport",
  });
});

/**
 * Waits until the Worker has withdrawn an edit. A cancellation can drop an
 * edit only before any fetch offers it, so a fetch must wait for this (#108).
 */
async function withdrawn(client, request_id) {
  for (let i = 0; i < 400; i++) {
    const { request } = await list(client, { request_id });
    if (request.status === "withdrawn") return;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("Never withdrawn");
}
async function fetchFor(client, found) {
  for (let i = 0; i < 40; i++) {
    const commands = await fetched(client);
    if (commands.some(found)) return commands;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("No command");
}

test("cancelling a creation the phone never fetched withdraws its folded edit too", async () => {
  const client = await connect("170005");
  const queued = await set(client);
  const target_request_id = queued.request_id;
  const edit = await update(client, {
    idempotency_key: "u1",
    target_request_id,
    changes: { label: "Taxi" },
  });
  const cancelled = await cancel(client, {
    idempotency_key: "c1",
    target_request_id,
  });
  assert.equal(cancelled.status, "confirmed");
  assert.equal(cancelled.target_status, "withdrawn");
  assert.deepEqual(
    (await list(client, { request_id: edit.request_id })).request,
    {
      request_id: edit.request_id,
      status: "withdrawn",
      target_request_id,
      next_action: "none",
    },
  );
  assert.deepEqual(await fetched(client), []);
});

test("an edit to a creation the phone may have follows it as its own change", async () => {
  const client = await connect("170006");
  const queued = await set(client);
  const target_request_id = queued.request_id;
  const [creation] = await fetchUntil(client, 1);
  const editing = update(client, {
    idempotency_key: "u1",
    target_request_id,
    changes: { label: "Taxi" },
  });
  const commands = await fetchFor(
    client,
    (command) => command.operation === "update_alarm",
  );
  const edit = commands.find((command) => command.operation === "update_alarm");
  // The creation is sent unchanged, and the edit applies after it.
  assert.deepEqual(commands[0], creation);
  assert.deepEqual(edit, {
    operation: "update_alarm",
    request_id: edit.request_id,
    alarm_id: queued.alarm_id,
    grant_id: await grantOf(client),
    sequence: 2,
    expected_revision: 1,
    deadline: "2099-01-15T01:30:00Z",
    changes: { label: "Taxi" },
  });
  await answer(client, creation, { status: "applied", revision: 1 });
  await answer(client, edit, { status: "applied", revision: 2 });
  assert.deepEqual(await editing, {
    request_id: edit.request_id,
    alarm_id: queued.alarm_id,
    status: "confirmed",
    revision: 2,
    target_request_id,
    next_action: "none",
  });
  // Once the creation has its outcome, the alarm itself is the thing to change.
  assert.deepEqual(
    await update(client, {
      idempotency_key: "u2",
      target_request_id,
      changes: { label: "Cab" },
    }),
    {
      status: "failed",
      code: "request_not_pending",
      target_request_id,
      target_status: "confirmed",
      next_action: "correct_input",
    },
  );
});

test("a cancellation drops its own assistant's unsent edit before the phone sees it", async () => {
  const client = await connect("170007");
  const queued = await set(client);
  const target_request_id = queued.request_id;
  await fetchUntil(client, 1);
  const edit = await update(client, {
    idempotency_key: "u1",
    target_request_id,
    changes: { label: "Taxi" },
  });
  assert.equal(edit.status, "queued");
  const cancelling = cancel(client, {
    idempotency_key: "c1",
    target_request_id,
  });
  await withdrawn(client, edit.request_id);
  const commands = await fetchFor(
    client,
    (command) => command.operation === "cancel_alarm",
  );
  assert.deepEqual(
    commands.map((command) => command.operation),
    ["set_alarm", "cancel_alarm"],
  );
  const cancelled = await cancelling;
  assert.deepEqual(
    (await list(client, { request_id: edit.request_id })).request,
    {
      request_id: edit.request_id,
      alarm_id: queued.alarm_id,
      status: "withdrawn",
      superseded_by: cancelled.request_id,
      target_request_id,
      next_action: "none",
    },
  );
});

test("a cancellation leaves another assistant's edit to reach the phone", async () => {
  const client = await connect("170008");
  const other = await connect("170009", client.key);
  const queued = await set(client);
  const [creation] = await fetchUntil(client, 1);
  await answer(client, creation, { status: "applied", revision: 1 });
  const changes = { label: "Taxi" };
  const target = { alarm_id: queued.alarm_id, expected_revision: 1, changes };
  const theirs = await update(other, { idempotency_key: "u1", ...target });
  const mine = await update(client, { idempotency_key: "u2", ...target });
  assert.equal(theirs.status, "queued");
  assert.equal(mine.status, "queued");
  const cancelling = cancel(client, {
    idempotency_key: "c1",
    alarm_id: queued.alarm_id,
    expected_revision: 1,
  });
  await withdrawn(client, mine.request_id);
  const commands = await fetchFor(
    client,
    (command) => command.operation === "cancel_alarm",
  );
  assert.deepEqual(
    commands.map((command) => [command.operation, command.request_id]),
    [
      ["cancel_alarm", commands[0].request_id],
      ["update_alarm", theirs.request_id],
    ],
  );
  assert.equal(
    (await list(client, { request_id: mine.request_id })).request.status,
    "withdrawn",
  );
  await cancelling;
});

test("sharing the phone's list after a local change leaves a waiting creation withdrawable (#111)", async () => {
  const client = await connect("170020");
  const queued = await set(client);
  assert.equal(queued.status, "queued");
  // The app asks only for the Worker's time before it sends its list, so
  // nothing waiting is handed over.
  const reply = await phone(client.key, "time");
  assert.equal(reply.status, 200);
  const { as_of, ...rest } = await reply.json();
  assert.ok(Number.isSafeInteger(as_of));
  assert.deepEqual(rest, {});
  assert.equal(
    (await phone(client.key, "sync", { version: 1, alarms: [], as_of })).status,
    200,
  );
  // The time still makes the list current.
  assert.equal((await list(client)).warning, undefined);
  // An edit still goes into the creation, and a cancellation still withdraws it
  // without the phone.
  const edit = await update(client, {
    idempotency_key: "u1",
    target_request_id: queued.request_id,
    changes: { label: "Taxi" },
  });
  assert.equal(edit.status, "queued");
  const withdrawal = await cancel(client, {
    idempotency_key: "c1",
    target_request_id: queued.request_id,
  });
  assert.deepEqual(withdrawal, {
    request_id: withdrawal.request_id,
    status: "confirmed",
    target_request_id: queued.request_id,
    target_status: "withdrawn",
    next_action: "none",
  });
  assert.deepEqual(
    (await list(client, { request_id: queued.request_id })).request,
    { request_id: queued.request_id, status: "withdrawn", next_action: "none" },
  );
  assert.deepEqual(await fetched(client), []);
});

test("asking for the Worker's time needs a paired phone (#111)", async () => {
  const client = await connect("170021");
  const stranger = "x".repeat(43);
  assert.equal((await phone(stranger, "time")).status, 401);
  assert.equal((await phone(client.key, "time")).status, 200);
});
