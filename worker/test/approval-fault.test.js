import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/approval-fault.js";
const { pending, exchange, phone, dispose, initialize } =
  await import("./client.js");
after(dispose);

test("only an allowed request can repair a missing phone grant before token exchange", async () => {
  const cancelled = await pending("160001");
  assert.equal((await cancelled.finish()).status, 202);
  assert.equal((await cancelled.decide("cancel")).status, 200);
  assert.equal((await cancelled.finish()).status, 400);
  assert.equal((await phone(cancelled.key, "fetch")).status, 401);

  // The very first grant write is still unused on this installation.
  const request = await pending("160002", cancelled.key);
  assert.equal((await request.decide("allow")).status, 500);
  assert.equal((await phone(request.key, "fetch")).status, 401);
  const register = () =>
    phone(request.key, "register", { token: "local-device" });
  assert.equal((await register()).status, 401);
  const client = await exchange(request);
  assert.equal((await register()).status, 200);
  assert.equal(
    (await initialize(client.access_token))._meta.grant_id,
    request.request_id,
  );
  assert.equal((await phone(client.key, "fetch")).status, 200);
  assert.equal((await request.finish()).status, 400);
});
