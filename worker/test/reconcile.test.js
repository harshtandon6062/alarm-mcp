// Resolving late confirmations (#19): after a request's deadline the Worker asks
// the phone what became of every request still without an answer, accepts only
// proof of timely application or the phone's word that it never had the request,
// and keeps each outcome only as long as it is needed.
import { test, after } from "node:test";
import assert from "node:assert/strict";
import { isDeepStrictEqual } from "node:util";

process.env.WORKER_ENTRY = "test/worker.js";
const {
  connect: connectClient,
  rpc,
  phone,
  share,
  dispose,
  now,
  skip: skipClock,
  initialize,
  form,
  resource,
  stored,
} = await import("./client.js");

after(dispose);

const minute = 60_000;
// Moves the clock on and renews the assistant's access, which lasts an hour.
async function skip(key, ms, client = clients.get(key)) {
  await skipClock(key, ms);
  if (ms < 30 * minute) return;
  const token = await form("/token", {
    client_id: client.client_id,
    resource,
    grant_type: "refresh_token",
    refresh_token: client.refresh_token,
  });
  assert.equal(token.status, 200);
  Object.assign(client, await token.json());
}
const clients = new Map();
const connect = async (code) => {
  const client = await connectClient(code);
  clients.set(client.key, client);
  return client;
};
const day = 24 * 60 * minute;
const call = async (client, name, input) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: input }))
    .structuredContent;
const set = (client, input) => call(client, "set_alarm", input);
const update = (client, input) => call(client, "update_alarm", input);
const cancel = (client, input) => call(client, "cancel_alarm", input);
const list = (client, input = {}) => call(client, "list_alarms", input);
const lookup = async (client, request_id) =>
  (await list(client, { request_id })).request;
const fetched = async (client) =>
  await (await phone(client.key, "fetch")).json();
async function fetchCommands(client, count = 1) {
  for (let i = 0; i < 60; i++) {
    const { commands } = await fetched(client);
    if (commands.length >= count) return commands;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("No command");
}
const grantOf = async (client) =>
  (await initialize(client.access_token))._meta.grant_id;
// A UTC time some whole minutes ahead of the Worker's clock.
function ahead(minutes) {
  const at = new Date(Math.ceil(now() / minute) * minute + minutes * minute);
  return {
    date: at.toISOString().slice(0, 10),
    time: at.toISOString().slice(11, 16),
    time_zone: "UTC",
    scheduled_at: at.toISOString().replace(".000Z", "Z"),
  };
}
const creation = (key, when, extra = {}) => ({
  idempotency_key: key,
  date: when.date,
  time: when.time,
  time_zone: when.time_zone,
  label: "Airport",
  ...extra,
});
const answer = (client, command, fields) =>
  phone(client.key, "ack", {
    request_id: command.request_id,
    alarm_id: command.alarm_id,
    operation: command.operation,
    sequence: command.sequence,
    ...fields,
  });
const notDelivered = { status: "failed", code: "not_delivered" };

test("after its deadline the phone is asked about a creation it never answered, and timely proof confirms it", async () => {
  const client = await connect("190001");
  const when = ahead(5);
  const pending = set(client, creation("k1", when));
  const [command] = await fetchCommands(client);
  // The phone applied it in time, but the confirmation was lost.
  const appliedAt = new Date(now()).toISOString();
  const queued = await pending;
  assert.equal(queued.status, "queued");
  await skip(client.key, 6 * minute);
  assert.deepEqual(await lookup(client, queued.request_id), {
    request_id: queued.request_id,
    status: "expired",
    warning: "Application is unconfirmed. The alarm may still ring.",
    next_action: "none",
  });
  // Nothing is offered for application, only a question with no details but the time.
  const reply = await fetched(client);
  assert.deepEqual(reply.commands, []);
  assert.deepEqual(reply.reconcile, [
    {
      operation: "set_alarm",
      request_id: queued.request_id,
      alarm_id: queued.alarm_id,
      grant_id: await grantOf(client),
      sequence: 1,
      scheduled_at: when.scheduled_at,
    },
  ]);
  // Application at or after the deadline is never accepted.
  assert.equal(
    (
      await answer(client, command, {
        status: "applied",
        revision: 1,
        applied_at: new Date(now()).toISOString(),
      })
    ).status,
    400,
  );
  assert.equal(
    (
      await answer(client, command, {
        status: "applied",
        revision: 1,
        applied_at: appliedAt,
      })
    ).status,
    200,
  );
  const confirmed = {
    request_id: queued.request_id,
    alarm_id: queued.alarm_id,
    status: "confirmed",
    revision: 1,
    next_action: "none",
  };
  assert.deepEqual(await lookup(client, queued.request_id), confirmed);
  assert.deepEqual(await set(client, creation("k1", when)), confirmed);
  assert.equal((await fetched(client)).reconcile, undefined);
});

test("the phone's word that it never had a creation is a verified failure, accepted only after the deadline", async () => {
  const client = await connect("190002");
  const when = ahead(5);
  const queued = await set(client, creation("k1", when));
  // The phone was out of reach until after the alarm's time.
  const edit = await update(client, {
    idempotency_key: "u1",
    target_request_id: queued.request_id,
    changes: { label: "Taxi" },
  });
  assert.equal(edit.status, "queued");
  const question = {
    request_id: queued.request_id,
    alarm_id: queued.alarm_id,
    operation: "set_alarm",
    sequence: 1,
  };
  // Before the deadline the phone could still receive it, so its word proves nothing.
  assert.equal((await answer(client, question, notDelivered)).status, 400);
  await skip(client.key, 6 * minute);
  const [asked] = (await fetched(client)).reconcile;
  assert.equal(asked.request_id, queued.request_id);
  assert.equal((await answer(client, asked, notDelivered)).status, 200);
  const failed = {
    request_id: queued.request_id,
    status: "failed",
    code: "not_delivered",
    next_action: "none",
  };
  assert.deepEqual(await lookup(client, queued.request_id), failed);
  assert.deepEqual(await set(client, creation("k1", when)), failed);
  // The edit folded into it shares its outcome.
  assert.deepEqual(await lookup(client, edit.request_id), {
    request_id: edit.request_id,
    status: "failed",
    code: "not_delivered",
    target_request_id: queued.request_id,
    next_action: "none",
  });
  assert.equal((await fetched(client)).reconcile, undefined);
  // A repeat is accepted, any other answer is not.
  assert.equal((await answer(client, asked, notDelivered)).status, 200);
  assert.equal(
    (
      await answer(client, asked, {
        status: "applied",
        revision: 1,
        applied_at: new Date(now() - 7 * minute).toISOString(),
      })
    ).status,
    400,
  );
});

// An alarm the phone shared, due at the given time.
const listed = (when, fields = {}) => ({
  alarm_id: "a1",
  revision: 1,
  enabled: true,
  scheduled_at: when.scheduled_at,
  label: "Airport",
  created_by: "user",
  last_modified_by: "user",
  last_modified_at: "2026-12-14T18:05:00Z",
  last_time_changed_by: "user",
  ...fields,
});

test("updates and cancellations are reconciled after their deadline in the same way", async () => {
  const client = await connect("190003");
  const when = ahead(5);
  await share(client, {
    version: 1,
    alarms: [listed(when), listed(when, { alarm_id: "a2" })],
  });
  const grant_id = await grantOf(client);
  const renaming = update(client, {
    idempotency_key: "u1",
    alarm_id: "a1",
    expected_revision: 1,
    changes: { label: "Taxi" },
  });
  const [sent] = await fetchCommands(client);
  // The phone renamed it in time and its answer was lost.
  const appliedAt = new Date(now()).toISOString();
  const rename = await renaming;
  const removal = await cancel(client, {
    idempotency_key: "c1",
    alarm_id: "a2",
    expected_revision: 1,
  });
  assert.equal(removal.status, "queued");
  await share(client, { version: 2, alarms: [listed(when)] });
  assert.deepEqual(await lookup(client, removal.request_id), removal);
  const other = await connectClient("190099", client.key);
  assert.deepEqual(await lookup(other, removal.request_id), {
    status: "unavailable",
    next_action: "none",
  });
  // Before the deadline neither question is asked and neither answer counts.
  assert.equal((await fetched(client)).reconcile, undefined);
  const removalQuestion = {
    request_id: removal.request_id,
    alarm_id: "a2",
    operation: "cancel_alarm",
    sequence: 2,
  };
  assert.equal(
    (await answer(client, removalQuestion, notDelivered)).status,
    400,
  );
  await skip(client.key, 6 * minute);
  assert.equal((await lookup(client, rename.request_id)).status, "expired");
  assert.deepEqual((await fetched(client)).reconcile, [
    {
      operation: "cancel_alarm",
      request_id: removal.request_id,
      alarm_id: "a2",
      grant_id,
      sequence: 2,
    },
    {
      operation: "update_alarm",
      request_id: rename.request_id,
      alarm_id: "a1",
      grant_id,
      sequence: 2,
    },
  ]);
  assert.equal(
    (
      await answer(client, sent, {
        status: "applied",
        revision: 2,
        applied_at: appliedAt,
      })
    ).status,
    200,
  );
  assert.deepEqual(await lookup(client, rename.request_id), {
    request_id: rename.request_id,
    alarm_id: "a1",
    status: "confirmed",
    revision: 2,
    next_action: "none",
  });
  assert.equal(
    (await answer(client, removalQuestion, notDelivered)).status,
    200,
  );
  const failed = {
    request_id: removal.request_id,
    status: "failed",
    code: "not_delivered",
    next_action: "none",
  };
  assert.deepEqual(
    await cancel(client, {
      idempotency_key: "c1",
      alarm_id: "a2",
      expected_revision: 1,
    }),
    failed,
  );
  assert.equal((await fetched(client)).reconcile, undefined);
  assert.deepEqual(await lookup(client, removal.request_id), failed);
  // Once one answer is saved no other replaces it.
  assert.equal((await answer(client, sent, notDelivered)).status, 400);
});

test("a cancellation of a creation the phone may have had keeps naming that creation", async () => {
  const client = await connect("190004");
  const when = ahead(5);
  const queued = await set(client, creation("k1", when));
  await fetchCommands(client);
  const withdrawal = await cancel(client, {
    idempotency_key: "c1",
    target_request_id: queued.request_id,
  });
  assert.equal(withdrawal.status, "queued");
  await skip(client.key, 6 * minute);
  const reconcile = (await fetched(client)).reconcile;
  assert.deepEqual(
    reconcile.map(({ operation }) => operation),
    ["set_alarm", "cancel_alarm"],
  );
  for (const question of reconcile)
    assert.equal((await answer(client, question, notDelivered)).status, 200);
  assert.deepEqual(await lookup(client, queued.request_id), {
    request_id: queued.request_id,
    status: "failed",
    code: "not_delivered",
    next_action: "none",
  });
  assert.deepEqual(
    await cancel(client, {
      idempotency_key: "c1",
      target_request_id: queued.request_id,
    }),
    {
      request_id: withdrawal.request_id,
      status: "failed",
      code: "not_delivered",
      target_request_id: queued.request_id,
      next_action: "none",
    },
  );
});

test("an outcome is kept seven days after the request ends, and its key guards against replays until its time", async () => {
  const client = await connect("190005");
  const when = ahead(10 * 24 * 60);
  const pending = set(client, creation("k1", when));
  const [command] = await fetchCommands(client);
  assert.equal(
    (
      await answer(client, command, {
        status: "applied",
        revision: 1,
        applied_at: new Date(now()).toISOString(),
      })
    ).status,
    200,
  );
  const confirmed = await pending;
  assert.equal(confirmed.status, "confirmed");
  await skip(client.key, 7 * day - minute);
  assert.deepEqual(await lookup(client, confirmed.request_id), confirmed);
  // History ends at seven days even though the original input is still valid.
  await skip(client.key, minute);
  assert.deepEqual(await lookup(client, confirmed.request_id), {
    status: "unavailable",
    next_action: "none",
  });
  await skip(client.key, day);
  assert.deepEqual(await set(client, creation("k1", when)), confirmed);
  assert.deepEqual((await fetched(client)).commands, []);
  // Once its time has passed a replay can create nothing, so the record goes.
  await skip(client.key, 3 * day);
  assert.deepEqual(await lookup(client, confirmed.request_id), {
    status: "unavailable",
    next_action: "none",
  });
  assert.deepEqual(await set(client, creation("k1", when)), {
    status: "failed",
    code: "expired",
    next_action: "correct_input",
  });
});

test("moving an unsent creation earlier does not shorten replay protection for its original key", async () => {
  const client = await connect("190010");
  const original = creation("k1", ahead(30 * 24 * 60));
  const earlier = ahead(24 * 60);
  const queued = await set(client, original);
  assert.equal(queued.status, "queued");
  const move = await update(client, {
    idempotency_key: "u1",
    target_request_id: queued.request_id,
    changes: { date: earlier.date, time: earlier.time, time_zone: "UTC" },
  });
  assert.equal(move.status, "queued");
  const { commands } = await fetched(client);
  assert.equal(commands.length, 1);
  const [command] = commands;
  assert.equal(command.request_id, queued.request_id);
  assert.equal(command.changes.scheduled_at, earlier.scheduled_at);
  assert.equal(command.deadline, earlier.scheduled_at);
  assert.equal(
    (
      await answer(client, command, {
        status: "applied",
        revision: 1,
        applied_at: new Date(now()).toISOString(),
      })
    ).status,
    200,
  );
  const confirmed = await lookup(client, queued.request_id);
  assert.equal(confirmed.status, "confirmed");
  assert.equal((await lookup(client, move.request_id)).status, "confirmed");

  await skip(client.key, 9 * day);
  assert.equal((await lookup(client, queued.request_id)).status, "unavailable");
  assert.deepEqual(await set(client, original), confirmed);
  assert.deepEqual((await fetched(client)).commands, []);
});

test("without FCM or client contact the Worker expires payloads and removes history seven days later", async () => {
  const client = await connect("190011");
  const when = ahead(5);
  const queued = await set(client, creation("k1", when));
  assert.equal(queued.status, "queued");
  assert.match((await stored(client.key)).requests[0].payload, /Airport/);

  // Only move the clock and inspect storage. Even refreshing OAuth would be
  // client contact. Let workerd dispatch the due alarm asynchronously.
  async function advanceTo(at, requests) {
    await skipClock(client.key, at - now());
    const expected = { requests, updates: [] };
    for (let i = 0; i < 100; i++) {
      if (isDeepStrictEqual(await stored(client.key), expected)) return;
      await new Promise((resolve) => setTimeout(resolve, 50));
    }
    assert.deepEqual(await stored(client.key), expected);
  }
  const deadline = Date.parse(when.scheduled_at);
  await advanceTo(deadline, [
    {
      request_id: queued.request_id,
      payload: JSON.stringify({ scheduled_at: when.scheduled_at }),
    },
  ]);
  await advanceTo(deadline + 7 * day, []);
});

test("an unanswered request is asked about for seven days after its deadline, and late proof restarts the seven days", async () => {
  const client = await connect("190006");
  const first = ahead(5);
  const second = ahead(6);
  const pending = [
    set(client, creation("k1", first)),
    set(client, creation("k2", second)),
  ];
  const sent = await fetchCommands(client, 2);
  const appliedAt = new Date(now()).toISOString();
  const [one, two] = await Promise.all(pending);
  await skip(client.key, 6 * day);
  assert.equal((await fetched(client)).reconcile.length, 2);
  const late = sent.find(({ request_id }) => request_id === two.request_id);
  assert.equal(
    (
      await answer(client, late, {
        status: "applied",
        revision: 1,
        applied_at: appliedAt,
      })
    ).status,
    200,
  );
  await skip(client.key, 2 * day);
  // The first ended at its deadline more than seven days ago.
  assert.equal((await fetched(client)).reconcile, undefined);
  assert.deepEqual(await lookup(client, one.request_id), {
    status: "unavailable",
    next_action: "none",
  });
  assert.equal((await lookup(client, two.request_id)).status, "confirmed");
  await skip(client.key, 6 * day);
  assert.deepEqual(await lookup(client, two.request_id), {
    status: "unavailable",
    next_action: "none",
  });
});

test("changes to an alarm keep counting up after older changes are forgotten", async () => {
  const client = await connect("190007");
  const soon = ahead(5);
  const later = ahead(30 * 24 * 60);
  await share(client, { version: 1, alarms: [listed(soon)] });
  // Moving later expires at the earlier time, so its record can go long before the alarm.
  const moving = update(client, {
    idempotency_key: "u1",
    alarm_id: "a1",
    expected_revision: 1,
    changes: { date: later.date, time: later.time, time_zone: "UTC" },
  });
  const [move] = await fetchCommands(client);
  assert.equal(move.sequence, 2);
  await answer(client, move, {
    status: "applied",
    revision: 2,
    applied_at: new Date(now()).toISOString(),
  });
  assert.equal((await moving).status, "confirmed");
  await skip(client.key, 8 * day);
  assert.equal(
    (await lookup(client, (await moving).request_id)).status,
    "unavailable",
  );
  await share(client, {
    version: 2,
    alarms: [listed(later, { revision: 2 })],
  });
  const renaming = update(client, {
    idempotency_key: "u2",
    alarm_id: "a1",
    expected_revision: 2,
    changes: { label: "Taxi" },
  });
  const [rename] = await fetchCommands(client);
  // A reused number would make the phone repeat its answer to the earlier change.
  assert.equal(rename.sequence, 3);
  await answer(client, rename, {
    status: "applied",
    revision: 3,
    applied_at: new Date(now()).toISOString(),
  });
  assert.equal((await renaming).status, "confirmed");
});

test("details nobody needs are dropped once delivery can no longer happen", async () => {
  const client = await connect("190008");
  const when = ahead(5);
  const queued = await set(
    client,
    creation("k1", when, {
      external_source: "calendar:personal",
      external_id: "event7",
      metadata: { terminal: 2 },
    }),
  );
  await share(client, { version: 1, alarms: [listed(when)] });
  const renaming = await update(client, {
    idempotency_key: "u1",
    alarm_id: "a1",
    expected_revision: 1,
    changes: { label: "Taxi", metadata: { gate: 4 } },
  });
  // While delivery is possible the phone needs every detail.
  assert.match(
    (await stored(client.key)).requests[0].payload,
    /Airport.*event7.*terminal/,
  );
  await skip(client.key, 6 * minute);
  await fetched(client);
  assert.deepEqual(await stored(client.key), {
    // Only the time stays, for the phone's notice if it never had the request,
    // and the fact that it had a reference, for the phone's late `existing` (#116).
    requests: [
      {
        request_id: queued.request_id,
        payload: JSON.stringify({
          scheduled_at: when.scheduled_at,
          has_reference: true,
        }),
      },
    ],
    // A rename leaves nothing the Worker needs.
    updates: [{ request_id: renaming.request_id, payload: null }],
  });
});

test("Claude discovers what not_delivered means and how long outcomes last", async () => {
  const client = await connect("190009");
  const { tools } = await rpc(client.access_token, "tools/list", {});
  for (const name of ["set_alarm", "update_alarm", "cancel_alarm"]) {
    const { description } = tools.find((tool) => tool.name === name);
    assert.ok(description.includes("not_delivered"), name);
  }
  const { description } = tools.find((tool) => tool.name === "list_alarms");
  assert.match(description, /seven days/);
  assert.match(description, /cancel_alarm/);
  assert.match(description, /not_delivered/);
});

test("a lost 'existing' answer sent after the deadline still settles the creation (#116)", async () => {
  const client = await connect("190030");
  const when = ahead(5);
  const reference = {
    external_source: "calendar:personal",
    external_id: "event7",
  };
  const pending = set(client, creation("k1", when, reference));
  const [command] = await fetchCommands(client);
  // The phone already had alarm m1 for this reference and left it alone, but
  // its answer was lost.
  const appliedAt = new Date(now()).toISOString();
  const queued = await pending;
  assert.equal(queued.status, "queued");
  const plain = await set(client, creation("k2", when));
  await skip(client.key, 6 * minute);
  // The reference itself is gone with the other details.
  assert.doesNotMatch(
    JSON.stringify(await stored(client.key)),
    /event7|calendar/,
  );
  const reply = await fetched(client);
  assert.deepEqual(
    reply.reconcile.map(({ request_id }) => request_id),
    [queued.request_id, plain.request_id],
  );
  const existing = (request, applied_at) =>
    answer(client, request, {
      status: "existing",
      existing_alarm_id: "m1",
      revision: 2,
      applied_at,
    });
  // Only a request that carried a reference can be answered this way, and only
  // with proof from before the deadline.
  assert.equal((await existing(reply.reconcile[1], appliedAt)).status, 400);
  assert.equal(
    (await existing(command, new Date(now()).toISOString())).status,
    400,
  );
  assert.equal((await existing(command, appliedAt)).status, 200);
  const found = {
    request_id: queued.request_id,
    alarm_id: "m1",
    status: "existing",
    revision: 2,
    next_action: "none",
  };
  assert.deepEqual(await lookup(client, queued.request_id), found);
  assert.deepEqual(await set(client, creation("k1", when, reference)), found);
  // A repeat is accepted and the phone is no longer asked about it.
  assert.equal((await existing(command, appliedAt)).status, 200);
  assert.deepEqual(
    (await fetched(client)).reconcile.map(({ request_id }) => request_id),
    [plain.request_id],
  );
});

test("an alarm the phone dropped is reported gone for seven days, then is unknown (#115)", async () => {
  const client = await connect("190031");
  const when = ahead(60 * 24 * 30);
  await share(client, { version: 1, alarms: [listed(when)] });
  await share(client, { version: 2, alarms: [] });
  const remove = (idempotency_key) =>
    cancel(client, { idempotency_key, alarm_id: "a1", expected_revision: 1 });
  assert.equal((await remove("c1")).code, "alarm_not_found");
  await skip(client.key, 7 * day - minute);
  await share(client, { version: 3, alarms: [] });
  assert.equal((await remove("c2")).code, "alarm_not_found");
  await skip(client.key, 2 * minute);
  await share(client, { version: 4, alarms: [] });
  assert.deepEqual(await remove("c3"), {
    status: "failed",
    code: "unknown_alarm",
    next_action: "correct_input",
  });
});
