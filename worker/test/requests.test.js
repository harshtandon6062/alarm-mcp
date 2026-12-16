import { test, after } from "node:test";
import assert from "node:assert/strict";
import { connect, dispose, origin, send } from "./client.js";

after(dispose);

test("the Worker limits bytes in chunked MCP, browser and phone requests before parsing", async () => {
  const client = await connect("130001");
  for (const path of [
    "/mcp",
    "/pair",
    "/phone/start",
    "/phone/ack",
    "/phone/register",
    "/phone/fetch",
    "/token",
    "/register",
  ]) {
    const response = await send(path, {
      method: "POST",
      headers: {
        origin,
        authorization:
          "Bearer " + (path === "/mcp" ? client.access_token : client.key),
        "content-type":
          path === "/pair"
            ? "application/x-www-form-urlencoded"
            : "application/json",
      },
      duplex: "half",
      body: new ReadableStream({
        start(controller) {
          const chunk = new TextEncoder().encode("é".repeat(16384));
          controller.enqueue(chunk);
          controller.enqueue(chunk);
          controller.enqueue(new Uint8Array([10]));
          controller.close();
        },
      }),
    });
    assert.equal(response.status, 413, path);
  }
});

test("malformed MCP envelopes return JSON-RPC errors without running a tool", async () => {
  const client = await connect("130002");
  for (const [body, code, id] of [
    ["null", -32600, null],
    ["{", -32700, null],
    ["[]", -32600, null],
    ['{"id":1,"method":"tools/list"}', -32600, null],
    ['{"jsonrpc":"2.0","method":"tools/call"}', -32600, null],
    ['{"jsonrpc":"2.0","id":{},"method":"tools/list"}', -32600, null],
    ['{"jsonrpc":"2.0","id":1,"method":"initialize"}', -32602, 1],
    ['{"jsonrpc":"2.0","id":2,"method":"tools/call","params":null}', -32602, 2],
  ]) {
    const response = await send("/mcp", {
      method: "POST",
      headers: {
        authorization: "Bearer " + client.access_token,
        "content-type": "application/json",
      },
      body,
    });
    assert.equal(response.status, 400);
    const error = await response.json();
    assert.equal(error.jsonrpc, "2.0");
    assert.equal(error.id, id);
    assert.equal(error.error.code, code);
  }
});

test("MCP accepts notifications without a request ID or response body", async () => {
  const client = await connect("130003");
  for (const method of [
    "notifications/cancelled",
    "notifications/initialized",
    "notifications/custom",
  ]) {
    const response = await send("/mcp", {
      method: "POST",
      headers: {
        authorization: "Bearer " + client.access_token,
        "content-type": "application/json",
      },
      body: JSON.stringify({
        jsonrpc: "2.0",
        method,
        params: method === "notifications/cancelled" ? { requestId: 1 } : {},
      }),
    });
    assert.equal(response.status, 202, method);
    assert.equal(await response.text(), "");
  }
});
