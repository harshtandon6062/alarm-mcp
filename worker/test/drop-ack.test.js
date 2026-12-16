import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/drop-ack.js";
process.env.DROP_ACK_UNTIL = new Date(Date.now() + 8000).toISOString();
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
  for (;;) {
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
}

test("the live check loses one confirmation, stays queued and turns itself off", async () => {
  const client = await connect("140001");
  const late = await connect("140002");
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
  assert.equal((await phone(client.key, "ack", ack)).status, 200);
  const repeated = await set(client, "drop");
  assert.equal(repeated.status, "confirmed");
  assert.equal(repeated.request_id, ack.request_id);

  // The time limit has passed, so another phone loses nothing.
  assert.ok(Date.now() > Date.parse(process.env.DROP_ACK_UNTIL));
  const second = set(late, "late");
  assert.equal((await phone(late.key, "ack", await applied(late))).status, 200);
  assert.equal((await second).status, "confirmed");
  assert.equal((await send("/mcp", { method: "POST" })).status, 401);
});
