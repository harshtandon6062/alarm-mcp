import { test, after } from "node:test";
import assert from "node:assert/strict";
import { connect, rpc, phone, secret, dispose, restart } from "./client.js";

after(dispose);

const list = async (client, input = {}) =>
  (
    await rpc(client.access_token, "tools/call", {
      name: "list_alarms",
      arguments: input,
    })
  ).structuredContent;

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
};

test("Claude reads the phone's latest alarms with their revisions, authors and sync time", async () => {
  const client = await connect("130001");
  const before = Date.now();
  assert.equal(
    (await phone(client.key, "sync", { version: 1, alarms: [airport] })).status,
    200,
  );
  const { synced_at, ...rest } = await list(client);
  assert.deepEqual(rest, { alarms: [airport] });
  assert.ok(
    Date.parse(synced_at) >= before && Date.parse(synced_at) <= Date.now(),
  );
});

test("a delayed older copy never replaces the current list", async () => {
  const client = await connect("130002");
  await phone(client.key, "sync", { version: 2, alarms: [] });
  const current = await list(client);
  assert.equal(
    (await phone(client.key, "sync", { version: 1, alarms: [airport] })).status,
    200,
  );
  assert.deepEqual(await list(client), current);
});

test("only a well-formed list from the paired phone is kept, without Recent or other extras", async () => {
  const client = await connect("130003");
  const extra = { ...airport, label: undefined, outcome: "Missed" };
  assert.equal(
    (
      await phone(client.key, "sync", {
        version: 1,
        alarms: [extra],
        recent: [airport],
      })
    ).status,
    200,
  );
  const { label, ...unlabelled } = airport;
  const current = await list(client);
  assert.deepEqual(current.alarms, [unlabelled]);
  assert.ok(!("recent" in current));
  for (const bad of [
    null,
    {},
    { version: 2 },
    { version: "2", alarms: [] },
    { version: 2, alarms: [null] },
    { version: 2, alarms: [{ ...airport, alarm_id: undefined }] },
    { version: 2, alarms: [{ ...airport, revision: 0 }] },
    { version: 2, alarms: [{ ...airport, enabled: "yes" }] },
    { version: 2, alarms: [{ ...airport, label: "a".repeat(101) }] },
    { version: 2, alarms: [{ ...airport, scheduled_at: "tomorrow" }] },
  ])
    assert.equal((await phone(client.key, "sync", bad)).status, 400);
  assert.equal(
    (await phone(secret(), "sync", { version: 2, alarms: [] })).status,
    401,
  );
  assert.deepEqual(await list(client), current);
});

const set = async (client, changes = {}) =>
  (
    await rpc(client.access_token, "tools/call", {
      name: "set_alarm",
      arguments: {
        idempotency_key: "k1",
        date: "2099-01-15",
        time: "07:00",
        time_zone: "Asia/Kolkata",
        ...changes,
      },
    })
  ).structuredContent;
async function fetchOne(client) {
  for (let i = 0; i < 40; i++) {
    const { commands } = await (await phone(client.key, "fetch")).json();
    if (commands.length) return commands[0];
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("No command");
}
const applied = ({ request_id, alarm_id }) => ({
  request_id,
  alarm_id,
  status: "applied",
  sequence: 1,
  revision: 1,
  applied_at: new Date().toISOString(),
});

test("a confirmed change missing from the list makes it outdated until the phone sends a newer one", async () => {
  const client = await connect("130004");
  await phone(client.key, "sync", { version: 1, alarms: [] });
  const result = set(client);
  const command = await fetchOne(client);
  assert.ok(!("warning" in (await list(client))));
  await phone(client.key, "ack", applied(command));
  await result;
  const outdated = await list(client, { request_id: command.request_id });
  assert.deepEqual(outdated.alarms, []);
  assert.equal(outdated.warning, "This list may be outdated.");
  assert.equal(outdated.request.status, "confirmed");

  // The person already dismissed it, so a current list does not have it either.
  await phone(client.key, "sync", { version: 2, alarms: [] });
  const current = await list(client, { request_id: command.request_id });
  assert.deepEqual(current.alarms, []);
  assert.ok(!("warning" in current));
  assert.equal(current.request.status, "confirmed");
});

test(
  "a list the phone has not refreshed for a minute carries a warning",
  { skip: !process.env.REAL_TIME },
  async () => {
    const client = await connect("130005");
    await phone(client.key, "sync", { version: 1, alarms: [airport] });
    const fresh = await list(client);
    assert.ok(!("warning" in fresh));
    await new Promise((resolve) => setTimeout(resolve, 61000));
    assert.deepEqual(await list(client), {
      ...fresh,
      warning: "This list may be outdated.",
    });
  },
);

test("assistants on one phone share its list but not each other's requests", async () => {
  const owner = await connect("130006");
  const result = set(owner);
  const command = await fetchOne(owner);
  await phone(owner.key, "ack", applied(command));
  await result;
  await phone(owner.key, "sync", { version: 1, alarms: [airport] });
  await restart();
  const { request_id } = command;
  const { request, ...shared } = await list(owner, { request_id });
  assert.equal(request.status, "confirmed");
  assert.deepEqual(shared.alarms, [airport]);
  assert.deepEqual(
    await list(await connect("130007", owner.key), { request_id }),
    {
      ...shared,
      request: { status: "unavailable", next_action: "none" },
    },
  );
  const stranger = await list(await connect("130008"), { request_id });
  assert.equal(stranger.alarms, null);
  assert.equal(stranger.synced_at, null);
});

test("a request missing from a current list stays unconfirmed rather than failed", async () => {
  const client = await connect("130009");
  const result = set(client);
  const { request_id, alarm_id } = await fetchOne(client);
  await phone(client.key, "sync", { version: 1, alarms: [] });
  await result;
  const { alarms, warning, request } = await list(client, { request_id });
  assert.deepEqual(alarms, []);
  assert.equal(warning, undefined);
  assert.deepEqual(request, {
    request_id,
    alarm_id,
    status: "queued",
    next_action: "none",
  });
});

test(
  "a request that expired unconfirmed is uncertain until the phone proves it was applied in time",
  { skip: !process.env.REAL_TIME },
  async () => {
    const client = await connect("130010");
    const due = new Date(Math.ceil((Date.now() + 2000) / 60000) * 60000);
    const result = set(client, {
      date: due.toISOString().slice(0, 10),
      time: due.toISOString().slice(11, 16),
      time_zone: "UTC",
    });
    const command = await fetchOne(client);
    const late = applied(command);
    await result;
    await new Promise((resolve) => setTimeout(resolve, due - Date.now() + 50));
    await phone(client.key, "sync", { version: 1, alarms: [] });
    const { request_id } = command;
    const expired = await list(client, { request_id });
    assert.deepEqual(expired.alarms, []);
    assert.equal(expired.request.status, "expired");
    assert.match(expired.request.warning, /may still ring/);
    await phone(client.key, "ack", late);
    assert.equal(
      (await list(client, { request_id })).request.status,
      "confirmed",
    );
  },
);

test("the tool description explains every field and which values are a person's", async () => {
  const client = await connect("130011");
  const { tools } = await rpc(client.access_token, "tools/list");
  const { description } = tools.find((tool) => tool.name === "list_alarms");
  for (const word of [...Object.keys(airport), "synced_at", "warning", "user"])
    assert.ok(description.includes(word), word);
});

test("a snoozed alarm shows its next ring without a new revision", async () => {
  const client = await connect("130012");
  const snoozed = { ...airport, snoozed_until: "2099-01-15T01:40:00Z" };
  await phone(client.key, "sync", { version: 1, alarms: [airport] });
  await phone(client.key, "sync", { version: 2, alarms: [snoozed] });
  const current = await list(client);
  assert.deepEqual(current.alarms, [snoozed]);
  assert.ok(!("warning" in current));
  assert.equal(
    (
      await phone(client.key, "sync", {
        version: 3,
        alarms: [{ ...airport, snoozed_until: "later" }],
      })
    ).status,
    400,
  );
  assert.deepEqual(await list(client), current);

  // An alarm that is not snoozed may leave the field out or send null.
  await phone(client.key, "sync", {
    version: 4,
    alarms: [{ ...airport, snoozed_until: null }, airport],
  });
  assert.deepEqual(
    (await list(client)).alarms.map((alarm) => alarm.snoozed_until ?? null),
    [null, null],
  );
  const { tools } = await rpc(client.access_token, "tools/list");
  const { description } = tools.find((tool) => tool.name === "list_alarms");
  assert.match(description, /snoozed_until/);
});
