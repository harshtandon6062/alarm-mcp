// How an assistant learns how the alarms it created ended (#29).
import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/worker.js";
const {
  browser,
  connect,
  rpc,
  phone,
  share,
  secret,
  dispose,
  initialize,
  skip,
} = await import("./client.js");

after(dispose);

const day = 24 * 60 * 60 * 1000;
const call = async (client, name, input) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: input }))
    .structuredContent;
const list = (client, input = {}) => call(client, "list_alarms", input);
const grantOf = async (client) =>
  (await initialize(client.access_token))._meta.grant_id;
const at = (ms) => new Date(ms).toISOString();
const fetched = async (key) =>
  (await (await phone(key, "fetch")).json()).commands;

// An alarm that ended, as the phone sends it with its list.
const ended = (alarm_id, created_by, outcome, change = {}) => ({
  alarm_id,
  created_by,
  scheduled_at: "2099-01-15T01:30:00Z",
  outcome,
  outcome_at: "2026-12-18T09:00:00Z",
  ...change,
});

async function twoAssistants(first, second) {
  const key = secret();
  const claude = await connect(first, key);
  const other = await connect(second, key);
  return {
    key,
    claude,
    other,
    g1: await grantOf(claude),
    g2: await grantOf(other),
  };
}

test("the assistant that created an alarm reads only the alarm ID, reference, outcome and its time", async () => {
  const { claude, other, g1, g2 } = await twoAssistants("290001", "290002");
  await share(claude, {
    version: 1,
    alarms: [],
    outcomes: [
      ended("a1", g1, "deleted", {
        external_source: "calendar:personal",
        external_id: "event7",
        label: "Airport",
        metadata: { terminal: 2 },
        reference_time: "2099-01-15T02:00:00Z",
        offset_minutes: 30,
      }),
      ended("a2", g2, "dismissed"),
      ended("a3", "user", "missed"),
    ],
  });
  assert.deepEqual((await list(claude)).outcomes, [
    {
      alarm_id: "a1",
      external_source: "calendar:personal",
      external_id: "event7",
      outcome: "deleted",
      outcome_at: "2026-12-18T09:00:00Z",
    },
  ]);
  assert.deepEqual((await list(other)).outcomes, [
    {
      alarm_id: "a2",
      outcome: "dismissed",
      outcome_at: "2026-12-18T09:00:00Z",
    },
  ]);
});

test("each of the five outcomes reaches its creator, and anything else is refused", async () => {
  const client = await connect("290003");
  const grant = await grantOf(client);
  const outcomes = ["deleted", "dismissed", "missed", "skipped", "cancelled"];
  const copy = {
    version: 1,
    alarms: [],
    outcomes: outcomes.map((outcome, i) => ended("a" + i, grant, outcome)),
  };
  assert.equal((await share(client, copy)).status, 200);
  assert.deepEqual(
    (await list(client)).outcomes.map(({ outcome }) => outcome).sort(),
    [...outcomes].sort(),
  );
  for (const bad of [
    { outcomes: {} },
    { outcomes: [null] },
    { outcomes: [ended("b1", grant, "completed")] },
    { outcomes: [ended("b1", grant, "deleted", { alarm_id: "" })] },
    { outcomes: [ended("b1", grant, "deleted", { created_by: undefined })] },
    { outcomes: [ended("b1", grant, "deleted", { outcome_at: "today" })] },
    { outcomes: [ended("b1", grant, "deleted", { scheduled_at: "soon" })] },
    {
      outcomes: [
        ended("b1", grant, "deleted", { external_id: "x".repeat(257) }),
      ],
    },
  ])
    assert.equal(
      (await share(client, { version: 2, alarms: [], ...bad })).status,
      400,
    );
  assert.equal((await list(client)).outcomes.length, 5);
});

test("an assistant with nothing that ended gets no outcomes", async () => {
  const client = await connect("290004");
  await share(client, { version: 1, alarms: [] });
  assert.ok(!("outcomes" in (await list(client))));
});

test("a record stays until seven days after the alarm was due, even when it ended early or the phone is offline", async () => {
  const client = await connect("290005");
  const grant = await grantOf(client);
  const now = Date.now();
  await share(client, {
    version: 1,
    alarms: [],
    outcomes: [
      // Deleted long before its time: kept until a week after that time.
      ended("early", grant, "deleted", {
        scheduled_at: at(now + 30 * day),
        outcome_at: at(now),
      }),
      ended("ending", grant, "missed", {
        scheduled_at: at(now - 7 * day + 60_000),
        outcome_at: at(now - 7 * day + 60_000),
      }),
      ended("gone", grant, "skipped", {
        scheduled_at: at(now - 7 * day - 1000),
        outcome_at: at(now - 7 * day - 1000),
      }),
    ],
  });
  assert.deepEqual(
    (await list(client)).outcomes.map(({ alarm_id }) => alarm_id).sort(),
    ["early", "ending"],
  );
  // The phone sends nothing more, yet the record ends on time.
  await skip(client.key, 2 * 60_000);
  assert.deepEqual(
    (await list(client)).outcomes.map(({ alarm_id }) => alarm_id),
    ["early"],
  );
});

test("disconnecting the creator removes its records at once, and a late copy cannot bring them back", async () => {
  const { key, claude, other, g1, g2 } = await twoAssistants(
    "290006",
    "290007",
  );
  const copy = (version) => ({
    version,
    alarms: [],
    outcomes: [ended("a1", g1, "deleted"), ended("a2", g2, "cancelled")],
  });
  await share(claude, copy(1));
  // A copy the phone took before the disconnection, still on its way.
  const { as_of } = await (await phone(key, "fetch")).json();
  assert.equal((await phone(key, "revoke", { grant_id: g1 })).status, 200);
  assert.deepEqual(
    (await list(other)).outcomes.map(({ alarm_id }) => alarm_id),
    ["a2"],
  );
  assert.equal((await phone(key, "sync", { ...copy(2), as_of })).status, 200);
  // Pairing the same assistant again makes a new grant that cannot read them.
  const again = await connect("290008", key);
  assert.notEqual(await grantOf(again), g1);
  assert.ok(!("outcomes" in (await list(again))));
  assert.deepEqual(
    (await list(other)).outcomes.map(({ alarm_id }) => alarm_id),
    ["a2"],
  );
});

test("an alarm's outcome is reported apart from the outcome of the request that set it", async () => {
  const client = await connect("290009");
  const grant = await grantOf(client);
  const request = await call(client, "set_alarm", {
    idempotency_key: "k1",
    date: "2099-01-15",
    time: "07:00",
    time_zone: "Asia/Kolkata",
  });
  const [command] = await fetched(client.key);
  await phone(client.key, "ack", {
    request_id: command.request_id,
    alarm_id: command.alarm_id,
    sequence: 1,
    status: "applied",
    revision: 1,
    applied_at: new Date().toISOString(),
  });
  await share(client, {
    version: 1,
    alarms: [],
    outcomes: [
      ended(command.alarm_id, grant, "cancelled", {
        scheduled_at: command.changes.scheduled_at,
      }),
    ],
  });
  const result = await list(client, { request_id: request.request_id });
  assert.equal(result.request.status, "confirmed");
  assert.equal(result.outcomes[0].alarm_id, command.alarm_id);
  assert.equal(result.outcomes[0].outcome, "cancelled");
});

test("a deleted alarm's outcome neither blocks a fresh creation for the same commitment nor lets an old request run again", async () => {
  const client = await connect("290010");
  const grant = await grantOf(client);
  const input = (idempotency_key) => ({
    idempotency_key,
    date: "2099-01-15",
    time: "07:00",
    time_zone: "Asia/Kolkata",
    external_source: "calendar:personal",
    external_id: "event7",
  });
  const first = await call(client, "set_alarm", input("k1"));
  const [command] = await fetched(client.key);
  await phone(client.key, "ack", {
    request_id: command.request_id,
    alarm_id: command.alarm_id,
    sequence: 1,
    status: "applied",
    revision: 1,
    applied_at: new Date().toISOString(),
  });
  await share(client, {
    version: 1,
    alarms: [],
    outcomes: [
      ended(command.alarm_id, grant, "deleted", {
        external_source: "calendar:personal",
        external_id: "event7",
      }),
    ],
  });
  assert.equal((await list(client)).outcomes[0].outcome, "deleted");
  // The old request keeps its first answer and is never sent again.
  const replay = await call(client, "set_alarm", input("k1"));
  assert.deepEqual(replay, {
    request_id: first.request_id,
    alarm_id: command.alarm_id,
    status: "confirmed",
    revision: 1,
    next_action: "none",
  });
  assert.deepEqual(await fetched(client.key), []);
  // A fresh key asks the phone for a new alarm for the same commitment.
  const fresh = await call(client, "set_alarm", input("k2"));
  assert.equal(fresh.status, "queued");
  const [created] = await fetched(client.key);
  assert.equal(created.request_id, fresh.request_id);
  assert.notEqual(created.alarm_id, command.alarm_id);
  assert.equal(created.changes.external_id, "event7");
});

test("pairing and the tool tell the assistant what it learns about its ended alarms and for how long", async () => {
  const { html } = await browser();
  assert.match(
    html,
    /how alarms it creates ended[^<]*seven days after they were due[^<]*never sees Recent/,
  );
  const client = await connect("290011");
  const { tools } = await rpc(client.access_token, "tools/list");
  const { description } = tools.find(({ name }) => name === "list_alarms");
  assert.match(description, /outcomes/);
  assert.match(description, /deleted, dismissed, missed, skipped or cancelled/);
  assert.match(description, /seven days after it was due/);
  assert.match(description, /alarms you created/);
});
