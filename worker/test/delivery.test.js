import { verify } from "node:crypto";
import { test, after } from "node:test";
import assert from "node:assert/strict";
import {
  connect,
  pending,
  exchange,
  rpc,
  phone,
  secret,
  initialize,
  dispose,
  restart,
  google,
  publicKey,
} from "./client.js";

after(dispose);

const args = {
  idempotency_key: "k1",
  date: "2099-01-15",
  time: "07:00",
  time_zone: "Asia/Kolkata",
  label: "Airport",
};
const set = async (client, input = args) =>
  (
    await rpc(client.access_token, "tools/call", {
      name: "set_alarm",
      arguments: input,
    })
  ).structuredContent;

test("Claude discovers set_alarm and an unanswered creation stays queued", async () => {
  const client = await connect("120001");
  const { tools } = await rpc(client.access_token, "tools/list");
  assert.equal(tools[0].name, "set_alarm");
  for (const term of [
    "next_action",
    "expired",
    "retry",
    "correct_input",
    "user_intervention",
  ])
    assert.ok(tools[0].description.includes(term), term);
  const start = Date.now();
  const result = await set(client);
  assert.ok(Date.now() - start >= 9500 && Date.now() - start < 13000);
  assert.ok(result.request_id && result.alarm_id);
  assert.equal(result.status, "queued");
  assert.equal(result.next_action, "none");
  const { commands } = await (await phone(client.key, "fetch")).json();
  assert.deepEqual(commands, [
    {
      operation: "set_alarm",
      grant_id: (await initialize(client.access_token))._meta.grant_id,
      request_id: result.request_id,
      alarm_id: result.alarm_id,
      sequence: 1,
      expected_revision: null,
      deadline: "2099-01-15T01:30:00Z",
      changes: { scheduled_at: "2099-01-15T01:30:00Z", label: "Airport" },
    },
  ]);
});

async function fetchOne(client) {
  for (let i = 0; i < 40; i++) {
    const { commands } = await (await phone(client.key, "fetch")).json();
    if (commands.length) return commands[0];
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("No command");
}
test("only timely matching evidence from the paired phone confirms a creation", async () => {
  const client = await connect("120002");
  const pending = set(client);
  const { request_id, alarm_id } = await fetchOne(client);
  const ack = {
    request_id,
    alarm_id,
    status: "applied",
    sequence: 1,
    revision: 1,
    applied_at: new Date().toISOString(),
  };
  assert.equal((await phone(secret(), "fetch")).status, 401);
  assert.equal((await phone(secret(), "ack", ack)).status, 401);
  for (const change of [
    { sequence: 2 },
    { alarm_id: "wrong" },
    { applied_at: "2099-01-15T01:30:00Z" },
  ])
    assert.equal(
      (await phone(client.key, "ack", { ...ack, ...change })).status,
      400,
    );
  assert.equal((await phone(client.key, "ack", ack)).status, 200);
  assert.deepEqual(await pending, {
    request_id,
    alarm_id,
    status: "confirmed",
    revision: 1,
    next_action: "none",
  });
  assert.deepEqual(
    (await (await phone(client.key, "fetch")).json()).commands,
    [],
  );
});

test("invalid, expired and ambiguous creations never reach Android", async () => {
  const client = await connect("120003");
  for (const [input, code] of [
    [{ time_zone: "Mars/Base" }, "invalid_time_zone"],
    [{ date: "2000-02-01" }, "expired"],
    [{ date: "2099-02-29" }, "invalid_input"],
    [{ enabled: false }, "invalid_input"],
    [{ label: "a".repeat(101) }, "invalid_input"],
    [
      { date: "2099-03-08", time: "02:30", time_zone: "America/New_York" },
      "invalid_input",
    ],
  ]) {
    assert.deepEqual(await set(client, { ...args, ...input }), {
      status: "failed",
      code,
      next_action: "correct_input",
    });
  }
  assert.deepEqual(
    (await (await phone(client.key, "fetch")).json()).commands,
    [],
  );
});

test("FCM can fetch the saved creation immediately but receives no alarm details", async () => {
  const client = await connect("120004");
  assert.equal(
    (await phone(client.key, "register", { token: "device" })).status,
    200,
  );
  const calls = [];
  google.fetch = async (request) => {
    if (request.url === "https://oauth2.googleapis.com/token") {
      const jwt = new URLSearchParams(await request.text()).get("assertion");
      const [header, claims, signature] = jwt.split(".");
      calls.push(
        verify(
          "RSA-SHA256",
          Buffer.from(header + "." + claims),
          publicKey,
          Buffer.from(signature, "base64url"),
        ),
      );
      calls.push(JSON.parse(Buffer.from(claims, "base64url")).scope);
      return Response.json({ access_token: "google", expires_in: 3600 });
    }
    const { commands } = await (await phone(client.key, "fetch")).json();
    calls.push(
      request.url,
      request.headers.get("authorization"),
      await request.json(),
      commands.length,
    );
    const { request_id, alarm_id } = commands[0];
    await phone(client.key, "ack", {
      request_id,
      alarm_id,
      sequence: 1,
      status: "failed",
      code: "exact_alarm_access_required",
    });
    return Response.json({ name: "projects/fake/messages/123" });
  };
  const result = await set(client);
  assert.deepEqual(calls, [
    true,
    "https://www.googleapis.com/auth/firebase.messaging",
    "https://fcm.googleapis.com/v1/projects/fake/messages:send",
    "Bearer google",
    {
      message: {
        token: "device",
        android: { priority: "HIGH", collapse_key: "sync" },
        data: { sync: "1" },
      },
    },
    1,
  ]);
  assert.equal(result.status, "failed");
  assert.equal(result.code, "exact_alarm_access_required");
  assert.equal(result.next_action, "user_intervention");
});

test("concurrent identical calls share one alarm and a changed key payload is rejected", async () => {
  const client = await connect("120005");
  const pending = Promise.all([set(client), set(client)]);
  const { request_id, alarm_id } = await fetchOne(client);
  await phone(client.key, "ack", {
    request_id,
    alarm_id,
    status: "applied",
    sequence: 1,
    revision: 1,
    applied_at: new Date().toISOString(),
  });
  const results = await pending;
  assert.ok(
    results.every(
      (r) => r.request_id === request_id && r.alarm_id === alarm_id,
    ),
  );
  assert.equal(
    (await set(client, { ...args, time: "08:00" })).next_action,
    "correct_input",
  );
});

test("one key used by two assistants on a phone and by an assistant on another phone sets an alarm for each", async () => {
  const first = await connect("120020");
  const second = await connect("120021", first.key);
  const elsewhere = await connect("120022");
  const results = Promise.all([
    set(first),
    set(second),
    set(elsewhere, { ...args, time: "08:00" }),
  ]);
  const fetchAll = async (key, count) => {
    for (let i = 0; i < 60; i++) {
      const { commands } = await (await phone(key, "fetch")).json();
      if (commands.length >= count) return commands;
      await new Promise((resolve) => setTimeout(resolve, 50));
    }
    assert.fail("Missing commands");
  };
  const here = await fetchAll(first.key, 2);
  const there = await fetchAll(elsewhere.key, 1);
  assert.equal(here.length, 2);
  assert.equal(new Set(here.map((c) => c.grant_id)).size, 2);
  assert.equal(new Set(here.map((c) => c.alarm_id)).size, 2);
  assert.equal(there.length, 1);
  assert.equal(there[0].changes.scheduled_at, "2099-01-15T02:30:00Z");
  for (const [key, command] of [
    [first.key, here[0]],
    [first.key, here[1]],
    [elsewhere.key, there[0]],
  ])
    await phone(key, "ack", {
      request_id: command.request_id,
      alarm_id: command.alarm_id,
      status: "applied",
      sequence: 1,
      revision: 1,
      applied_at: new Date().toISOString(),
    });
  const outcomes = await results;
  assert.deepEqual(
    outcomes.map((r) => r.status),
    ["confirmed", "confirmed", "confirmed"],
  );
  assert.equal(new Set(outcomes.map((r) => r.request_id)).size, 3);
  assert.deepEqual(
    new Set(outcomes.map((r) => r.request_id)),
    new Set([...here, ...there].map((c) => c.request_id)),
  );
});

const lookup = async (client, request_id) =>
  (
    await rpc(client.access_token, "tools/call", {
      name: "list_alarms",
      arguments: { request_id },
    })
  )?.structuredContent;

test("list_alarms reports a queued request separately from unavailable current state", async () => {
  const client = await connect("120006");
  const { tools } = await rpc(client.access_token, "tools/list");
  assert.ok(
    tools.some(
      (tool) =>
        tool.name === "list_alarms" && tool.inputSchema.properties.request_id,
    ),
  );
  const pending = set(client);
  const { request_id, alarm_id } = await fetchOne(client);
  const result = await lookup(client, request_id);
  assert.deepEqual(result.request, {
    request_id,
    alarm_id,
    status: "queued",
    next_action: "none",
  });
  assert.equal(result.alarms, null);
  assert.equal(result.synced_at, null);
  assert.match(result.warning, /unavailable/);
  await phone(client.key, "ack", {
    request_id,
    alarm_id,
    sequence: 1,
    status: "failed",
    code: "exact_alarm_access_required",
  });
  await pending;
});

test("a lost response replays the saved confirmation after Worker restart", async () => {
  const client = await connect("120007");
  const lost = set(client);
  const { request_id, alarm_id } = await fetchOne(client);
  const ack = {
    request_id,
    alarm_id,
    status: "applied",
    sequence: 1,
    revision: 1,
    applied_at: new Date().toISOString(),
  };
  assert.equal((await phone(client.key, "ack", ack)).status, 200);
  await lost;
  await restart();
  const confirmed = {
    request_id,
    alarm_id,
    status: "confirmed",
    revision: 1,
    next_action: "none",
  };
  assert.deepEqual(await set(client), confirmed);
  assert.deepEqual((await lookup(client, request_id)).request, confirmed);
  assert.equal((await phone(client.key, "ack", ack)).status, 200);
  assert.deepEqual(
    (await (await phone(client.key, "fetch")).json()).commands,
    [],
  );
});

test("unknown requests and requests from another grant or installation are indistinguishable", async () => {
  const owner = await connect("120008");
  const pending = set(owner);
  const { request_id, alarm_id } = await fetchOne(owner);
  await phone(owner.key, "ack", {
    request_id,
    alarm_id,
    sequence: 1,
    status: "failed",
    code: "exact_alarm_access_required",
  });
  assert.deepEqual((await lookup(owner, request_id)).request, await pending);
  const unknown = await lookup(owner, crypto.randomUUID());
  assert.deepEqual(unknown.request, {
    status: "unavailable",
    next_action: "none",
  });
  for (const client of [
    await connect("120009", owner.key),
    await connect("120010"),
  ]) {
    assert.deepEqual(await lookup(client, request_id), unknown);
    const forged = await rpc(client.access_token, "tools/call", {
      name: "list_alarms",
      arguments: {
        request_id,
        grant_id: (await initialize(owner.access_token))._meta.grant_id,
      },
    });
    assert.equal(forged.structuredContent.code, "invalid_input");
  }
});

test("a lost Allow reply can be retried by the same phone after exchange and restart", async () => {
  const request = await pending("120011");
  await request.decide("allow"); // The phone never receives the response.
  const client = await exchange(request);
  await restart();
  assert.equal((await request.decide("allow")).status, 200);
  assert.equal(
    (await phone(secret(), "allow", { request_id: request.request_id })).status,
    400,
  );
  assert.equal((await request.decide("cancel")).status, 400);
  assert.equal((await request.finish()).status, 400);
  const result = set(client);
  const { request_id, alarm_id, grant_id } = await fetchOne(client);
  assert.equal(grant_id, request.request_id);
  assert.equal(
    (
      await phone(client.key, "ack", {
        request_id,
        alarm_id,
        sequence: 1,
        status: "applied",
        revision: 1,
        applied_at: new Date().toISOString(),
      })
    ).status,
    200,
  );
  assert.equal((await result).status, "confirmed");
});

test(
  "expiry stops delivery but timely application evidence still confirms the request",
  { timeout: 80000 },
  async () => {
    const client = await connect("120012");
    // The tool accepts whole minutes. Leave enough time for the first fetch.
    const deadline = Math.ceil((Date.now() + 5000) / 60000) * 60000;
    const at = new Date(deadline).toISOString();
    const input = {
      ...args,
      date: at.slice(0, 10),
      time: at.slice(11, 16),
      time_zone: "UTC",
    };
    const first = set(client, input);
    const { request_id, alarm_id } = await fetchOne(client);
    await first;
    await new Promise((resolve) =>
      setTimeout(resolve, Math.max(0, deadline - Date.now() + 100)),
    );
    const expired = {
      request_id,
      status: "expired",
      warning: "Application is unconfirmed. The alarm may still ring.",
      next_action: "none",
    };
    assert.deepEqual((await lookup(client, request_id)).request, expired);
    assert.deepEqual(await set(client, input), expired);
    assert.deepEqual(
      (await (await phone(client.key, "fetch")).json()).commands,
      [],
    );
    const ack = {
      request_id,
      alarm_id,
      sequence: 1,
      status: "applied",
      revision: 1,
      applied_at: at,
    };
    assert.equal((await phone(client.key, "ack", ack)).status, 400);
    assert.deepEqual((await lookup(client, request_id)).request, expired);
    ack.applied_at = new Date(deadline - 1).toISOString();
    assert.equal((await phone(client.key, "ack", ack)).status, 200);
    assert.deepEqual((await lookup(client, request_id)).request, {
      request_id,
      alarm_id,
      status: "confirmed",
      revision: 1,
      next_action: "none",
    });
  },
);

// Harsh's decision of 18 December 2026 (#58): a request the phone reads after its time sets
// nothing, so the phone says so and the assistant hears it, instead of "may still ring".
const tooLate = ({ request_id, alarm_id }) => ({
  request_id,
  alarm_id,
  sequence: 1,
  status: "failed",
  code: "too_late",
});

test("a request the phone read too late is reported as not set", async () => {
  const client = await connect("120013");
  const call = set(client, { ...args, idempotency_key: "late1" });
  const command = await fetchOne(client);
  assert.equal(command.changes.external_id, undefined);
  assert.equal(
    (await phone(client.key, "ack", { ...tooLate(command), sequence: 2 }))
      .status,
    400,
  );
  assert.equal((await phone(client.key, "ack", tooLate(command))).status, 200);
  const notSet = {
    request_id: command.request_id,
    status: "failed",
    code: "too_late",
    next_action: "none",
  };
  assert.deepEqual(await call, notSet);
  // The answer stays: a repeat of the reply, a lookup and a replay all keep it.
  assert.equal((await phone(client.key, "ack", tooLate(command))).status, 200);
  assert.deepEqual((await lookup(client, command.request_id)).request, notSet);
  assert.deepEqual(
    await set(client, { ...args, idempotency_key: "late1" }),
    notSet,
  );
  // The phone set nothing, so no later confirmation can replace the answer.
  const applied = {
    request_id: command.request_id,
    alarm_id: command.alarm_id,
    sequence: 1,
    status: "applied",
    revision: 1,
    applied_at: new Date().toISOString(),
  };
  assert.equal((await phone(client.key, "ack", applied)).status, 400);
  assert.deepEqual((await lookup(client, command.request_id)).request, notSet);
});

test(
  "a too-late reply after the deadline replaces the uncertain expired result",
  { timeout: 80000, skip: !process.env.REAL_TIME },
  async () => {
    const client = await connect("120014");
    const deadline = Math.ceil((Date.now() + 5000) / 60000) * 60000;
    const at = new Date(deadline).toISOString();
    const input = {
      ...args,
      idempotency_key: "late2",
      date: at.slice(0, 10),
      time: at.slice(11, 16),
      time_zone: "UTC",
    };
    const first = set(client, input);
    const command = await fetchOne(client);
    await first;
    await new Promise((resolve) =>
      setTimeout(resolve, Math.max(0, deadline - Date.now() + 100)),
    );
    // With no reply the outcome stays uncertain.
    assert.deepEqual((await lookup(client, command.request_id)).request, {
      request_id: command.request_id,
      status: "expired",
      warning: "Application is unconfirmed. The alarm may still ring.",
      next_action: "none",
    });
    // The phone read the request after its time and set nothing.
    assert.equal(
      (await phone(client.key, "ack", tooLate(command))).status,
      200,
    );
    const notSet = {
      request_id: command.request_id,
      status: "failed",
      code: "too_late",
      next_action: "none",
    };
    assert.deepEqual(
      (await lookup(client, command.request_id)).request,
      notSet,
    );
    assert.deepEqual(await set(client, input), notSet);
  },
);
