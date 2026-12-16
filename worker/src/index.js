export { Commands } from "./commands.js";
import { mcp } from "./mcp.js";
import OAuthProvider from "@cloudflare/workers-oauth-provider";
import { connection } from "./connection.js";
export { Pairing } from "./pairing.js";

const missing = { fetch: () => new Response(null, { status: 404 }) };
export default {
  fetch(request, env, ctx) {
    const origin = env.ORIGIN;
    if (new URL(request.url).origin !== origin) return missing.fetch();
    return new OAuthProvider({
      apiRoute: "/mcp",
      apiHandler: mcp,
      defaultHandler: connection,
      clientIdMetadataDocumentEnabled: false,
      authorizeEndpoint: "/authorize",
      tokenEndpoint: "/token",
      clientRegistrationEndpoint: "/register",
      scopesSupported: ["alarms", "offline_access"],
      requiredScopes: ["alarms"],
      resourceMetadata: {
        resource: origin + "/mcp",
        authorization_servers: [origin],
      },
    }).fetch(request, env, ctx);
  },
};
