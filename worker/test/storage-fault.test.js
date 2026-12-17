import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/storage-fault.js";
const { connect, dispose, rpc, commandErrors } = await import("./client.js");
after(dispose);

test("a command storage outage gives a retry action for both tools", async () => {
  const client = await connect("150001");
  const expected = {
    status: "failed",
    code: "temporarily_unavailable",
    next_action: "retry",
  };
  for (const [name, input] of [
    [
      "set_alarm",
      {
        idempotency_key: "retry",
        date: "2099-01-15",
        time: "07:00",
        time_zone: "UTC",
      },
    ],
    ["list_alarms", { request_id: "r1" }],
  ]) {
    const result = await rpc(client.access_token, "tools/call", {
      name,
      arguments: input,
    });
    assert.deepEqual(result.structuredContent, expected);
    assert.deepEqual(JSON.parse(result.content[0].text), expected);
  }
});

test("command errors log the tool and error class without any message or time suffix", async () => {
  const client = await connect("150002");
  commandErrors.length = 0;
  await rpc(client.access_token, "tools/call", {
    name: "list_alarms",
    arguments: {},
  });
  for (
    let i = 0;
    i < 40 && !commandErrors.some((line) => line.includes("list_alarms"));
    i++
  )
    await new Promise((resolve) => setTimeout(resolve, 25));
  const output = commandErrors.join("\n");
  assert.match(output, /list_alarms.*TypeError/);
  assert.doesNotMatch(output, /Private alarm|:30:15\b/);
});
