// Housekeeping cost (free-tier capacity review). Every contact runs a
// housekeeping pass, so a pass that has nothing to remove must not scan the
// helper tables against every kept request. Retention itself is unchanged:
// once a request goes, its helper rows go with it.
import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/worker.js";
const { connect, rpc, phone, dispose, now, skip, housekeeping } =
  await import("./client.js");

after(dispose);

const minute = 60_000;
const day = 24 * 60 * minute;
const set = (client, key, at) =>
  rpc(client.access_token, "tools/call", {
    name: "set_alarm",
    arguments: {
      idempotency_key: key,
      date: at.toISOString().slice(0, 10),
      time: at.toISOString().slice(11, 16),
      time_zone: "UTC",
    },
  });
// Creates alarms that the phone fetches and confirms, as the app does.
async function confirmed(client, count, at) {
  for (let i = 0; i < count; i++) {
    const pending = set(client, "k" + i, at);
    let command;
    for (let tries = 0; !command && tries < 60; tries++) {
      [command] = (await (await phone(client.key, "fetch")).json()).commands;
      if (!command) await new Promise((resolve) => setTimeout(resolve, 50));
    }
    assert.ok(command, "the phone receives the creation");
    const ack = await phone(client.key, "ack", {
      request_id: command.request_id,
      alarm_id: command.alarm_id,
      status: "applied",
      sequence: 1,
      revision: 1,
      applied_at: new Date(now()).toISOString(),
    });
    assert.equal(ack.status, 200);
    assert.equal((await pending).structuredContent.status, "confirmed");
  }
}

test("housekeeping with nothing to remove reads each kept request only a few times", async () => {
  const client = await connect("610001");
  const count = 30;
  const at = new Date(Math.ceil((now() + day) / minute) * minute);
  await confirmed(client, count, at);
  const pass = await housekeeping(client.key);
  assert.equal(pass.requests.length, count);
  assert.equal(pass.offered.length, count);
  assert.equal(pass.ended.length, count);
  // Each pass trims, records and removes in a few scans of the kept
  // requests. Sweeping the helper tables against every kept request took
  // about three more reads per request per helper table, on every contact.
  assert.ok(pass.read <= 4 * count, `read ${pass.read} rows for ${count}`);
});

test("when a request goes after its seven days, its helper rows go with it", async () => {
  const client = await connect("610002");
  const at = new Date(Math.ceil((now() + 10 * minute) / minute) * minute);
  await confirmed(client, 2, at);
  const before = await housekeeping(client.key);
  assert.equal(before.requests.length, 2);
  assert.equal(before.offered.length, 2);
  assert.equal(before.ended.length, 2);
  await skip(client.key, 8 * day);
  const after = await housekeeping(client.key);
  assert.deepEqual(after, {
    read: after.read,
    requests: [],
    offered: [],
    ended: [],
  });
});
