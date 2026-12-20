import {
  cancelAlarmTool,
  listAlarmsTool,
  setAlarmTool,
  updateAlarmTool,
} from "./commands.js";
import { insufficientScope } from "@cloudflare/workers-oauth-provider";

// Protocol versions this server speaks, newest first. All use the same
// handshake and Streamable HTTP transport.
// https://modelcontextprotocol.io/specification/2025-11-25/basic/lifecycle#version-negotiation
const PROTOCOL_VERSIONS = ["2025-11-25", "2025-06-18", "2025-03-26"];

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
    // A disconnected assistant is refused at once, before its stored grant and
    // tokens are gone.
    if (
      await env.COMMANDS.getByName(ctx.props.installation_id).revoked(
        ctx.props.grant_id,
      )
    )
      return new Response(null, {
        status: 401,
        headers: {
          "www-authenticate":
            'Bearer error="invalid_token", error_description="The phone disconnected this assistant"',
        },
      });
    if (request.method !== "POST") return new Response(null, { status: 405 });
    let envelope;
    try {
      envelope = await request.json();
    } catch {
      return invalid(-32700, "Parse error");
    }
    const { jsonrpc, id, method, params } = envelope ?? {};
    const notification =
      typeof method === "string" && method.startsWith("notifications/");
    if (
      jsonrpc !== "2.0" ||
      typeof method !== "string" ||
      (notification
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
          // Agree to the client's version if it is supported, otherwise offer the latest.
          protocolVersion: PROTOCOL_VERSIONS.includes(params.protocolVersion)
            ? params.protocolVersion
            : PROTOCOL_VERSIONS[0],
          capabilities: { tools: {} },
          serverInfo: { name: "Agent Alarm", version: "1" },
        },
      });
    if (notification) return new Response(null, { status: 202 });
    // A keep-alive: either side may send it, and the answer is empty.
    if (method === "ping")
      return Response.json({ jsonrpc: "2.0", id, result: {} });
    if (method === "tools/list")
      return Response.json({
        jsonrpc: "2.0",
        id,
        result: {
          tools: [
            setAlarmTool,
            listAlarmsTool,
            cancelAlarmTool,
            updateAlarmTool,
          ],
        },
      });
    if (
      method === "tools/call" &&
      [
        setAlarmTool.name,
        listAlarmsTool.name,
        cancelAlarmTool.name,
        updateAlarmTool.name,
      ].includes(params?.name)
    ) {
      const { installation_id, grant_id } = ctx.props;
      let result;
      try {
        const commands = env.COMMANDS.getByName(installation_id);
        const call = {
          [setAlarmTool.name]: "create",
          [listAlarmsTool.name]: "list",
          [cancelAlarmTool.name]: "cancel",
          [updateAlarmTool.name]: "update",
        }[params.name];
        result = await commands[call](grant_id, params.arguments);
      } catch (error) {
        // RPC errors can include private arguments. Keep the error class and
        // source locations for debugging without logging messages or values.
        const kind = [
          "TypeError",
          "ReferenceError",
          "RangeError",
          "SyntaxError",
        ].includes(error?.name)
          ? error.name
          : "Error";
        // Stack headers include the entire (possibly multiline) error message.
        const locations = error?.stack
          ?.replace(error.message, "")
          .match(/:\d+:\d+(?=\)?$)/gm)
          ?.slice(0, 5);
        console.error(
          "Command store call failed",
          params.name,
          kind,
          locations,
        );
        result = {
          status: "failed",
          code: "temporarily_unavailable",
          next_action: "retry",
        };
      }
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
