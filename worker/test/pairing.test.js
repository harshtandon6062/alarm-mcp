import { randomBytes, createHash } from "node:crypto";
import { test, after } from "node:test";
import assert from "node:assert/strict";
import { build } from "esbuild";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";

const origin = "https://alarm.example";
const resource = origin + "/mcp";
const bundle = await build({
  entryPoints: ["src/index.js"],
  bundle: true,
  format: "esm",
  external: ["cloudflare:*"],
  write: false,
});
const options = convertV4MiniflareOptions({
  modules: true,
  script: bundle.outputFiles[0].text,
  compatibilityDate: "2026-06-01",
  kvNamespaces: ["OAUTH_KV"],
  durableObjects: { PAIRING: { className: "Pairing", useSQLite: true } },
  bindings: { ORIGIN: origin },
});
const server = new Miniflare(options);
after(() => server.dispose());
const send = (path, options = {}) =>
  server.dispatchFetch(origin + path, { redirect: "manual", ...options });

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

const callback = "https://claude.ai/api/mcp/auth_callback";
const secret = () => randomBytes(32).toString("base64url");
const phone = (key, action, data = {}) =>
  send("/phone/" + action, {
    method: "POST",
    headers: {
      authorization: "Bearer " + key,
      "content-type": "application/json",
    },
    body: JSON.stringify(data),
  });
const form = (path, data) =>
  send(path, {
    method: "POST",
    headers: { origin, "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams(data).toString(),
  });
async function browser(
  redirect_uri = callback,
  scope = "alarms offline_access",
) {
  const reg = await send("/register", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      redirect_uris: [redirect_uri],
      client_name: "Claude",
      token_endpoint_auth_method: "none",
      grant_types: ["authorization_code", "refresh_token"],
    }),
  });
  assert.equal(reg.status, 201);
  const { client_id } = await reg.json();
  const code_verifier = secret();
  const request = new URLSearchParams({
    client_id,
    redirect_uri,
    resource,
    response_type: "code",
    scope,
    state: "returned",
    code_challenge_method: "S256",
    code_challenge: createHash("sha256")
      .update(code_verifier)
      .digest("base64url"),
  });
  const page = await send("/authorize?" + request);
  if (redirect_uri !== callback || scope === "offline_access") return page;
  assert.equal(page.status, 200);
  const flow = (await page.text()).match(/name="flow" value="([^"]+)"/)[1];
  return {
    client_id,
    code_verifier,
    enter: (code) => form("/pair", { flow, code }),
    finish: () => form("/finish", { flow }),
  };
}

test("entering the phone code requests Claude approval but grants no access", async () => {
  const key = secret();
  assert.equal((await phone(key, "start", { code: "012345" })).status, 200);
  const client = await browser();
  assert.equal((await client.enter("012345")).status, 200);
  assert.equal((await client.finish()).status, 202);
  const pending = await (await phone(key, "status")).json();
  assert.equal(pending.assistant, "Claude");
  assert.equal(pending.status, "pending");
  assert.ok(pending.request_id);
  assert.equal((await phone(secret(), "status")).status, 404);
});

async function pending(code, key = secret()) {
  const client = await browser();
  assert.equal((await phone(key, "start", { code })).status, 200);
  assert.equal((await client.enter(code)).status, 200);
  const { request_id } = await (await phone(key, "status")).json();
  return {
    ...client,
    key,
    request_id,
    decide: (action) => phone(key, action, { request_id }),
  };
}
async function connect(code) {
  const client = await pending(code);
  assert.equal((await client.decide("allow")).status, 200);
  const redirect = await client.finish();
  assert.equal(redirect.status, 303);
  const url = new URL(redirect.headers.get("location"));
  assert.equal(url.searchParams.get("state"), "returned");
  const token = await form("/token", {
    client_id: client.client_id,
    resource,
    grant_type: "authorization_code",
    redirect_uri: callback,
    code_verifier: client.code_verifier,
    code: url.searchParams.get("code"),
  });
  assert.equal(token.status, 200);
  return { ...client, ...(await token.json()) };
}
async function initialize(token) {
  const response = await send("/mcp", {
    method: "POST",
    headers: {
      authorization: "Bearer " + token,
      "content-type": "application/json",
      accept: "application/json, text/event-stream",
    },
    body: JSON.stringify({
      jsonrpc: "2.0",
      id: 1,
      method: "initialize",
      params: {
        protocolVersion: "2025-06-18",
        capabilities: {},
        clientInfo: { name: "Claude", version: "1" },
      },
    }),
  });
  assert.equal(response.status, 200);
  return (await response.json()).result;
}
test("only the approving installation can release a single authorization for Claude", async () => {
  const client = await connect("101010");
  const result = await initialize(client.access_token);
  assert.equal(result.serverInfo.name, "Agent Alarm");
  assert.equal((await client.finish()).status, 400);
  assert.equal((await (await browser()).enter("101010")).status, 400);
});

test("refresh preserves the approved grant and ignores caller-selected installation", async () => {
  const first = await connect("202020");
  const second = await connect("303030");
  const original = (await initialize(first.access_token))._meta;
  const other = (await initialize(second.access_token))._meta;
  assert.ok(original?.installation_id && original?.grant_id);
  assert.notEqual(original.installation_id, other.installation_id);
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
  assert.deepEqual((await initialize(renewed.access_token))._meta, original);
});

test("the phone receives a five-minute deadline", async () => {
  const before = Date.now();
  const { expires_at } = await (
    await phone(secret(), "start", { code: "404040" })
  ).json();
  assert.ok(expires_at >= before + 300000 && expires_at <= Date.now() + 300000);
});

test(
  "expired code cannot be claimed, approved or exchanged",
  { skip: !process.env.REAL_TIME },
  async () => {
    const key = secret();
    await phone(key, "start", { code: "505050" });
    const waiting = await pending("606060");
    const approved = await pending("707070");
    await approved.decide("allow");
    await new Promise((resolve) => setTimeout(resolve, 300100));
    assert.equal((await (await browser()).enter("505050")).status, 400);
    assert.equal((await waiting.decide("allow")).status, 400);
    assert.equal((await approved.finish()).status, 400);
  },
);

test("cancelling and regenerating invalidate earlier requests without crossing phones", async () => {
  const old = await pending("808080");
  assert.equal(
    (await phone(secret(), "allow", { request_id: old.request_id })).status,
    400,
  );
  assert.equal((await old.decide("cancel")).status, 200);
  assert.equal((await old.decide("allow")).status, 400);
  assert.equal((await old.finish()).status, 400);
  const next = await pending("909090", old.key);
  assert.equal((await phone(old.key, "start", { code: "999999" })).status, 200);
  assert.equal((await next.decide("allow")).status, 400);
  assert.equal((await next.finish()).status, 400);
  assert.equal(
    (await phone(secret(), "start", { code: "909090" })).status,
    409,
  );
});

test("a client calling itself Claude cannot substitute its own callback", async () => {
  assert.equal((await browser("https://example.org/callback")).status, 400);
});

test("five wrong suffixes lock a code even across new authorization attempts", async () => {
  const key = secret();
  await phone(key, "start", { code: "321000" });
  const client = await browser();
  for (let i = 1; i <= 5; i++)
    assert.equal((await client.enter("32100" + i)).status, 400);
  assert.equal((await (await browser()).enter("321000")).status, 429);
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
  await phone(key, "start", { code: "111222" });
  const clients = await Promise.all([browser(), browser()]);
  const statuses = await Promise.all(
    clients.map(async (client) => (await client.enter("111222")).status),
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
  const client = await connect("242424");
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
