import { test, after } from "node:test";
import assert from "node:assert/strict";
import {
  dispose,
  callback,
  origin,
  resource,
  send,
  phone,
  form,
  browser,
  pending,
  connect,
  initialize,
  ids,
  grantExpiry,
  clientRegistrationLifetime,
  secret,
} from "./client.js";

after(dispose);

/** Starts pairing on a phone and returns the Worker's reply, with the code it picked. */
const start = async (key) => {
  const response = await phone(key, "start");
  assert.equal(response.status, 200);
  return response.json();
};

test("MCP challenges an anonymous client and advertises OAuth discovery", async () => {
  const response = await send("/mcp", { method: "POST" });
  assert.equal(response.status, 401);
  assert.match(
    response.headers.get("www-authenticate"),
    /oauth-protected-resource/,
  );
  const info = await (
    await send("/.well-known/oauth-protected-resource/mcp")
  ).json();
  assert.equal(info.resource, resource);
  assert.deepEqual(info.authorization_servers, [origin]);
  const auth = await (
    await send("/.well-known/oauth-authorization-server")
  ).json();
  assert.equal(auth.registration_endpoint, origin + "/register");
  assert.deepEqual(auth.code_challenge_methods_supported, ["S256"]);
});

test("entering the phone code requests Claude approval but grants no access", async () => {
  const key = secret();
  const { code } = await start(key);
  const client = await browser();
  assert.equal((await client.enter(code)).status, 200);
  assert.equal((await client.finish()).status, 202);
  const pending = await (await phone(key, "status")).json();
  assert.equal(pending.assistant, "Claude");
  assert.equal(pending.status, "pending");
  assert.ok(pending.request_id);
  assert.equal((await phone(secret(), "status")).status, 404);
});

test("only the approving installation can release a single authorization for Claude", async () => {
  const client = await connect();
  const result = await initialize(client.access_token);
  assert.equal(result.serverInfo.name, "Agent Alarm");
  assert.equal((await client.finish()).status, 400);
  assert.equal((await (await browser()).enter(client.code)).status, 400);
});

test("Claude registration covers two full idle refresh windows", async () => {
  const { client_id } = await browser();
  assert.equal(await clientRegistrationLifetime(client_id), 180 * 24 * 60 * 60);
});

test("refresh preserves the approved grant and ignores caller-selected installation", async () => {
  const before = Math.floor(Date.now() / 1000);
  const first = await connect();
  const second = await connect();
  const original = ids(first);
  const other = ids(second);
  assert.ok(original?.installation_id && original?.grant_id);
  assert.notEqual(original.installation_id, other.installation_id);
  const expiry = await grantExpiry(original.installation_id);
  const ninetyDays = 90 * 24 * 60 * 60;
  assert.ok(
    expiry >= before + ninetyDays &&
      expiry <= Math.floor(Date.now() / 1000) + ninetyDays,
  );
  await new Promise((resolve) => setTimeout(resolve, 1100));
  const refreshing = Math.floor(Date.now() / 1000);
  const renew = await form("/token", {
    grant_type: "refresh_token",
    refresh_token: first.refresh_token,
    client_id: first.client_id,
    resource,
    installation_id: other.installation_id,
    grant_id: other.grant_id,
  });
  assert.equal(renew.status, 200);
  const renewed = await renew.json();
  assert.ok(
    renewed.refresh_token && renewed.access_token !== first.access_token,
  );
  const extended = await grantExpiry(original.installation_id);
  assert.ok(extended > expiry, "refresh extends the stored grant lifetime");
  assert.ok(
    extended >= refreshing + ninetyDays &&
      extended <= Math.floor(Date.now() / 1000) + ninetyDays,
  );
  // The renewed token still belongs to the first phone's grant: when that
  // phone disconnects it, the token stops working and the other one does not.
  const tools = (token) =>
    send("/mcp", {
      method: "POST",
      headers: {
        authorization: "Bearer " + token,
        "content-type": "application/json",
      },
      body: JSON.stringify({ jsonrpc: "2.0", id: 1, method: "tools/list" }),
    });
  assert.equal((await tools(renewed.access_token)).status, 200);
  const revoked = await phone(first.key, "revoke", {
    grant_id: original.grant_id,
  });
  assert.equal(revoked.status, 200);
  assert.equal((await tools(renewed.access_token)).status, 401);
  assert.equal((await tools(second.access_token)).status, 200);
});

test("the phone receives a five-minute deadline", async () => {
  const before = Date.now();
  const { expires_at } = await start(secret());
  assert.ok(expires_at >= before + 300000 && expires_at <= Date.now() + 300000);
});

test(
  "expired code cannot be claimed, approved or exchanged",
  { skip: !process.env.REAL_TIME },
  async () => {
    const key = secret();
    const { code } = await start(key);
    const waiting = await pending();
    const approved = await pending();
    await approved.decide("allow");
    await new Promise((resolve) => setTimeout(resolve, 300100));
    assert.equal((await (await browser()).enter(code)).status, 400);
    assert.equal((await waiting.decide("allow")).status, 400);
    assert.equal((await approved.finish()).status, 400);
  },
);

test("cancelling and regenerating invalidate earlier requests without crossing phones", async () => {
  const old = await pending();
  assert.equal(
    (await phone(secret(), "allow", { request_id: old.request_id })).status,
    400,
  );
  assert.equal((await old.decide("cancel")).status, 200);
  assert.equal((await old.decide("allow")).status, 400);
  assert.equal((await old.finish()).status, 400);
  const next = await pending(old.key);
  await start(old.key);
  assert.equal((await next.decide("allow")).status, 400);
  assert.equal((await next.finish()).status, 400);
  assert.equal((await (await browser()).enter(next.code)).status, 400);
});

test("a client calling itself Claude cannot substitute its own callback", async () => {
  assert.equal((await browser("https://example.org/callback")).status, 400);
});

test("five wrong suffixes lock a code even across new authorization attempts", async () => {
  const key = secret();
  const { code } = await start(key);
  const wrong = [..."0123456789"]
    .filter((digit) => digit !== code[5])
    .slice(0, 5)
    .map((digit) => code.slice(0, 5) + digit);
  const client = await browser();
  for (const guess of wrong)
    assert.equal((await client.enter(guess)).status, 400);
  assert.equal((await (await browser()).enter(code)).status, 429);
  assert.equal((await (await phone(key, "status")).json()).status, "waiting");
});

test("malformed approval and browser requests fail closed", async () => {
  const invalid = await send("/phone/allow", {
    method: "POST",
    headers: {
      authorization: "Bearer " + secret(),
      "content-type": "application/json",
    },
    body: "null",
  });
  assert.equal(invalid.status, 400);
  assert.equal(
    (
      await send("/pair", {
        method: "POST",
        headers: { origin },
        body: "nonsense",
      })
    ).status,
    400,
  );
});

test("two browsers racing to claim the same code yield one approval", async () => {
  const key = secret();
  const { code } = await start(key);
  const clients = await Promise.all([browser(), browser()]);
  const statuses = await Promise.all(
    clients.map(async (client) => (await client.enter(code)).status),
  );
  assert.deepEqual(statuses.sort(), [200, 400]);
  const { request_id } = await (await phone(key, "status")).json();
  assert.equal((await phone(key, "allow", { request_id })).status, 200);
  const results = await Promise.all(
    clients.map(async (client) => (await client.finish()).status),
  );
  assert.deepEqual(results.sort(), [303, 400]);
});

test("renewing with only offline access cannot grant alarm access", async () => {
  const client = await connect();
  const renewal = await form("/token", {
    grant_type: "refresh_token",
    refresh_token: client.refresh_token,
    client_id: client.client_id,
    resource,
    scope: "offline_access",
  });
  assert.equal(renewal.status, 200);
  const token = await renewal.json();
  const response = await send("/mcp", {
    method: "POST",
    headers: {
      authorization: "Bearer " + token.access_token,
      "content-type": "application/json",
    },
    body: JSON.stringify({ jsonrpc: "2.0", id: 1, method: "tools/list" }),
  });
  assert.equal(response.status, 403);
});

test("an explicit offline-only request is never expanded to manage alarms", async () => {
  assert.equal((await browser(callback, "offline_access")).status, 400);
});

test("rotating prefixes and browser flows cannot bypass the source limit", async () => {
  const client = await browser();
  for (let i = 0; i < 25; i++) await client.enter(String(450000 + i * 1000));
  assert.equal((await (await browser()).enter("555555")).status, 429);
});
