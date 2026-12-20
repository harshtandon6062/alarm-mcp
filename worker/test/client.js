import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { generateKeyPairSync, randomBytes, createHash } from "node:crypto";

import assert from "node:assert/strict";
import { build } from "esbuild";
import { Miniflare, convertV4MiniflareOptions } from "miniflare";

const origin = "https://alarm.example";
const resource = origin + "/mcp";
const bundle = await build({
  entryPoints: [process.env.WORKER_ENTRY ?? "src/index.js"],
  bundle: true,
  format: "esm",
  external: ["cloudflare:*"],
  write: false,
});
const { publicKey, privateKey } = generateKeyPairSync("rsa", {
  modulusLength: 2048,
});
export { publicKey };
export const google = {
  fetch: () => {
    throw new Error("Unexpected network call");
  },
};
export const commandErrors = [];
/** Every line the Worker logged, when a test file asks for them (#26). */
export const workerLogs = [];
const storage = mkdtempSync(join(tmpdir(), "alarm-worker-"));
const options = (dropAckUntil = process.env.DROP_ACK_UNTIL ?? "") =>
  convertV4MiniflareOptions({
    modules: true,
    handleStructuredLogs:
      process.env.WORKER_ENTRY === "test/storage-fault.js"
        ? ({ message }) => {
            if (message.includes("Command store call failed"))
              commandErrors.push(message);
          }
        : process.env.CAPTURE_WORKER_LOGS
          ? ({ message }) => workerLogs.push(message)
          : undefined,
    resourcePersistencePath: storage,
    script: bundle.outputFiles[0].text,
    compatibilityDate: "2026-06-01",
    kvNamespaces: ["OAUTH_KV"],
    durableObjects: {
      COMMANDS: { className: "Commands", useSQLite: true },
      PAIRING: { className: "Pairing", useSQLite: true },
    },
    bindings: {
      ORIGIN: origin,
      DROP_ACK_UNTIL: dropAckUntil,
      FCM_SERVICE_ACCOUNT: JSON.stringify({
        project_id: "fake",
        client_email: "sender@example.org",
        private_key: privateKey.export({ format: "pem", type: "pkcs8" }),
      }),
    },
    outboundService: (request) => google.fetch(request),
  });
let server = new Miniflare(options());
export async function restart({ dropAckUntil } = {}) {
  await server.dispose();
  server = new Miniflare(options(dropAckUntil));
  if (skipped) await clock({ total: skipped });
}
let skipped = 0;
const clock = async (data) =>
  (
    await send("/test/clock", { method: "POST", body: JSON.stringify(data) })
  ).json();
const installation = (key) => createHash("sha256").update(key).digest("hex");
/**
 * The installation and grant a connection belongs to, as the phone knows them:
 * the hash of its key and the request it allowed. Assistants are not told (#112).
 */
export const ids = (client) => ({
  installation_id: installation(client.key),
  grant_id: client.request_id,
});
export const now = () => Date.now() + skipped;
export async function skip(key, ms) {
  skipped += ms;
  await clock({ installation: installation(key), skip: ms });
}
/**
 * Moves to the next timer while a phone retry is pending, and returns once that
 * timer's work, push included, has ended. Ignores cleanup-only timers.
 */
export async function skipToWake(key) {
  const state = () => clock({ installation: installation(key) });
  const pause = () => new Promise((resolve) => setTimeout(resolve, 5));
  let current;
  while ((current = await state()).wait === "running") await pause();
  const { wait, finished } = current;
  if (wait === null) return false;
  if (wait > 0) await skip(key, wait);
  // workerd fires the timer in real time, and a busy runner can take a while
  // to send its push. Moving on before then would let the push land after the
  // clock moved again, or in the next test (#108).
  for (let i = 0; (await state()).finished === finished; i++) {
    assert.ok(i < 2000, "The wake-up never ran");
    await pause();
  }
  return true;
}
/**
 * Moves the clock forward and, if that makes the installation's timer due,
 * returns once the timer's work has ended, without contacting the Worker (#95).
 */
export async function elapse(key, ms) {
  const state = () => clock({ installation: installation(key) });
  const pause = () => new Promise((resolve) => setTimeout(resolve, 5));
  await skip(key, ms);
  // A timer's work can plan another timer that is already due.
  for (let i = 0; ; i++) {
    const current = await state();
    if (current.wait !== "running" && !current.due) return;
    assert.ok(i < 2000, "The timer never ran");
    await pause();
  }
}
/** Makes an installation look as if it was paired before #95 (test entry only). */
export async function forgetContact(key) {
  await send("/test/forget-contact?installation=" + installation(key));
}
/** Whether the Worker keeps nothing at all for an installation (test entry only, #95). */
export async function nothingKept(key) {
  return (
    await send("/test/nothing-kept?installation=" + installation(key))
  ).json();
}
/** The details the Worker still keeps for an installation's requests (test entry only). */
export async function stored(key) {
  return (await send("/test/stored?installation=" + installation(key))).json();
}
/** Saved values and request details an installation still has (test entry only, #21). */
export async function kept(key) {
  return (await send("/test/kept?installation=" + installation(key))).json();
}
/** Every pairing code the Worker still holds (test entry only, #109). */
export async function heldCodes() {
  return (await send("/test/codes")).json();
}
/** Runs one housekeeping pass: rows read and helper rows left (test entry only). */
export async function housekeeping(key) {
  return (
    await send("/test/housekeeping?installation=" + installation(key))
  ).json();
}
export async function dispose() {
  await server.dispose();
  rmSync(storage, { recursive: true, force: true });
}
const send = (path, options = {}) =>
  server.dispatchFetch(origin + path, { redirect: "manual", ...options });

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
/** Sends the phone's list as the app does, just after asking for the Worker's time (#111). */
export async function share({ key }, copy) {
  const { as_of } = await (await phone(key, "time")).json();
  return phone(key, "sync", { ...copy, as_of });
}
const form = (path, data, from = origin) =>
  send(path, {
    method: "POST",
    headers: {
      origin: from,
      "content-type": "application/x-www-form-urlencoded",
    },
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
  // Browsers post forms with an opaque origin when the page sends no referrer.
  // https://fetch.spec.whatwg.org/#append-a-request-origin-header
  const from =
    page.headers.get("referrer-policy") === "no-referrer" ? "null" : origin;
  const html = await page.text();
  const flow = html.match(/name="flow" value="([^"]+)"/)[1];
  return {
    client_id,
    code_verifier,
    html,
    enter: (code) => form("/pair", { flow, code }, from),
    finish: () => form("/finish", { flow }, from),
  };
}

/** Starts pairing on the phone, then enters the code the Worker picked in a browser. */
async function pending(key = secret()) {
  const client = await browser();
  const started = await phone(key, "start");
  assert.equal(started.status, 200);
  const { code } = await started.json();
  assert.equal((await client.enter(code)).status, 200);
  const { request_id } = await (await phone(key, "status")).json();
  return {
    ...client,
    key,
    code,
    request_id,
    decide: (action) => phone(key, action, { request_id }),
  };
}
async function connect(key) {
  const client = await pending(key);
  assert.equal((await client.decide("allow")).status, 200);
  return exchange(client);
}
export async function exchange(client) {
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
const initialize = (token) =>
  rpc(token, "initialize", {
    protocolVersion: "2025-06-18",
    capabilities: {},
    clientInfo: { name: "Claude", version: "1" },
  });
async function rpc(token, method, params) {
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
      method,
      params,
    }),
  });
  assert.equal(response.status, 200);
  return (await response.json()).result;
}
export {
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
  rpc,
  secret,
};

export async function grantExpiry(installation) {
  const kv = await server.getKVNamespace("OAUTH_KV");
  const { keys } = await kv.list({ prefix: "grant:" + installation + ":" });
  assert.equal(keys.length, 1);
  return (await kv.get(keys[0].name, "json")).expiresAt;
}

export async function clientRegistrationLifetime(clientId) {
  const kv = await server.getKVNamespace("OAUTH_KV");
  const client = await kv.get("client:" + clientId, "json");
  return client.registrationExpiresAt - client.registrationDate;
}

/** How many OAuth grants are stored for this installation. */
export async function storedGrants(installation) {
  const kv = await server.getKVNamespace("OAUTH_KV");
  const { keys } = await kv.list({ prefix: "grant:" + installation + ":" });
  return keys.length;
}
