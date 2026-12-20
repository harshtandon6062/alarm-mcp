export { Commands } from "./commands.js";
import { REFRESH_LIFETIME_MS } from "./commands.js";
import { mcp } from "./mcp.js";
import OAuthProvider, { OAuthError } from "@cloudflare/workers-oauth-provider";
import { connection } from "./connection.js";
export { Pairing } from "./pairing.js";

// Bound all parsers, including OAuth and formData, even without Content-Length.
const maxBodyBytes = 64 * 1024;
async function boundedRequest(request) {
  if (!request.body) return request;
  if (Number(request.headers.get("content-length")) > maxBodyBytes) return null;
  const bytes = new Uint8Array(maxBodyBytes);
  let length = 0;
  for await (const chunk of request.body) {
    if (length + chunk.byteLength > maxBodyBytes) return null;
    bytes.set(chunk, length);
    length += chunk.byteLength;
  }
  return new Request(request, { body: bytes.subarray(0, length) });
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
    request = await boundedRequest(request);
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
