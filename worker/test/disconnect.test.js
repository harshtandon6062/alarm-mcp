import { test, after } from "node:test";
import assert from "node:assert/strict";
import {
  connect,
  dispose,
  callback,
  form,
  initialize,
  pending,
  phone,
  resource,
  rpc,
  secret,
  send,
  storedGrants,
} from "./client.js";

after(dispose);

const input = (key, change = {}) => ({
  idempotency_key: key,
  date: "2099-01-15",
  time: "07:00",
  time_zone: "Asia/Kolkata",
  label: "Airport",
  ...change,
});
const call = async (client, name, args) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: args }))
    .structuredContent;
const set = (client, key, change) =>
  call(client, "set_alarm", input(key, change));
const list = (client, args) => call(client, "list_alarms", args);
const grantOf = async (client) =>
  (await initialize(client.access_token))._meta.grant_id;
const revoke = (key, grant_id) => phone(key, "revoke", { grant_id });
const fetched = async (key) =>
  (await (await phone(key, "fetch")).json()).commands;
const mcp = (client) =>
  send("/mcp", {
    method: "POST",
    headers: {
      authorization: "Bearer " + client.access_token,
      "content-type": "application/json",
    },
    body: JSON.stringify({ jsonrpc: "2.0", id: 1, method: "tools/list" }),
  });
const renew = (client) =>
  form("/token", {
    grant_type: "refresh_token",
    refresh_token: client.refresh_token,
    client_id: client.client_id,
    resource,
  });
// Two assistants on one phone, each with a request the phone has not fetched.
async function twoAssistants(first, second) {
  const key = secret();
  const leaving = await connect(first, key);
  const staying = await connect(second, key);
  assert.equal((await set(leaving, "k1")).status, "queued");
  assert.equal(
    (await set(staying, "k2", { time: "08:00", label: "Station" })).status,
    "queued",
  );
  return { key, leaving, staying, grant: await grantOf(leaving) };
}

test("disconnecting one assistant rejects its access and renewal at once", async () => {
  const { key, leaving, grant } = await twoAssistants("200001", "200002");
  const { installation_id } = (await initialize(leaving.access_token))._meta;
  assert.equal(await storedGrants(installation_id), 2);
  const revoked = await revoke(key, grant);
  assert.equal(revoked.status, 200);
  assert.deepEqual(await revoked.json(), { status: "revoked" });
  const refused = await mcp(leaving);
  assert.equal(refused.status, 401);
  assert.match(refused.headers.get("www-authenticate"), /invalid_token/);
  // The stored grant and its tokens are removed too.
  assert.equal(await storedGrants(installation_id), 1);
  const renewal = await renew(leaving);
  assert.equal(renewal.status, 400);
  assert.equal((await renewal.json()).error, "invalid_grant");
});

test("disconnecting one assistant keeps the other's access and work", async () => {
  const { key, staying, grant } = await twoAssistants("200003", "200004");
  const before = await set(staying, "k2", { time: "08:00", label: "Station" });
  assert.equal((await revoke(key, grant)).status, 200);
  assert.equal((await mcp(staying)).status, 200);
  const renewal = await renew(staying);
  assert.equal(renewal.status, 200);
  const renewed = { ...staying, ...(await renewal.json()) };
  assert.equal((await mcp(renewed)).status, 200);
  const commands = await fetched(key);
  assert.deepEqual(
    commands.map((command) => command.request_id),
    [before.request_id],
  );
  assert.equal(
    (await list(renewed, { request_id: before.request_id })).request.status,
    "queued",
  );
});

test("the disconnected assistant's pending work is discarded, including cancellations", async () => {
  const key = secret();
  const leaving = await connect("200005", key);
  // Another assistant keeps the phone connected.
  await connect("200010", key);
  const grant = await grantOf(leaving);
  const queued = await set(leaving, "k1");
  // The phone receives the creation, so cancelling it needs the phone too.
  assert.equal((await fetched(key)).length, 1);
  const cancelling = await call(leaving, "cancel_alarm", {
    idempotency_key: "c1",
    target_request_id: queued.request_id,
  });
  assert.equal(cancelling.status, "queued");
  assert.equal(
    (await fetched(key)).filter((c) => c.operation === "cancel_alarm").length,
    1,
  );
  assert.equal((await revoke(key, grant)).status, 200);
  assert.deepEqual(await fetched(key), []);
  // A receipt the phone saved before it disconnected is received and changes nothing.
  const ack = await phone(key, "ack", {
    request_id: queued.request_id,
    alarm_id: queued.alarm_id,
    sequence: 1,
    status: "applied",
    revision: 1,
    applied_at: new Date().toISOString(),
  });
  assert.equal(ack.status, 200);
});

test("a repeated disconnection succeeds, even after the last assistant is gone", async () => {
  const key = secret();
  const only = await connect("200006", key);
  const grant = await grantOf(only);
  assert.equal((await revoke(key, grant)).status, 200);
  // With no assistant left the phone has no work to fetch.
  assert.equal((await phone(key, "fetch")).status, 401);
  // The first reply may have been lost.
  assert.equal((await revoke(key, grant)).status, 200);
  assert.equal((await revoke(key, "not-a-grant")).status, 400);
  assert.equal((await phone(secret(), "revoke", {})).status, 400);
});

test("pairing again never resumes discarded work", async () => {
  const key = secret();
  const leaving = await connect("200007", key);
  const grant = await grantOf(leaving);
  const queued = await set(leaving, "k1");
  assert.equal((await revoke(key, grant)).status, 200);
  const returning = await connect("200008", key);
  assert.notEqual(await grantOf(returning), grant);
  assert.deepEqual(await fetched(key), []);
  assert.deepEqual(
    (await list(returning, { request_id: queued.request_id })).request,
    { status: "unavailable", next_action: "none" },
  );
  const fresh = await set(returning, "k1");
  assert.equal(fresh.status, "queued");
  assert.notEqual(fresh.request_id, queued.request_id);
  assert.deepEqual(
    (await fetched(key)).map((command) => command.request_id),
    [fresh.request_id],
  );
});

test("an approval disconnected before the browser finishes never grants access", async () => {
  const key = secret();
  const client = await pending("200009", key);
  assert.equal((await client.decide("allow")).status, 200);
  assert.equal((await revoke(key, client.request_id)).status, 200);
  const finished = await client.finish();
  assert.equal(finished.status, 400);
});

test("a code issued before the disconnection is not exchanged for tokens", async () => {
  const key = secret();
  const client = await pending("200011", key);
  assert.equal((await client.decide("allow")).status, 200);
  const redirect = await client.finish();
  assert.equal(redirect.status, 303);
  const code = new URL(redirect.headers.get("location")).searchParams.get(
    "code",
  );
  assert.equal((await revoke(key, client.request_id)).status, 200);
  const exchanged = await form("/token", {
    client_id: client.client_id,
    resource,
    grant_type: "authorization_code",
    redirect_uri: callback,
    code_verifier: client.code_verifier,
    code,
  });
  assert.equal(exchanged.status, 400);
  assert.equal((await exchanged.json()).error, "invalid_grant");
});
