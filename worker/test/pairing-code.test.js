// Who picks the six-digit pairing code, and what /phone/start tells a caller (#109).
import { test, after } from "node:test";
import assert from "node:assert/strict";
// The test entry point shows which codes the Worker still holds.
process.env.WORKER_ENTRY = "test/worker.js";
const { browser, dispose, heldCodes, phone, secret } = await import(
  "./client.js"
);

after(dispose);

const start = async (key) => {
  const response = await phone(key, "start");
  assert.equal(response.status, 200);
  const { code } = await response.json();
  assert.match(code, /^\d{6}$/);
  return code;
};

test("/phone/start answers the same whether or not another phone holds a code", async () => {
  const held = await start(secret());
  // Any other code the caller might try. Whether someone holds it makes no difference.
  const free = held === "999990" ? "999991" : "999990";
  const onHeld = await phone(secret(), "start", { code: held });
  const onFree = await phone(secret(), "start", { code: free });
  assert.equal(onHeld.status, onFree.status);
  assert.equal(onHeld.status, 200);
  const [heldReply, freeReply] = [await onHeld.json(), await onFree.json()];
  assert.deepEqual(Object.keys(heldReply).sort(), Object.keys(freeReply).sort());
  assert.notEqual(heldReply.code, held);
});

test("regenerating a code frees the previous one", async () => {
  const key = secret();
  const first = await start(key);
  let second;
  // A fresh draw can repeat the freed code, about once in a million.
  do second = await start(key);
  while (second === first);
  const codes = await heldCodes();
  assert.ok(codes.includes(second));
  assert.ok(!codes.includes(first), "the replaced code is no longer held");
  assert.equal((await (await browser()).enter(first)).status, 400);
});
