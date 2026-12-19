// Loopback-only test driver. Phone traffic goes through the same workerd as MCP.
// The test process stands in for Claude's browser and the FCM transport.
import { createServer } from "node:http";
import { isDeepStrictEqual } from "node:util";

// Lets a test move the Worker's clock.
process.env.WORKER_ENTRY = "test/worker.js";
const { browser, exchange, rpc, send, google, restart, dispose, skip, now } =
  await import("./client.js");
let client, reading, result, wake, token, cancelling;
let dropAllowRequest = false,
  loseAllow = false,
  batch = false;
let dropping = false,
  dropped,
  delivery,
  recovering = false,
  withholding = false,
  offline = false,
  leaked = false,
  refusals = 0,
  matching = 0;
// Phones whose owner allowed an assistant. No other may send its alarms.
const allowed = new Set();
const set = (change) =>
  rpc(token, "tools/call", {
    name: "set_alarm",
    arguments: {
      idempotency_key: "local",
      date: "2099-01-15",
      time: "07:00",
      time_zone: "Asia/Kolkata",
      label: "Airport",
      ...change,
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
    if (
      ["/test/enter", "/test/lose-allow", "/test/drop-allow-request"].includes(
        req.url,
      )
    ) {
      dropAllowRequest = req.url === "/test/drop-allow-request";
      loseAllow = req.url === "/test/lose-allow";
      client = await browser();
      token = undefined;
      await client.enter(body.toString());
      return res.end("ok");
    }
    if (req.url === "/test/set") {
      // A pairing flow finishes once. Later requests in a test reuse its token.
      token ??= (await exchange(client)).access_token;
      batch = body.toString() === "batch";
      dropping = batch || ["drop", "two"].includes(body.toString());
      recovering = withholding = offline = false;
      dropped = delivery = undefined;
      matching = refusals = 0;
      const signal = new Promise((resolve) => {
        // A single intercepted wake-up can cover both pending requests.
        wake = resolve;
      });
      // A JSON body holds set_alarm arguments that replace the defaults.
      const change = body.toString().startsWith("{")
        ? JSON.parse(body.toString())
        : {};
      result = batch
        ? Promise.all([set(), set({ idempotency_key: "second" })])
        : set(change);
      if (body.toString() === "two") {
        // Wait out both queue timeouts so one fetch returns both requests.
        const second = { idempotency_key: "second", time: "08:00" };
        await Promise.all([result, set({ ...second, label: "Station" })]);
      }
      return res.end(
        await Promise.race([signal, result.then(() => "no push")]),
      );
    }
    // Claude changes an alarm. The JSON body holds update_alarm arguments.
    if (req.url === "/test/update") {
      const signal = new Promise((resolve) => (wake = resolve));
      result = rpc(token, "tools/call", {
        name: "update_alarm",
        arguments: JSON.parse(body.toString()),
      });
      return res.end(
        await Promise.race([signal, result.then(() => "no push")]),
      );
    }
    if (req.url === "/test/batch") {
      const outcomes = (await result).map((reply) => reply.structuredContent);
      if (
        !outcomes.some(
          (outcome) =>
            outcome.status === "confirmed" &&
            outcome.request_id !== dropped.request_id,
        ) ||
        !outcomes.some(
          (outcome) =>
            outcome.status === "queued" &&
            outcome.request_id === dropped.request_id,
        )
      )
        throw Error();
      // On the next wake, require the saved receipt without redelivery.
      recovering = withholding = true;
      return res.end((await lookup()).status);
    }
    if (req.url === "/test/result")
      return res.end(JSON.stringify((await result).structuredContent));
    // set_alarm arguments for a time a few minutes ahead of the Worker's clock (#19).
    if (req.url === "/test/soon") {
      const minutes = Number(body.toString() || 3);
      const at = new Date(Math.ceil(now() / 60000) * 60000 + minutes * 60000);
      return res.end(
        JSON.stringify({
          date: at.toISOString().slice(0, 10),
          time: at.toISOString().slice(11, 16),
          time_zone: "UTC",
        }),
      );
    }
    // Moves the Worker's clock on by the given milliseconds (#19).
    if (req.url === "/test/skip") {
      await skip([...allowed].at(-1).slice("Bearer ".length), Number(body));
      return res.end("ok");
    }
    // The outcome of the last set_alarm request now, as Claude would look it up (#19).
    if (req.url === "/test/lookup") {
      const { request_id } = (await result).structuredContent;
      const { structuredContent } = await rpc(token, "tools/call", {
        name: "list_alarms",
        arguments: { request_id },
      });
      return res.end(JSON.stringify(structuredContent.request));
    }
    // Claude cancels the alarm its last request created. With "pending" the
    // phone may have fetched the creation but not applied it yet. Returns the
    // wake-up the cancellation sends.
    if (req.url === "/test/cancel") {
      const created = body.toString() === "pending";
      let selector;
      if (created) {
        const reply = await send("/phone/fetch", {
          method: "POST",
          headers: {
            authorization: [...allowed].at(-1),
            "content-type": "application/json",
          },
          body: "{}",
        });
        const { commands } = await reply.json();
        const { request_id } = commands.find(
          (command) => command.operation === "set_alarm",
        );
        selector = { target_request_id: request_id };
      } else {
        const { alarm_id } = (await result).structuredContent;
        const { alarms } = (
          await rpc(token, "tools/call", { name: "list_alarms", arguments: {} })
        ).structuredContent;
        const { revision } = alarms.find(
          (alarm) => alarm.alarm_id === alarm_id,
        );
        selector = { alarm_id, expected_revision: revision };
      }
      const signal = new Promise((resolve) => (wake = resolve));
      cancelling = rpc(token, "tools/call", {
        name: "cancel_alarm",
        arguments: { idempotency_key: "local-cancel", ...selector },
      });
      return res.end(
        await Promise.race([signal, cancelling.then(() => "no push")]),
      );
    }
    if (req.url === "/test/cancel-result")
      return res.end(JSON.stringify((await cancelling).structuredContent));
    if (req.url === "/test/list") {
      if (leaked) throw Error("Alarms left the phone before pairing");
      // After pairing again, the new assistant reads with its own token (#21).
      token ??= (await exchange(client)).access_token;
      const { structuredContent } = await rpc(token, "tools/call", {
        name: "list_alarms",
        arguments: {},
      });
      return res.end(JSON.stringify(structuredContent));
    }
    // Claude reads again two minutes later. Returns the push this sends.
    if (req.url === "/test/read-later") {
      await skip([...allowed].at(-1).slice("Bearer ".length), 120000);
      const signal = new Promise((resolve) => (wake = resolve));
      reading = rpc(token, "tools/call", {
        name: "list_alarms",
        arguments: {},
      });
      return res.end(
        await Promise.race([signal, reading.then(() => "no push")]),
      );
    }
    if (req.url === "/test/read")
      return res.end(JSON.stringify((await reading).structuredContent));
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
      withholding = body.toString().startsWith("withhold");
      // Fail one more confirmation although the fetch after it succeeds.
      refusals = body.toString() === "withhold and fail once" ? 1 : 0;
      return res.end("queued");
    }
    if (req.url === "/test/recovered") {
      if (matching < (withholding ? 1 : 2)) return res.end("waiting");
      const request = await lookup();
      if (batch) return res.end(request.status);
      const retry = (await set()).structuredContent;
      if (
        retry.request_id !== dropped.request_id ||
        !isDeepStrictEqual(retry, request)
      )
        throw Error();
      return res.end(retry.status);
    }
    if (req.url === "/phone/ack" && dropping) {
      dropped = JSON.parse(body);
      if (batch) {
        dropping = false;
        // From the first lost receipt onwards, never redeliver either command.
        withholding = true;
      }
      res.writeHead(503);
      return res.end();
    }
    if (req.url === "/phone/ack" && refusals) {
      refusals--;
      res.writeHead(503);
      return res.end();
    }
    if (!req.url.startsWith("/phone/")) {
      res.writeHead(404);
      return res.end();
    }
    if (req.url === "/phone/allow") allowed.add(req.headers.authorization);
    if (req.url === "/phone/sync" && !allowed.has(req.headers.authorization))
      leaked = true;
    if (req.url === "/phone/allow" && dropAllowRequest) {
      dropAllowRequest = false;
      res.writeHead(503);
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
    if (req.url === "/phone/allow" && loseAllow && response.ok) {
      loseAllow = false;
      res.writeHead(503);
      return res.end();
    }
    console.log("Phone request", response.status);
    const text = await response.text();
    if (
      req.url === "/phone/fetch" &&
      dropping &&
      JSON.parse(text).commands.length
    ) {
      if (batch && JSON.parse(text).commands.length !== 2) throw Error();
      delivery = text;
    }
    res.writeHead(response.status);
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
