// Loopback-only test driver. Phone traffic goes through the same workerd as MCP.
// The test process stands in for Claude's browser and the FCM transport.
import { createServer } from "node:http";
import { isDeepStrictEqual } from "node:util";
import {
  browser,
  exchange,
  rpc,
  send,
  google,
  restart,
  dispose,
} from "./client.js";
let client, result, wake, token;
let dropping = false,
  dropped,
  delivery,
  recovering = false,
  withholding = false,
  offline = false,
  leaked = false,
  matching = 0;
const set = () =>
  rpc(token, "tools/call", {
    name: "set_alarm",
    arguments: {
      idempotency_key: "local",
      date: "2099-01-15",
      time: "07:00",
      time_zone: "Asia/Kolkata",
      label: "Airport",
    },
  });
const lookup = async () =>
  (
    await rpc(token, "tools/call", {
      name: "list_alarms",
      arguments: { request_id: dropped.request_id },
    })
  ).structuredContent.request;
google.fetch = async (request) => {
  if (request.url === "https://oauth2.googleapis.com/token")
    return Response.json({ access_token: "test" });
  const { message } = await request.json();
  wake(JSON.stringify(message.data));
  return Response.json({ name: "projects/fake/messages/1" });
};
const server = createServer(async (req, res) => {
  try {
    const parts = [];
    for await (const part of req) parts.push(part);
    const body = Buffer.concat(parts);
    if (req.url === "/test/enter") {
      client = await browser();
      await client.enter(body.toString());
      return res.end("ok");
    }
    if (req.url === "/test/set") {
      token = (await exchange(client)).access_token;
      dropping = body.toString() === "drop";
      recovering = withholding = offline = false;
      dropped = delivery = undefined;
      matching = 0;
      const signal = new Promise((resolve) => {
        wake = resolve;
      });
      result = set();
      return res.end(
        await Promise.race([signal, result.then(() => "no push")]),
      );
    }
    if (req.url === "/test/result")
      return res.end(JSON.stringify((await result).structuredContent));
    if (req.url === "/test/list") {
      if (leaked) throw Error("Alarms left the phone before pairing");
      const { structuredContent } = await rpc(token, "tools/call", {
        name: "list_alarms",
        arguments: {},
      });
      return res.end(JSON.stringify(structuredContent));
    }
    if (req.url === "/test/offline") {
      offline = body.toString() === "true";
      return res.end("ok");
    }
    if (offline && req.url.startsWith("/phone/")) {
      res.writeHead(503);
      return res.end();
    }
    if (req.url === "/test/restart") {
      // Lose the original MCP response. The caller only knows the key.
      await result;
      await restart();
      const retry = (await set()).structuredContent;
      if (
        retry.request_id !== dropped.request_id ||
        retry.alarm_id !== dropped.alarm_id ||
        retry.status !== "queued" ||
        (await lookup()).status !== "queued"
      )
        throw Error();
      dropping = false;
      recovering = true;
      withholding = body.toString() === "withhold";
      return res.end("queued");
    }
    if (req.url === "/test/recovered") {
      if (matching < (withholding ? 1 : 2)) return res.end("waiting");
      const retry = (await set()).structuredContent;
      const request = await lookup();
      if (
        retry.request_id !== dropped.request_id ||
        !isDeepStrictEqual(retry, request)
      )
        throw Error();
      return res.end(retry.status);
    }
    if (req.url === "/phone/ack" && dropping) {
      dropped = JSON.parse(body);
      res.writeHead(503);
      return res.end();
    }
    if (!req.url.startsWith("/phone/")) {
      res.writeHead(404);
      return res.end();
    }
    const response = await send(req.url, {
      method: "POST",
      headers: {
        authorization: req.headers.authorization,
        "content-type": "application/json",
      },
      body,
    });
    console.log("Phone request", response.status);
    if (req.url === "/phone/sync" && response.status === 401) leaked = true;
    res.writeHead(response.status);
    const text = await response.text();
    if (
      req.url === "/phone/fetch" &&
      dropping &&
      JSON.parse(text).commands.length
    )
      delivery = text;
    if (
      req.url === "/phone/ack" &&
      recovering &&
      response.ok &&
      isDeepStrictEqual(JSON.parse(body), dropped)
    )
      matching++;
    // As after the deadline, the phone gets no reminder of what it has to confirm.
    if (req.url === "/phone/fetch" && withholding)
      return res.end(JSON.stringify({ commands: [] }));
    // After the saved acknowledgement reaches the Worker, simulate a delayed
    // copy of the original fetch. It must get the same evidence again.
    if (req.url === "/phone/fetch" && recovering && matching === 1)
      return res.end(delivery);
    res.end(text);
  } catch {
    res.writeHead(500);
    res.end();
  }
});
server.listen(8787, "127.0.0.1", () =>
  console.log("Local Android delivery test ready"),
);

for (const signal of ["SIGINT", "SIGTERM"])
  process.once(signal, async () => {
    server.close();
    await dispose();
  });
