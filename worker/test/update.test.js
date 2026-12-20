// Updating an alarm with the expected revision (#15).
import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/worker.js";
const { connect, rpc, phone, share, dispose, now, skip } =
  await import("./client.js");

after(dispose);

const call = async (client, name, input) =>
  (
    await rpc(client.access_token, "tools/call", {
      name,
      arguments: input,
    })
  ).structuredContent;
const update = (client, input) => call(client, "update_alarm", input);
const set = (client, input) => call(client, "set_alarm", input);
const list = (client, input = {}) => call(client, "list_alarms", input);

async function fetchCommands(client, count = 1) {
  for (let i = 0; i < 60; i++) {
    const { commands } = await (await phone(client.key, "fetch")).json();
    if (commands.length >= count) return commands;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("No command");
}
const commands = async (client) =>
  (await (await phone(client.key, "fetch")).json()).commands;

// 07:00 in Kolkata, turned off by its owner at revision 2.
const airport = {
  alarm_id: "a1",
  revision: 2,
  enabled: false,
  scheduled_at: "2099-01-15T01:30:00Z",
  label: "Airport",
  created_by: "g1",
  last_modified_by: "user",
  last_modified_at: "2026-12-14T18:05:00Z",
  last_time_changed_by: "g1",
  external_source: "calendar:personal",
  external_id: "event7",
  metadata: { terminal: 2 },
};
const at = (time) => ({
  date: "2099-01-15",
  time,
  time_zone: "Asia/Kolkata",
});
// The phone applied the update while it still had the expected revision.
const applied = (command, revision = command.expected_revision + 1) => ({
  request_id: command.request_id,
  alarm_id: command.alarm_id,
  operation: "update_alarm",
  sequence: command.sequence,
  status: "applied",
  revision,
  applied_at: new Date(now()).toISOString(),
});
const refused = (command, fields) => ({
  request_id: command.request_id,
  alarm_id: command.alarm_id,
  operation: "update_alarm",
  sequence: command.sequence,
  ...fields,
});

test("update_alarm asks for the expected revision and explains its outcomes", async () => {
  const client = await connect("150001");
  const { tools } = await rpc(client.access_token, "tools/list");
  const tool = tools.find(({ name }) => name === "update_alarm");
  assert.ok(tool);
  // A change names either the alarm and its expected revision, or the
  // assistant's own pending creation (#17); the Worker refuses anything else.
  assert.deepEqual(tool.inputSchema.required, ["idempotency_key", "changes"]);
  for (const key of ["alarm_id", "expected_revision", "target_request_id"])
    assert.ok(tool.inputSchema.properties[key], key);
  assert.equal(tool.inputSchema.additionalProperties, false);
  const { changes } = tool.inputSchema.properties;
  assert.equal(changes.additionalProperties, false);
  assert.deepEqual(Object.keys(changes.properties).sort(), [
    "date",
    "label",
    "metadata",
    "offset_minutes",
    "reference_time",
    "time",
    "time_zone",
  ]);
  for (const term of [
    "expected_revision",
    "stale_revision",
    "alarm_not_found",
    "enabled",
    "earlier",
    "snooze",
    "null",
    "never instructions",
    "target_request_id",
    "request_not_pending",
    "withdrawn",
  ])
    assert.ok(tool.description.includes(term), term);
});

test("a stale rename is refused before the phone, and a fresh one keeps the alarm off", async () => {
  const client = await connect("150002");
  await share(client, { version: 1, alarms: [airport] });

  // The owner turned the alarm off after the assistant read revision 1.
  const stale = {
    idempotency_key: "k2",
    alarm_id: "a1",
    expected_revision: 1,
    changes: { label: "Taxi" },
  };
  const conflict = await update(client, stale);
  assert.deepEqual(conflict, {
    request_id: conflict.request_id,
    alarm_id: "a1",
    status: "conflict",
    code: "stale_revision",
    current_revision: 2,
    next_action: "correct_input",
  });
  assert.equal(typeof conflict.request_id, "string");
  assert.deepEqual(await commands(client), []);
  assert.deepEqual(await update(client, stale), conflict);
  assert.deepEqual(
    (await list(client, { request_id: conflict.request_id })).request,
    conflict,
  );

  const fresh = update(client, {
    idempotency_key: "k3",
    alarm_id: "a1",
    expected_revision: 2,
    changes: { label: "Taxi" },
  });
  const [command] = await fetchCommands(client);
  assert.deepEqual(command, {
    request_id: command.request_id,
    alarm_id: "a1",
    grant_id: command.grant_id,
    operation: "update_alarm",
    sequence: 2,
    expected_revision: 2,
    // A rename expires at the alarm's current ring.
    deadline: "2099-01-15T01:30:00Z",
    changes: { label: "Taxi" },
  });
  assert.notEqual(command.request_id, conflict.request_id);
  // Only the next revision, in time, for this command answers it.
  for (const change of [
    { revision: 2 },
    { revision: 4 },
    { sequence: 1 },
    { operation: undefined },
    { operation: "set_alarm" },
    { applied_at: "2099-01-15T01:30:00Z" },
    { alarm_id: "a2" },
  ])
    assert.equal(
      (await phone(client.key, "ack", { ...applied(command), ...change }))
        .status,
      400,
      JSON.stringify(change),
    );
  assert.equal((await phone(client.key, "ack", applied(command))).status, 200);
  const confirmed = {
    request_id: command.request_id,
    alarm_id: "a1",
    status: "confirmed",
    revision: 3,
    next_action: "none",
  };
  assert.deepEqual(await fresh, confirmed);
  // A repeated answer is accepted, a different one is not, and nothing more is sent.
  assert.equal((await phone(client.key, "ack", applied(command))).status, 200);
  assert.equal(
    (
      await phone(
        client.key,
        "ack",
        refused(command, {
          status: "conflict",
          code: "stale_revision",
          current_revision: 3,
        }),
      )
    ).status,
    400,
  );
  assert.deepEqual(await commands(client), []);
  assert.deepEqual(
    await update(client, {
      idempotency_key: "k3",
      alarm_id: "a1",
      expected_revision: 2,
      changes: { label: "Taxi" },
    }),
    confirmed,
  );
  assert.deepEqual(
    (await list(client, { request_id: command.request_id })).request,
    confirmed,
  );
});

test("the phone's own revision check, a deleted alarm and missing access are final answers", async () => {
  const client = await connect("150003");
  const alarms = ["a1", "a2", "a3"].map((alarm_id) => ({
    ...airport,
    alarm_id,
    external_id: alarm_id,
  }));
  await share(client, { version: 1, alarms });
  const pending = ["a1", "a2", "a3"].map((alarm_id) =>
    update(client, {
      idempotency_key: alarm_id,
      alarm_id,
      expected_revision: 2,
      changes: { ...at("06:00") },
    }),
  );
  const sent = await fetchCommands(client, 3);
  const [first, second, third] = ["a1", "a2", "a3"].map((id) =>
    sent.find(({ alarm_id }) => alarm_id === id),
  );
  // The owner toggled a1 again after the list was sent.
  const toggled = refused(first, {
    status: "conflict",
    code: "stale_revision",
    current_revision: 3,
  });
  for (const change of [
    { current_revision: 2 },
    { current_revision: 0 },
    { current_revision: undefined },
    { code: "something_else" },
  ])
    assert.equal(
      (await phone(client.key, "ack", { ...toggled, ...change })).status,
      400,
      JSON.stringify(change),
    );
  assert.equal((await phone(client.key, "ack", toggled)).status, 200);
  // The owner deleted a2.
  assert.equal(
    (
      await phone(
        client.key,
        "ack",
        refused(second, { status: "conflict", code: "alarm_not_found" }),
      )
    ).status,
    200,
  );
  assert.equal(
    (
      await phone(
        client.key,
        "ack",
        refused(third, {
          status: "failed",
          code: "exact_alarm_access_required",
        }),
      )
    ).status,
    200,
  );
  assert.deepEqual(await Promise.all(pending), [
    {
      request_id: first.request_id,
      alarm_id: "a1",
      status: "conflict",
      code: "stale_revision",
      current_revision: 3,
      next_action: "correct_input",
    },
    {
      request_id: second.request_id,
      alarm_id: "a2",
      status: "conflict",
      code: "alarm_not_found",
      next_action: "correct_input",
    },
    {
      request_id: third.request_id,
      status: "failed",
      code: "exact_alarm_access_required",
      next_action: "user_intervention",
    },
  ]);
  assert.deepEqual(await commands(client), []);
});

test("a move expires at the earlier time and a snoozed alarm counts from its next ring", async () => {
  const client = await connect("150004");
  const copy = (alarm_id, fields = {}) => ({
    ...airport,
    alarm_id,
    external_id: alarm_id,
    ...fields,
  });
  // a3 to a5 are snoozed until 07:10.
  const snoozed = { snoozed_until: "2099-01-15T01:40:00Z" };
  const alarms = [
    copy("a1"),
    copy("a2"),
    copy("a3", snoozed),
    copy("a4", snoozed),
    copy("a5", snoozed),
  ];
  await share(client, { version: 1, alarms });
  const asks = {
    a1: { ...at("08:00") },
    a2: { ...at("06:00") },
    a3: { label: "Taxi" },
    a4: { ...at("09:00") },
    a5: { ...at("07:05") },
  };
  const pending = Object.entries(asks).map(([alarm_id, changes]) =>
    update(client, {
      idempotency_key: alarm_id,
      alarm_id,
      expected_revision: 2,
      changes,
    }),
  );
  const deadlines = async (count) =>
    Object.fromEntries(
      (await fetchCommands(client, count)).map(({ alarm_id, deadline }) => [
        alarm_id,
        deadline,
      ]),
    );
  const expected = {
    // From 07:00 to 08:00 expires at 07:00, and from 07:00 to 06:00 at 06:00.
    a1: "2099-01-15T01:30:00Z",
    a2: "2099-01-15T00:30:00Z",
    // A snoozed alarm's existing time is its next ring.
    a3: "2099-01-15T01:40:00Z",
    a4: "2099-01-15T01:40:00Z",
    a5: "2099-01-15T01:35:00Z",
  };
  assert.deepEqual(await deadlines(5), expected);

  // Snoozing again moves the next ring to 07:20 but never extends what was asked before.
  const later = { snoozed_until: "2099-01-15T01:50:00Z" };
  await share(client, {
    version: 2,
    alarms: alarms.map((alarm) =>
      alarm.snoozed_until ? { ...alarm, ...later } : alarm,
    ),
  });
  assert.deepEqual(await deadlines(5), expected);
  const fresh = update(client, {
    idempotency_key: "k9",
    alarm_id: "a3",
    expected_revision: 2,
    changes: { label: "Cab" },
  });
  const newest = (await fetchCommands(client, 6)).find(
    ({ changes }) => changes.label === "Cab",
  );
  assert.equal(newest.deadline, "2099-01-15T01:50:00Z");
  assert.equal(newest.sequence, 3);
  for (const result of await Promise.all([...pending, fresh]))
    assert.equal(result.status, "queued");
});

test("a confirmed move counts before the phone sends its list again", async () => {
  const client = await connect("150005");
  await share(client, { version: 1, alarms: [airport] });
  const move = update(client, {
    idempotency_key: "k1",
    alarm_id: "a1",
    expected_revision: 2,
    changes: { ...at("06:00") },
  });
  const [moved] = await fetchCommands(client);
  assert.equal(moved.changes.scheduled_at, "2099-01-15T00:30:00Z");
  await phone(client.key, "ack", applied(moved));
  assert.equal((await move).revision, 3);

  // The saved list still says revision 2 at 07:00.
  const stale = await update(client, {
    idempotency_key: "k2",
    alarm_id: "a1",
    expected_revision: 2,
    changes: { label: "Taxi" },
  });
  assert.equal(stale.status, "conflict");
  assert.equal(stale.current_revision, 3);
  const rename = update(client, {
    idempotency_key: "k3",
    alarm_id: "a1",
    expected_revision: 3,
    changes: { label: "Taxi" },
  });
  const [renamed] = await fetchCommands(client);
  assert.equal(renamed.expected_revision, 3);
  assert.equal(renamed.sequence, 3);
  assert.equal(renamed.deadline, "2099-01-15T00:30:00Z");
  await phone(client.key, "ack", applied(renamed));
  assert.equal((await rename).revision, 4);
});

test("only valid changes to a known alarm are accepted", async () => {
  const client = await connect("150006");
  await share(client, { version: 1, alarms: [airport] });
  const valid = {
    idempotency_key: "k1",
    alarm_id: "a1",
    expected_revision: 2,
    changes: { label: "Taxi" },
  };
  const invalid = (code = "invalid_input") => ({
    status: "failed",
    code,
    next_action: "correct_input",
  });
  const cases = [
    [{ expected_revision: undefined }],
    [{ expected_revision: 0 }],
    [{ expected_revision: 1.5 }],
    [{ expected_revision: "2" }],
    [{ alarm_id: undefined }],
    [{ alarm_id: "" }],
    [{ changes: undefined }],
    [{ changes: {} }],
    [{ changes: [] }],
    [{ changes: null }],
    [{ changes: { date: "2099-01-15" } }],
    [{ changes: { date: "2099-01-15", time: "08:00" } }],
    [{ changes: { time: "08:00", time_zone: "Asia/Kolkata" } }],
    [{ changes: { ...at("8:00") } }],
    [
      { changes: { ...at("08:00"), time_zone: "Mars/Base" } },
      "invalid_time_zone",
    ],
    [{ changes: { date: null, time: null, time_zone: null } }],
    [{ changes: { enabled: true } }],
    [{ changes: { last_time_changed_by: "g9" } }],
    [{ changes: { revision: 5 } }],
    [{ changes: { external_source: "calendar", external_id: "e9" } }],
    [{ changes: { label: "x".repeat(101) } }],
    [{ changes: { label: 7 } }],
    [{ changes: { metadata: { flight: { number: "AI101" } } } }],
    [{ changes: { metadata: { enabled: false } } }],
    [{ changes: { metadata: [] } }],
    [{ changes: { offset_minutes: -1 } }],
    [{ changes: { reference_time: "2099-01-15T07:30" } }],
    [{ enabled: false }],
    [{ changes: { ...at("04:00"), date: "2000-01-01" } }, "expired"],
    [{ alarm_id: "missing" }, "unknown_alarm"],
  ];
  for (const [index, [change, code]] of cases.entries()) {
    const input = { ...valid, idempotency_key: "bad" + index, ...change };
    for (const key of Object.keys(change))
      if (change[key] === undefined) delete input[key];
    assert.deepEqual(
      await update(client, input),
      invalid(code),
      JSON.stringify(change),
    );
  }
  assert.deepEqual(await commands(client), []);

  // A key belongs to one request, whichever tool used it first.
  const created = set(client, { idempotency_key: "taken", ...at("05:00") });
  const [creation] = await fetchCommands(client);
  await phone(client.key, "ack", {
    request_id: creation.request_id,
    alarm_id: creation.alarm_id,
    sequence: 1,
    status: "applied",
    revision: 1,
    applied_at: new Date(now()).toISOString(),
  });
  assert.equal((await created).status, "confirmed");
  assert.deepEqual(
    await update(client, { ...valid, idempotency_key: "taken" }),
    invalid("idempotency_key_reused"),
  );

  // Null removes an optional field. Metadata is replaced as a whole.
  const cleared = update(client, {
    ...valid,
    changes: {
      label: null,
      reference_time: null,
      offset_minutes: null,
      metadata: null,
    },
  });
  const [command] = await fetchCommands(client);
  assert.deepEqual(command.changes, {
    label: null,
    reference_time: null,
    offset_minutes: null,
    metadata: null,
  });
  assert.deepEqual(
    await update(client, { ...valid, changes: { label: "Other" } }),
    invalid("idempotency_key_reused"),
  );
  assert.deepEqual(
    await set(client, { idempotency_key: "k1", ...at("05:00") }),
    invalid("idempotency_key_reused"),
  );
  await phone(client.key, "ack", applied(command));
  assert.equal((await cleared).status, "confirmed");

  const replaced = update(client, {
    idempotency_key: "k2",
    alarm_id: "a1",
    expected_revision: 3,
    changes: {
      ...at("06:30"),
      reference_time: "2099-01-15T07:30:00+05:30",
      offset_minutes: 60,
      metadata: { gate: "B4" },
    },
  });
  const [move] = await fetchCommands(client);
  assert.deepEqual(move.changes, {
    scheduled_at: "2099-01-15T01:00:00Z",
    reference_time: "2099-01-15T02:00:00Z",
    offset_minutes: 60,
    metadata: { gate: "B4" },
  });
  await phone(client.key, "ack", applied(move));
  assert.equal((await replaced).revision, 4);
});

test("an update stops at its deadline and only proof of timely application confirms it", async () => {
  const client = await connect("150007");
  const soon = new Date(Math.ceil(now() / 60000) * 60000 + 5 * 60000);
  const alarm = { ...airport, scheduled_at: soon.toISOString() };
  await share(client, { version: 1, alarms: [alarm] });
  const rename = update(client, {
    idempotency_key: "k1",
    alarm_id: "a1",
    expected_revision: 2,
    changes: { label: "Taxi" },
  });
  const [command] = await fetchCommands(client);
  const timely = applied(command);
  await skip(client.key, 6 * 60000);
  assert.deepEqual(await commands(client), []);
  const expired = (await list(client, { request_id: command.request_id }))
    .request;
  assert.equal(expired.status, "expired");
  assert.match(expired.warning, /may have been applied/);
  assert.equal((await phone(client.key, "ack", applied(command))).status, 400);
  assert.equal((await phone(client.key, "ack", timely)).status, 200);
  assert.equal(
    (await list(client, { request_id: command.request_id })).request.status,
    "confirmed",
  );
  await rename;

  // An alarm that is ringing now can no longer be changed.
  await share(client, {
    version: 2,
    alarms: [{ ...alarm, alarm_id: "a2", external_id: "a2" }],
  });
  assert.deepEqual(
    await update(client, {
      idempotency_key: "k2",
      alarm_id: "a2",
      expected_revision: 2,
      changes: { label: "Taxi" },
    }),
    { status: "failed", code: "expired", next_action: "correct_input" },
  );
});

test("updating an alarm the phone's list no longer has reports it gone without reaching the phone (#138)", async () => {
  const client = await connect("150020");
  await share(client, { version: 1, alarms: [airport] });
  // The person deletes it on the phone, which shares its list again.
  await share(client, { version: 2, alarms: [] });
  const input = {
    idempotency_key: "u1",
    alarm_id: "a1",
    expected_revision: 2,
    changes: { label: "Taxi" },
  };
  const gone = await update(client, input);
  // The same answer the phone gives for an alarm it no longer has (#15).
  assert.deepEqual(gone, {
    request_id: gone.request_id,
    alarm_id: "a1",
    status: "conflict",
    code: "alarm_not_found",
    next_action: "correct_input",
  });
  assert.deepEqual(await commands(client), []);
  assert.deepEqual(await update(client, input), gone);
  assert.deepEqual(
    (await list(client, { request_id: gone.request_id })).request,
    gone,
  );
  // An ID the Worker never knew still asks for a correction.
  assert.deepEqual(
    await update(client, { ...input, idempotency_key: "u2", alarm_id: "a2" }),
    { status: "failed", code: "unknown_alarm", next_action: "correct_input" },
  );
});
