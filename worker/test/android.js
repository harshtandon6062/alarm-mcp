// Loopback-only test driver. Phone traffic goes through the same workerd as MCP.
// The test process stands in for Claude's browser and the FCM transport.
import { createServer } from "node:http";
import { browser, exchange, rpc, send, google } from "./client.js";
let client, result, wake;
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
      const { access_token } = await exchange(client);
      const signal = new Promise((resolve) => {
        wake = resolve;
      });
      result = rpc(access_token, "tools/call", {
        name: "set_alarm",
        arguments: {
          idempotency_key: "local",
          date: "2099-01-15",
          time: "07:00",
          time_zone: "Asia/Kolkata",
          label: "Airport",
        },
      });
      return res.end(
        await Promise.race([signal, result.then(() => "no push")]),
      );
    }
    if (req.url === "/test/result")
      return res.end(JSON.stringify((await result).structuredContent));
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
    res.writeHead(response.status);
    res.end(await response.text());
  } catch {
    res.writeHead(500);
    res.end();
  }
});
server.listen(8787, "127.0.0.1", () =>
  console.log("Local Android delivery test ready"),
);
