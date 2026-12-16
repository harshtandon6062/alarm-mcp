import { listAlarmsTool, setAlarmTool } from "./commands.js";
import { insufficientScope } from "@cloudflare/workers-oauth-provider";
export const mcp = {
  async fetch(request, env, ctx) {
    if (!ctx.auth.scope.includes("alarms"))
      return insufficientScope(ctx.auth, ["alarms"]);
    if (request.method !== "POST") return new Response(null, { status: 405 });
    const { id, method, params } = await request.json();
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
