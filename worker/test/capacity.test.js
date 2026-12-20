// How many alarms assistants may keep and how large the shared list may be (#128).
import { test, after } from "node:test";
import assert from "node:assert/strict";

// The test entry lets a test move the Worker's clock.
process.env.WORKER_ENTRY = "test/worker.js";
const { connect, rpc, phone, share, send, secret, skip, dispose } =
  await import("./client.js");

after(dispose);

const call = async (client, name, input) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: input }))
    .structuredContent;
const set = (client, input) => call(client, "set_alarm", input);
const list = (client) => call(client, "list_alarms", {});
const request = (key, overrides = {}) => ({
  idempotency_key: key,
  date: "2099-01-15",
  time: "07:00",
  time_zone: "Asia/Kolkata",
  ...overrides,
});
const pending = async (client) =>
  (await (await phone(client.key, "fetch")).json()).commands;
// Waits for a request that has not answered yet to reach the phone's queue.
async function awaitCommands(client, count = 1) {
  for (let i = 0; i < 100; i++) {
    const commands = await pending(client);
    if (commands.length >= count) return commands;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  assert.fail("No command");
}

// A current alarm as the phone shares it.
const alarm = (id, created_by, extra = {}) => ({
  alarm_id: id,
  revision: 1,
  enabled: true,
  scheduled_at: "2099-01-15T01:30:00Z",
  label: "Alarm " + id,
  created_by,
  last_modified_by: created_by,
  last_modified_at: "2026-12-20T10:00:00Z",
  last_time_changed_by: created_by,
  ...extra,
});
const alarms = (prefix, count, created_by, extra) =>
  Array.from({ length: count }, (_, i) =>
    alarm(prefix + i, created_by, extra?.(i)),
  );
// Metadata at the 4 KB limit that alarms could be given before #128.
const legacy = (i) => {
  const metadata = { note: "" };
  metadata.note = "m".repeat(4096 - JSON.stringify(metadata).length);
  return { metadata, external_source: "calendar:work", external_id: "e" + i };
};
const limitReached = {
  status: "failed",
  code: "alarm_limit_reached",
  limit: 100,
  next_action: "user_intervention",
};

test("a paired phone's list larger than 64 KB, up to 1 MB, is accepted with metadata unchanged", async () => {
  const client = await connect("128001");
  // 100 assistant alarms that kept 4 KB of metadata each, and many manual ones.
  const list_ = [
    ...alarms("a", 100, "g-old", legacy),
    ...alarms("m", 900, "user"),
  ];
  const copy = { version: 1, alarms: list_ };
  const size = new TextEncoder().encode(JSON.stringify(copy)).length;
  assert.ok(size > 600 * 1024 && size < 1000 * 1024, String(size));
  assert.equal((await share(client, copy)).status, 200);
  const { alarms: listed } = await list(client);
  assert.deepEqual(listed, list_);
});

test("a paired phone's upload over 1 MB is refused", async () => {
  const client = await connect("128002");
  const { as_of } = await (await phone(client.key, "fetch")).json();
  const body = JSON.stringify({
    version: 1,
    as_of,
    alarms: alarms("m", 0, "user"),
    padding: "p".repeat(1024 * 1024),
  });
  for (const chunked of [false, true]) {
    const response = await send("/phone/sync", {
      method: "POST",
      headers: {
        authorization: "Bearer " + client.key,
        "content-type": "application/json",
      },
      ...(chunked
        ? {
            duplex: "half",
            body: new ReadableStream({
              start(controller) {
                controller.enqueue(new TextEncoder().encode(body));
                controller.close();
              },
            }),
          }
        : { body }),
    });
    assert.equal(response.status, 413, chunked ? "chunked" : "with length");
  }
});

test("a list over 64 KB needs a paired phone's credential and only goes to /phone/sync", async () => {
  const client = await connect("128003");
  const body = JSON.stringify({
    version: 1,
    alarms: alarms("m", 400, "user"),
  });
  assert.ok(body.length > 64 * 1024);
  const post = (path, key) =>
    send(path, {
      method: "POST",
      headers: {
        authorization: "Bearer " + key,
        "content-type": "application/json",
      },
      body,
    });
  // An installation that was never paired, a malformed credential and other phone paths.
  assert.equal((await post("/phone/sync", secret())).status, 413);
  assert.equal((await post("/phone/sync", "short")).status, 413);
  for (const path of ["/phone/ack", "/phone/register", "/phone/fetch"])
    assert.equal((await post(path, client.key)).status, 413, path);
  assert.equal((await post("/phone/sync", client.key)).status, 200);
});

test("set_alarm and update_alarm accept at most 1 KB of custom metadata", async () => {
  const client = await connect("128004");
  const sized = (bytes) => {
    const metadata = { note: "" };
    metadata.note = "x".repeat(bytes - JSON.stringify(metadata).length);
    assert.equal(
      new TextEncoder().encode(JSON.stringify(metadata)).length,
      bytes,
    );
    return metadata;
  };
  const refused = {
    status: "failed",
    code: "invalid_input",
    next_action: "correct_input",
  };
  assert.deepEqual(
    await set(client, request("big", { metadata: sized(1025) })),
    refused,
  );
  assert.deepEqual(await pending(client), []);
  const accepted = set(client, request("fits", { metadata: sized(1024) }));
  const [command] = await awaitCommands(client);
  assert.deepEqual(command.changes.metadata, sized(1024));
  assert.equal(
    (
      await phone(client.key, "ack", {
        request_id: command.request_id,
        alarm_id: command.alarm_id,
        sequence: 1,
        status: "applied",
        revision: 1,
        applied_at: new Date().toISOString(),
      })
    ).status,
    200,
  );
  assert.equal((await accepted).status, "confirmed");
  assert.deepEqual(
    await call(client, "update_alarm", {
      idempotency_key: "u1",
      alarm_id: command.alarm_id,
      expected_revision: 1,
      changes: { metadata: sized(1025) },
    }),
    refused,
  );
  assert.deepEqual(await pending(client), []);
});

test("set_alarm describes the 1 KB metadata limit and the 100-alarm limit", async () => {
  const client = await connect("128005");
  const { tools } = await rpc(client.access_token, "tools/list");
  const setAlarm = tools.find((tool) => tool.name === "set_alarm");
  for (const term of [
    "1 KB",
    "100",
    "alarm_limit_reached",
    "user_intervention",
  ])
    assert.ok(setAlarm.description.includes(term), term);
  assert.ok(!setAlarm.description.includes("4 KB"));
  assert.ok(
    setAlarm.inputSchema.properties.metadata.description.includes("1 KB"),
  );
});

test("assistants share a limit of 100 current alarms, and manual alarms do not count", async () => {
  const client = await connect("128006");
  const other = await connect("128007", client.key);
  // 99 alarms from two assistants, one of them off, and 300 manual alarms.
  const current = [
    ...alarms("a", 60, "g-one"),
    ...alarms("b", 38, "g-two"),
    alarm("off", "g-two", { enabled: false }),
    ...alarms("m", 300, "user"),
  ];
  assert.equal(
    (await share(client, { version: 1, alarms: current })).status,
    200,
  );
  // The hundredth is accepted and counts while it waits for the phone.
  const hundredth = set(client, request("k100"));
  const [command] = await awaitCommands(client);
  assert.ok(command.alarm_id);
  assert.deepEqual(await set(other, request("k101")), limitReached);
  // Nothing more reaches the phone, and the refusal is not kept against the key.
  assert.deepEqual(
    (await pending(client)).map(({ request_id }) => request_id),
    [command.request_id],
  );
  assert.equal(
    (
      await phone(client.key, "ack", {
        request_id: command.request_id,
        alarm_id: command.alarm_id,
        sequence: 1,
        status: "applied",
        revision: 1,
        applied_at: new Date().toISOString(),
      })
    ).status,
    200,
  );
  assert.equal((await hundredth).status, "confirmed");
  // Confirmed, but the shared list does not show it yet, so it may be outdated.
  assert.deepEqual(await set(client, request("k102")), {
    ...limitReached,
    warning: "Counted from a list that may be outdated.",
  });
  // Once the person deletes one, the same key can be used again.
  const later = [
    ...current.filter(({ alarm_id }) => alarm_id !== "a0"),
    alarm(command.alarm_id, client.grant_id ?? "g-one"),
  ];
  assert.equal(
    (await share(client, { version: 2, alarms: later })).status,
    200,
  );
  const retried = set(other, request("k101"));
  const [again] = await awaitCommands(client);
  assert.notEqual(again.request_id, command.request_id);
  assert.equal((await retried).status, "queued");
});

test("at the limit, a request for a commitment that already has an alarm still reaches the phone", async () => {
  const client = await connect("128008");
  const current = alarms("a", 100, "g-one", (i) => ({
    external_source: "calendar:work",
    external_id: "e" + i,
  }));
  await share(client, { version: 1, alarms: current });
  assert.deepEqual(
    await set(
      client,
      request("other", {
        external_source: "calendar:work",
        external_id: "new",
      }),
    ),
    limitReached,
  );
  const known = set(
    client,
    request("known", { external_source: "calendar:work", external_id: "e7" }),
  );
  const [command] = await awaitCommands(client);
  assert.equal(command.changes.external_id, "e7");
  assert.equal(
    (
      await phone(client.key, "ack", {
        request_id: command.request_id,
        alarm_id: command.alarm_id,
        sequence: 1,
        status: "existing",
        existing_alarm_id: "a7",
        revision: 1,
        applied_at: new Date().toISOString(),
      })
    ).status,
    200,
  );
  assert.deepEqual(await known, {
    request_id: command.request_id,
    alarm_id: "a7",
    status: "existing",
    revision: 1,
    next_action: "none",
  });
});

test("a refusal counted from an old list says the list may be outdated", async () => {
  const client = await connect("128009");
  await share(client, { version: 1, alarms: alarms("a", 100, "g-one") });
  await skip(client.key, 2 * 60_000);
  assert.deepEqual(await set(client, request("late")), {
    ...limitReached,
    warning: "Counted from a list that may be outdated.",
  });
});

test("the phone's own refusal at the limit reaches the assistant", async () => {
  const client = await connect("128010");
  const result = set(client, request("phone"));
  const [command] = await awaitCommands(client);
  assert.equal(
    (
      await phone(client.key, "ack", {
        request_id: command.request_id,
        alarm_id: command.alarm_id,
        sequence: 1,
        status: "failed",
        code: "alarm_limit_reached",
      })
    ).status,
    200,
  );
  assert.deepEqual(await result, {
    request_id: command.request_id,
    ...limitReached,
  });
  // A replay gets the same answer without reaching the phone again.
  assert.deepEqual(await set(client, request("phone")), await result);
  assert.deepEqual(await pending(client), []);
});

test("the phone's word that Android holds all the alarms it allows reaches the assistant", async () => {
  const client = await connect("128011");
  const created = set(client, request("full"));
  const [command] = await awaitCommands(client);
  assert.equal(
    (
      await phone(client.key, "ack", {
        request_id: command.request_id,
        alarm_id: command.alarm_id,
        sequence: 1,
        status: "failed",
        code: "phone_alarm_limit_reached",
      })
    ).status,
    200,
  );
  assert.deepEqual(await created, {
    request_id: command.request_id,
    status: "failed",
    code: "phone_alarm_limit_reached",
    next_action: "user_intervention",
  });
  // A move of an alarm already set gets the same answer, and the alarm stays as it was.
  await share(client, { version: 1, alarms: [alarm("a1", "g-one")] });
  const moved = call(client, "update_alarm", {
    idempotency_key: "move",
    alarm_id: "a1",
    expected_revision: 1,
    changes: { date: "2099-01-15", time: "06:00", time_zone: "Asia/Kolkata" },
  });
  const [change] = await awaitCommands(client);
  assert.equal(change.operation, "update_alarm");
  assert.equal(
    (
      await phone(client.key, "ack", {
        request_id: change.request_id,
        alarm_id: "a1",
        operation: "update_alarm",
        sequence: change.sequence,
        status: "failed",
        code: "phone_alarm_limit_reached",
      })
    ).status,
    200,
  );
  assert.deepEqual(await moved, {
    request_id: change.request_id,
    status: "failed",
    code: "phone_alarm_limit_reached",
    next_action: "user_intervention",
  });
});
