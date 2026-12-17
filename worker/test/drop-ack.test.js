import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/drop-ack.js";
process.env.DROP_ACK_UNTIL = new Date(Date.now() + 120000).toISOString();
const { connect, rpc, phone, secret, send, restart, dispose } =
  await import("./client.js");
after(dispose);

const set = async (client, idempotency_key) =>
  (
    await rpc(client.access_token, "tools/call", {
      name: "set_alarm",
      arguments: {
        idempotency_key,
        date: "2099-01-15",
        time: "07:00",
        time_zone: "Asia/Kolkata",
      },
    })
  ).structuredContent;
async function applied(client) {
  for (let attempt = 0; attempt < 40; attempt++) {
    const [command] = (await (await phone(client.key, "fetch")).json())
      .commands;
    if (command)
      return {
        request_id: command.request_id,
        alarm_id: command.alarm_id,
        status: "applied",
        sequence: 1,
        revision: 1,
        applied_at: new Date().toISOString(),
      };
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("No pending command after 40 fetches");
}

test("the live check loses only one confirmation across a restart before cut-off", async () => {
  const client = await connect("140001");
  const first = set(client, "drop");
  const ack = await applied(client);
  assert.equal((await phone(secret(), "ack", ack)).status, 401);
  assert.equal(
    (await phone(client.key, "ack", { ...ack, alarm_id: "wrong" })).status,
    400,
  );
  assert.equal((await phone(client.key, "ack", ack)).status, 503);
  assert.equal((await first).status, "queued");
  await restart();
  assert.ok(Date.now() < Date.parse(process.env.DROP_ACK_UNTIL));
  assert.equal((await phone(client.key, "ack", ack)).status, 200);
  const repeated = await set(client, "drop");
  assert.equal(repeated.status, "confirmed");
  assert.equal(repeated.request_id, ack.request_id);
});

test("after cut-off the live check accepts even a first confirmation", async () => {
  await restart({ dropAckUntil: new Date(Date.now() - 1000).toISOString() });
  const late = await connect("140002");
  const second = set(late, "late");
  assert.equal((await phone(late.key, "ack", await applied(late))).status, 200);
  assert.equal((await second).status, "confirmed");
  assert.equal((await send("/mcp", { method: "POST" })).status, 401);
});
