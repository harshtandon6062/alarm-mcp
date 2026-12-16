import { listAlarmsTool, setAlarmTool } from "./commands.js";
import { insufficientScope } from "@cloudflare/workers-oauth-provider";

function invalid(code, message, id = null) {
  return Response.json(
    { jsonrpc: "2.0", id, error: { code, message } },
    { status: 400 },
  );
}

export const mcp = {
  async fetch(request, env, ctx) {
    if (!ctx.auth.scope.includes("alarms"))
      return insufficientScope(ctx.auth, ["alarms"]);
    if (request.method !== "POST") return new Response(null, { status: 405 });
    let envelope;
    try {
      envelope = await request.json();
    } catch {
      return invalid(-32700, "Parse error");
    }
    const { jsonrpc, id, method, params } = envelope ?? {};
    if (
      jsonrpc !== "2.0" ||
      typeof method !== "string" ||
      (method === "notifications/initialized"
        ? id !== undefined
        : typeof id !== "string" && !Number.isInteger(id))
    )
      return invalid(-32600, "Invalid Request");
    if (
      (params !== undefined &&
        (!params || typeof params !== "object" || Array.isArray(params))) ||
      (method === "initialize" &&
        typeof params?.protocolVersion !== "string") ||
      (method === "tools/call" && typeof params?.name !== "string")
    )
      return invalid(-32602, "Invalid params", id);
    if (method === "initialize")
      return Response.json({
        jsonrpc: "2.0",
        id,
        result: {
          _meta: {
            installation_id: ctx.props.installation_id,
            grant_id: ctx.props.grant_id,
          },
          protocolVersion: params.protocolVersion,
          capabilities: { tools: {} },
          serverInfo: { name: "Agent Alarm", version: "1" },
        },
      });
    if (method === "notifications/initialized")
      return new Response(null, { status: 202 });
    if (method === "tools/list")
      return Response.json({
        jsonrpc: "2.0",
        id,
        result: { tools: [setAlarmTool, listAlarmsTool] },
      });
    if (
      method === "tools/call" &&
      [setAlarmTool.name, listAlarmsTool.name].includes(params?.name)
    ) {
      const { installation_id, grant_id } = ctx.props;
      const commands = env.COMMANDS.getByName(installation_id);
      const result =
        params.name === setAlarmTool.name
          ? await commands.create(grant_id, params.arguments)
          : await commands.list(grant_id, params.arguments);
      return Response.json({
        jsonrpc: "2.0",
        id,
        result: {
          content: [{ type: "text", text: JSON.stringify(result) }],
          structuredContent: result,
        },
      });
    }
    return Response.json({
      jsonrpc: "2.0",
      id,
      error: { code: -32601, message: "Method not found" },
    });
  },
};
