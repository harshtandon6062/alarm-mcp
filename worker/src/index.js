export { Commands } from "./commands.js";
import { REFRESH_LIFETIME_MS } from "./commands.js";
import { mcp } from "./mcp.js";
import OAuthProvider, { OAuthError } from "@cloudflare/workers-oauth-provider";
import { connection, digest, phoneToken } from "./connection.js";
export { Pairing } from "./pairing.js";

// Bound all parsers, including OAuth and formData, even without Content-Length.
const maxBodyBytes = 64 * 1024;
// The phone sends its whole current list at once, so a paired phone's list may
// be larger (#128). Only a credential the Worker knows lifts the limit.
const maxSnapshotBytes = 1024 * 1024;
async function boundedRequest(request, env) {
  if (!request.body) return request;
  let limit = maxBodyBytes;
  let checked = false;
  // Asked at most once, and only when a body passes 64 KB.
  const allowed = async (bytes) => {
    if (bytes > limit && !checked) {
      checked = true;
      if (await pairedSnapshot(request, env)) limit = maxSnapshotBytes;
    }
    return bytes <= limit;
  };
  if (!(await allowed(Number(request.headers.get("content-length")) || 0)))
    return null;
  const chunks = [];
  let length = 0;
  for await (const chunk of request.body) {
    length += chunk.byteLength;
    if (!(await allowed(length))) return null;
    chunks.push(chunk);
  }
  const bytes = new Uint8Array(length);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return new Request(request, { body: bytes });
}
// Whether this is a list upload from a phone that is paired now.
async function pairedSnapshot(request, env) {
  if (
    request.method !== "POST" ||
    new URL(request.url).pathname !== "/phone/sync"
  )
    return false;
  const token = phoneToken(request);
  if (!token) return false;
  return !!(await env.COMMANDS.getByName(await digest(token)).pairingEpoch());
}

// Seconds. Forgotten installations refuse their grants this long (#95).
const refreshLifetime = REFRESH_LIFETIME_MS / 1000;
// A grant the phone disconnected gets no new tokens. Answering invalid_grant
// also removes the stored grant.
async function tokenExchangeCallback({ props, env }) {
  if (
    await env.COMMANDS.getByName(props.installation_id).revoked(props.grant_id)
  )
    throw new OAuthError("invalid_grant", {
      description: "The phone disconnected this assistant",
    });
}
const missing = { fetch: () => new Response(null, { status: 404 }) };
export default {
  async fetch(request, env, ctx) {
    const origin = env.ORIGIN;
    if (new URL(request.url).origin !== origin) return missing.fetch();
    request = await boundedRequest(request, env);
    if (!request) return new Response(null, { status: 413 });
    return new OAuthProvider({
      apiRoute: "/mcp",
      apiHandler: mcp,
      defaultHandler: connection,
      tokenExchangeCallback,
      clientIdMetadataDocumentEnabled: false,
      authorizeEndpoint: "/authorize",
      tokenEndpoint: "/token",
      refreshTokenTTL: refreshLifetime,
      refreshTokenIdleTTL: refreshLifetime,
      clientRegistrationEndpoint: "/register",
      clientRegistrationTTL: 2 * refreshLifetime,
      scopesSupported: ["alarms", "offline_access"],
      requiredScopes: ["alarms"],
      resourceMetadata: {
        resource: origin + "/mcp",
        authorization_servers: [origin],
      },
    }).fetch(request, env, ctx);
  },
};
