import { test, after } from "node:test";
import assert from "node:assert/strict";
import { connect, rpc, phone, dispose, share, initialize } from "./client.js";

after(dispose);

const airportInput = {
  idempotency_key: "k1",
  date: "2099-01-15",
  time: "07:00",
  time_zone: "Asia/Kolkata",
  label: "Airport",
};
const call = async (client, name, input) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: input }))
    .structuredContent;
const set = (client, input = airportInput) => call(client, "set_alarm", input);
const cancel = (client, input) => call(client, "cancel_alarm", input);
const list = (client, input) => call(client, "list_alarms", input);
const fetched = async (client) =>
  (await (await phone(client.key, "fetch")).json()).commands;
async function fetchUntil(client, found) {
  for (let i = 0; i < 40; i++) {
    const commands = await fetched(client);
    const command = commands.find(found);
    if (command) return command;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("No command");
}
const creation = (client) =>
  fetchUntil(client, (command) => command.operation === "set_alarm");
const cancellation = (client) =>
  fetchUntil(client, (command) => command.operation === "cancel_alarm");

test("cancelling a creation the phone never fetched withdraws it at once", async () => {
  const client = await connect("160001");
  const queued = await set(client);
  assert.equal(queued.status, "queued");
  const start = Date.now();
  const result = await cancel(client, {
    idempotency_key: "c1",
    target_request_id: queued.request_id,
  });
  assert.ok(Date.now() - start < 2000);
  assert.ok(result.request_id);
  assert.deepEqual(result, {
    request_id: result.request_id,
    status: "confirmed",
    target_request_id: queued.request_id,
    target_status: "withdrawn",
    next_action: "none",
  });
  assert.deepEqual(await fetched(client), []);
  const withdrawn = {
    request_id: queued.request_id,
    status: "withdrawn",
    next_action: "none",
  };
  assert.deepEqual(
    (await list(client, { request_id: queued.request_id })).request,
    withdrawn,
  );
  assert.deepEqual(await set(client), withdrawn);
  assert.deepEqual(
    await cancel(client, {
      idempotency_key: "c1",
      target_request_id: queued.request_id,
    }),
    result,
  );
});

const alarm = (fields) => ({
  alarm_id: "a1",
  revision: 1,
  enabled: true,
  scheduled_at: "2099-01-15T01:30:00Z",
  label: "Airport",
  created_by: "g1",
  last_modified_by: "g1",
  last_modified_at: "2026-12-14T18:05:00Z",
  last_time_changed_by: "g1",
  ...fields,
});
const answer = (command, fields) =>
  phone(command.key, "ack", {
    request_id: command.request_id,
    alarm_id: command.alarm_id,
    operation: command.operation,
    sequence: command.sequence,
    applied_at: new Date().toISOString(),
    ...fields,
  });
const own = (client, command) => ({ ...command, key: client.key });

test("a cancellation the phone may have received stays queued with a warning until the phone removes the alarm", async () => {
  const client = await connect("160002");
  const pending = set(client);
  const created = await creation(client);
  const queued = await cancel(client, {
    idempotency_key: "c1",
    target_request_id: created.request_id,
  });
  assert.deepEqual(queued, {
    request_id: queued.request_id,
    status: "queued",
    target_request_id: created.request_id,
    warning: "The original alarm may still ring.",
    next_action: "none",
  });
  const { grant_id } = (await initialize(client.access_token))._meta;
  const command = await cancellation(client);
  assert.deepEqual(command, {
    operation: "cancel_alarm",
    request_id: queued.request_id,
    alarm_id: created.alarm_id,
    grant_id,
    sequence: 2,
    expected_revision: 1,
    deadline: "2099-01-15T01:30:00Z",
    changes: {},
  });
  await pending;
  // The phone applied the creation first and then removed the alarm.
  assert.equal(
    (
      await answer(own(client, created), {
        status: "applied",
        revision: 1,
      })
    ).status,
    200,
  );
  assert.equal(
    (
      await answer(own(client, command), {
        status: "applied",
        revision: 2,
      })
    ).status,
    200,
  );
  assert.deepEqual(
    await cancel(client, {
      idempotency_key: "c1",
      target_request_id: created.request_id,
    }),
    {
      request_id: queued.request_id,
      alarm_id: created.alarm_id,
      status: "confirmed",
      revision: 2,
      target_request_id: created.request_id,
      next_action: "none",
    },
  );
  assert.deepEqual(await fetched(client), []);
});

test("a cancellation that reaches the phone before its creation stops the creation for good", async () => {
  const client = await connect("160003");
  const pending = set(client);
  const created = await creation(client);
  const result = cancel(client, {
    idempotency_key: "c1",
    target_request_id: created.request_id,
  });
  const command = await cancellation(client);
  assert.equal(
    (await answer(own(client, command), { status: "prevented" })).status,
    200,
  );
  const withdrawn = {
    request_id: created.request_id,
    status: "withdrawn",
    next_action: "none",
  };
  assert.deepEqual(await result, {
    request_id: command.request_id,
    status: "confirmed",
    target_request_id: created.request_id,
    target_status: "withdrawn",
    next_action: "none",
  });
  assert.deepEqual(await pending, withdrawn);
  assert.deepEqual(await fetched(client), []);
  // An older creation the phone applies anyway cannot be confirmed.
  assert.equal(
    (await answer(own(client, created), { status: "applied", revision: 1 }))
      .status,
    400,
  );
  assert.deepEqual(
    (await list(client, { request_id: created.request_id })).request,
    withdrawn,
  );
});

test("a creation the phone set and then lost is not reported as withdrawn", async () => {
  const client = await connect("160011");
  const pending = set(client);
  const created = await creation(client);
  const result = cancel(client, {
    idempotency_key: "c1",
    target_request_id: created.request_id,
  });
  const command = await cancellation(client);
  // The phone set the alarm, the person deleted it, and its receipt has not arrived yet.
  assert.equal(
    (await answer(own(client, command), { status: "absent" })).status,
    200,
  );
  assert.deepEqual(await result, {
    request_id: command.request_id,
    alarm_id: created.alarm_id,
    status: "conflict",
    code: "alarm_not_found",
    target_request_id: created.request_id,
    next_action: "none",
  });
  await pending;
  // The creation stays open, so its receipt still counts when it arrives.
  assert.notEqual(
    (await list(client, { request_id: created.request_id })).request.status,
    "withdrawn",
  );
  assert.equal(
    (await answer(own(client, created), { status: "applied", revision: 1 }))
      .status,
    200,
  );
  assert.equal(
    (await list(client, { request_id: created.request_id })).request.status,
    "confirmed",
  );
});

test("a phone that never had an alarm cannot confirm a cancellation by its ID alone", async () => {
  const client = await connect("160012");
  await share(client, { version: 1, alarms: [alarm({})] });
  const result = cancel(client, {
    idempotency_key: "c1",
    alarm_id: "a1",
    expected_revision: 1,
  });
  const command = await cancellation(client);
  await answer(own(client, command), { status: "prevented" });
  assert.deepEqual(await result, {
    request_id: command.request_id,
    alarm_id: "a1",
    status: "conflict",
    code: "alarm_not_found",
    next_action: "none",
  });
});

test("cancelling a snoozed alarm is due at its next ring and confirmed only by the phone's removal", async () => {
  const client = await connect("160004");
  await share(client, {
    version: 1,
    alarms: [
      alarm({
        revision: 4,
        snoozed_until: "2099-01-15T01:40:00Z",
      }),
    ],
  });
  const result = cancel(client, {
    idempotency_key: "c1",
    alarm_id: "a1",
    expected_revision: 4,
  });
  const command = await cancellation(client);
  assert.equal(command.deadline, "2099-01-15T01:40:00Z");
  assert.equal(command.expected_revision, 4);
  assert.equal(command.sequence, 2);
  await answer(own(client, command), { status: "applied", revision: 5 });
  assert.deepEqual(await result, {
    request_id: command.request_id,
    alarm_id: "a1",
    status: "confirmed",
    revision: 5,
    next_action: "none",
  });
  assert.deepEqual(await fetched(client), []);
});

test("a cancellation based on an older revision is rejected and never retried", async () => {
  const client = await connect("160005");
  await share(client, { version: 1, alarms: [alarm({ revision: 3 })] });
  const stale = await cancel(client, {
    idempotency_key: "c1",
    alarm_id: "a1",
    expected_revision: 2,
  });
  assert.deepEqual(stale, {
    request_id: stale.request_id,
    alarm_id: "a1",
    status: "conflict",
    code: "stale_revision",
    current_revision: 3,
    next_action: "correct_input",
  });
  assert.deepEqual(await fetched(client), []);
  // The person changes the alarm after the list was sent.
  const result = cancel(client, {
    idempotency_key: "c2",
    alarm_id: "a1",
    expected_revision: 3,
  });
  const command = await cancellation(client);
  await answer(own(client, command), {
    status: "conflict",
    code: "stale_revision",
    current_revision: 4,
  });
  assert.deepEqual(await result, {
    request_id: command.request_id,
    alarm_id: "a1",
    status: "conflict",
    code: "stale_revision",
    current_revision: 4,
    next_action: "correct_input",
  });
  assert.deepEqual(await fetched(client), []);
});

test("a snooze after the cancellation was sent cannot extend its deadline", async () => {
  const client = await connect("160015");
  await share(client, { version: 1, alarms: [alarm({})] });
  const result = cancel(client, {
    idempotency_key: "c1",
    alarm_id: "a1",
    expected_revision: 1,
  });
  const command = await cancellation(client);
  // The person snoozes the alarm after the assistant asked.
  await share(client, {
    version: 2,
    alarms: [alarm({ snoozed_until: "2099-01-15T01:40:00Z" })],
  });
  assert.equal(command.deadline, "2099-01-15T01:30:00Z");
  const again = await fetched(client);
  assert.ok(
    again.every(
      (found) =>
        found.operation !== "cancel_alarm" ||
        found.deadline === "2099-01-15T01:30:00Z",
    ),
  );
  // A removal the phone applied during the snooze is past the deadline and is refused.
  assert.equal(
    (
      await answer(own(client, command), {
        status: "applied",
        revision: 2,
        applied_at: "2099-01-15T01:35:00Z",
      })
    ).status,
    400,
  );
  assert.equal((await result).status, "queued");
});

test("cancelling an alarm the phone no longer has reports a conflict", async () => {
  const client = await connect("160006");
  await share(client, { version: 1, alarms: [alarm({})] });
  const result = cancel(client, {
    idempotency_key: "c1",
    alarm_id: "a1",
    expected_revision: 1,
  });
  const command = await cancellation(client);
  await answer(own(client, command), { status: "absent" });
  assert.deepEqual(await result, {
    request_id: command.request_id,
    alarm_id: "a1",
    status: "conflict",
    code: "alarm_not_found",
    next_action: "none",
  });
});

test("an unconfirmed cancellation expires at the alarm's time without claiming success", async () => {
  const client = await connect("160007");
  const due = new Date(Date.now() + 3000).toISOString();
  await share(client, { version: 1, alarms: [alarm({ scheduled_at: due })] });
  const start = Date.now();
  const input = { idempotency_key: "c1", alarm_id: "a1", expected_revision: 1 };
  const expired = await cancel(client, input);
  assert.ok(Date.now() - start < 6000);
  assert.deepEqual(expired, {
    request_id: expired.request_id,
    status: "expired",
    warning: "Application is unconfirmed. The alarm may still ring.",
    next_action: "none",
  });
  assert.deepEqual(await fetched(client), []);
  const late = await answer(
    own(client, {
      request_id: expired.request_id,
      alarm_id: "a1",
      operation: "cancel_alarm",
      sequence: 2,
    }),
    { status: "applied", revision: 2 },
  );
  assert.equal(late.status, 400);
  assert.deepEqual(await cancel(client, input), expired);
});

test("any paired assistant can cancel a current alarm, including a manual one, only at its current revision", async () => {
  const first = await connect("160013");
  const second = await connect("160014", first.key);
  await share(first, {
    version: 1,
    alarms: [
      alarm({
        alarm_id: "m1",
        revision: 3,
        created_by: "user",
        last_modified_by: "user",
        last_time_changed_by: "user",
      }),
      alarm({ alarm_id: "a1", created_by: "another-assistant" }),
    ],
  });
  // A cancellation for an older revision leaves the manual alarm alone without reaching the phone.
  const stale = await cancel(second, {
    idempotency_key: "c1",
    alarm_id: "m1",
    expected_revision: 2,
  });
  assert.deepEqual(stale, {
    request_id: stale.request_id,
    alarm_id: "m1",
    status: "conflict",
    code: "stale_revision",
    current_revision: 3,
    next_action: "correct_input",
  });
  assert.deepEqual(await fetched(second), []);
  for (const [id, revision, key] of [
    ["m1", 3, "c2"],
    ["a1", 1, "c3"],
  ]) {
    const result = cancel(second, {
      idempotency_key: key,
      alarm_id: id,
      expected_revision: revision,
    });
    const command = await fetchUntil(
      second,
      (found) => found.operation === "cancel_alarm" && found.alarm_id === id,
    );
    await answer(own(second, command), {
      status: "applied",
      revision: revision + 1,
    });
    assert.deepEqual(await result, {
      request_id: command.request_id,
      alarm_id: id,
      status: "confirmed",
      revision: revision + 1,
      next_action: "none",
    });
  }
});

test("cancellation input is checked and other assistants cannot withdraw a request", async () => {
  const owner = await connect("160008");
  const invalid = {
    status: "failed",
    code: "invalid_input",
    next_action: "correct_input",
  };
  for (const input of [
    { idempotency_key: "c1" },
    { idempotency_key: "c1", alarm_id: "a1" },
    { idempotency_key: "c1", alarm_id: "a1", expected_revision: 0 },
    { idempotency_key: "c1", alarm_id: "a1", expected_revision: "1" },
    { idempotency_key: "c1", target_request_id: "r1", alarm_id: "a1" },
    { idempotency_key: "", target_request_id: "r1" },
    { idempotency_key: "c1", target_request_id: "r1", label: "x" },
  ])
    assert.deepEqual(
      await cancel(owner, input),
      invalid,
      JSON.stringify(input),
    );
  assert.deepEqual(
    await cancel(owner, {
      idempotency_key: "c1",
      alarm_id: "nope",
      expected_revision: 1,
    }),
    { status: "failed", code: "unknown_alarm", next_action: "correct_input" },
  );
  const queued = await set(owner);
  const other = await connect("160009", owner.key);
  assert.deepEqual(
    await cancel(other, {
      idempotency_key: "c1",
      target_request_id: queued.request_id,
    }),
    { status: "failed", code: "unknown_request", next_action: "correct_input" },
  );
  // A key belongs to one request whichever tool used it.
  const reused = {
    status: "failed",
    code: "idempotency_key_reused",
    next_action: "correct_input",
  };
  assert.deepEqual(
    await cancel(owner, {
      idempotency_key: "k1",
      target_request_id: queued.request_id,
    }),
    reused,
  );
  const withdrawn = await cancel(owner, {
    idempotency_key: "c1",
    target_request_id: queued.request_id,
  });
  assert.equal(withdrawn.target_status, "withdrawn");
  assert.deepEqual(
    await set(owner, { ...airportInput, idempotency_key: "c1" }),
    reused,
  );
  assert.deepEqual(
    await cancel(owner, {
      idempotency_key: "c1",
      alarm_id: "a1",
      expected_revision: 1,
    }),
    reused,
  );
  // A request that already ended can no longer be withdrawn.
  assert.deepEqual(
    await cancel(owner, {
      idempotency_key: "c2",
      target_request_id: queued.request_id,
    }),
    {
      status: "failed",
      code: "request_not_pending",
      target_request_id: queued.request_id,
      target_status: "withdrawn",
      next_action: "correct_input",
    },
  );
});

test("Claude discovers cancel_alarm with its warnings", async () => {
  const client = await connect("160010");
  const { tools } = await rpc(client.access_token, "tools/list");
  const tool = tools.find((tool) => tool.name === "cancel_alarm");
  for (const term of [
    "target_request_id",
    "expected_revision",
    "queued",
    "expired",
    "may still ring",
    "next_action",
  ])
    assert.ok(tool.description.includes(term), term);
});

test("cancelling an alarm the phone's list no longer has reports it gone without reaching the phone (#115)", async () => {
  const client = await connect("160030");
  await share(client, { version: 1, alarms: [alarm({})] });
  // The person deletes it on the phone, which shares its list again.
  await share(client, { version: 2, alarms: [] });
  const input = { idempotency_key: "c1", alarm_id: "a1", expected_revision: 1 };
  const gone = await cancel(client, input);
  // ADR 0008 (B1): the assistant learns the alarm will not ring, without being
  // told it removed it or that its input was wrong.
  assert.deepEqual(gone, {
    request_id: gone.request_id,
    alarm_id: "a1",
    status: "conflict",
    code: "alarm_not_found",
    next_action: "none",
  });
  assert.deepEqual(await fetched(client), []);
  assert.deepEqual(await cancel(client, input), gone);
  assert.deepEqual(
    (await list(client, { request_id: gone.request_id })).request,
    gone,
  );
  // An ID the Worker never knew still asks for a correction.
  assert.deepEqual(
    await cancel(client, {
      idempotency_key: "c2",
      alarm_id: "a2",
      expected_revision: 1,
    }),
    { status: "failed", code: "unknown_alarm", next_action: "correct_input" },
  );
});

test("an alarm another assistant's request found and the phone later dropped is reported gone (#115)", async () => {
  const first = await connect("160031");
  const second = await connect("160032", first.key);
  await share(first, { version: 1, alarms: [] });
  // The phone answered that it already had alarm m1 for this reference.
  const pending = set(first, {
    ...airportInput,
    external_source: "calendar",
    external_id: "flight",
  });
  const command = await creation(first);
  assert.equal(
    (
      await answer(own(first, command), {
        status: "existing",
        existing_alarm_id: "m1",
        revision: 3,
      })
    ).status,
    200,
  );
  assert.equal((await pending).alarm_id, "m1");
  await share(first, { version: 2, alarms: [] });
  const gone = await cancel(second, {
    idempotency_key: "c1",
    alarm_id: "m1",
    expected_revision: 3,
  });
  assert.equal(gone.code, "alarm_not_found");
  assert.equal(gone.status, "conflict");
  assert.equal(gone.next_action, "none");
});
