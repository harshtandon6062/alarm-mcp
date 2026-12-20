// The MCP handshake and keep-alive (#112).
// https://modelcontextprotocol.io/specification/2025-11-25/basic/lifecycle
// https://modelcontextprotocol.io/specification/2025-11-25/basic/utilities/ping
import { test, after } from "node:test";
import assert from "node:assert/strict";
import { connect, dispose, send } from "./client.js";

after(dispose);

const message = async (client, body) => {
  const response = await send("/mcp", {
    method: "POST",
    headers: {
      authorization: "Bearer " + client.access_token,
      "content-type": "application/json",
      accept: "application/json, text/event-stream",
    },
    body: JSON.stringify({ jsonrpc: "2.0", ...body }),
  });
  assert.equal(response.status, 200);
  return response.json();
};
const initialize = (client, protocolVersion) =>
  message(client, {
    id: 1,
    method: "initialize",
    params: {
      protocolVersion,
      capabilities: {},
      clientInfo: { name: "Claude", version: "1" },
    },
  });

test("initialize tells an assistant nothing that identifies the phone", async () => {
  const client = await connect("170001");
  const { result } = await initialize(client, "2025-06-18");
  assert.deepEqual(result, {
    protocolVersion: "2025-06-18",
    capabilities: { tools: {} },
    serverInfo: { name: "Agent Alarm", version: "1" },
  });
});

test("initialize agrees to each protocol version the Worker supports", async () => {
  const client = await connect("170002");
  for (const version of ["2025-03-26", "2025-06-18", "2025-11-25"])
    assert.equal(
      (await initialize(client, version)).result.protocolVersion,
      version,
    );
});

test("initialize answers an unsupported version with the latest supported one", async () => {
  const client = await connect("170003");
  for (const version of ["2099-01-01", "2024-11-05", "not a version"])
    assert.equal(
      (await initialize(client, version)).result.protocolVersion,
      "2025-11-25",
      version,
    );
});

test("ping gets an empty result", async () => {
  const client = await connect("170004");
  assert.deepEqual(await message(client, { id: "keep-alive", method: "ping" }), {
    jsonrpc: "2.0",
    id: "keep-alive",
    result: {},
  });
  assert.deepEqual(await message(client, { id: 7, method: "ping", params: {} }), {
    jsonrpc: "2.0",
    id: 7,
    result: {},
  });
});
