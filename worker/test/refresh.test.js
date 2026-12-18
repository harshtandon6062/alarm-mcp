// What list_alarms does when the saved list may be outdated.
import { test, after, beforeEach } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/worker.js";
const { connect, rpc, phone, share, dispose, google, now, skip, skipToWake } =
  await import("./client.js");

after(dispose);

const minute = 60000;
const warning = "This list may be outdated.";
let sent, times, answer, authorize;
beforeEach(() => {
  sent = [];
  times = [];
  answer = () => Response.json({ name: "projects/fake/messages/1" });
  authorize = () => Response.json({ access_token: "google" });
  google.fetch = async (request) => {
    if (request.url === "https://oauth2.googleapis.com/token")
      return authorize();
    times.push(now());
    sent.push(await request.json());
    return answer();
  };
});

const alarm = {
  alarm_id: "a1",
  revision: 1,
  enabled: true,
  scheduled_at: "2099-01-15T01:30:00Z",
  label: "Airport",
  created_by: "user",
  last_modified_by: "user",
  last_modified_at: "2026-12-14T18:05:00Z",
  last_time_changed_by: "user",
};
const call = async (client, name, input) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: input }))
    .structuredContent;
const list = (client, input = {}) => call(client, "list_alarms", input);
const set = (client, deadline, key = "k1") => {
  const [date, time] = new Date(deadline).toISOString().split("T");
  return call(client, "set_alarm", {
    idempotency_key: key,
    date,
    time: time.slice(0, 5),
    time_zone: "UTC",
  });
};
const fetched = async (client) => (await phone(client.key, "fetch")).json();
async function until(ready) {
  for (let i = 0; !(await ready()); i++) {
    assert.ok(i < 500, "Never happened");
    await new Promise((resolve) => setTimeout(resolve, 10));
  }
}
const waitForPush = (count) => until(() => sent.length >= count);
async function timed(work) {
  const start = Date.now();
  return [await work, Date.now() - start];
}
const acknowledge = (client, { request_id, alarm_id }) =>
  phone(client.key, "ack", {
    request_id,
    alarm_id,
    sequence: 1,
    status: "applied",
    revision: 1,
    applied_at: new Date(now()).toISOString(),
  });

/** A phone whose list was saved two minutes ago. */
async function stale(code) {
  const client = await connect(code);
  await phone(client.key, "register", { token: "device-" + code });
  await share(client, { version: 1, alarms: [alarm] });
  await skip(client.key, 2 * minute);
  return client;
}

test("a fresh list returns at once without waking the phone", async () => {
  const client = await stale("140001");
  await share(client, { version: 2, alarms: [] });
  const [{ alarms, warning }, took] = await timed(list(client));
  assert.deepEqual(alarms, []);
  assert.equal(warning, undefined);
  assert.ok(took < 2000);
  assert.deepEqual(sent, []);
});

test("an older list wakes the phone and returns its answer without a warning", async () => {
  const client = await stale("140002");
  const start = now();
  const reading = list(client);
  await waitForPush(1);
  // Nothing in the push tells a read from any other wake-up.
  assert.deepEqual(sent, [
    {
      message: {
        token: "device-140002",
        android: { priority: "HIGH", collapse_key: "sync" },
        data: { sync: "1" },
      },
    },
  ]);
  // The phone answers even though nothing changed.
  await share(client, { version: 2, alarms: [alarm] });
  const [{ synced_at, ...rest }, took] = await timed(reading);
  assert.deepEqual(rest, { alarms: [alarm] });
  assert.ok(Date.parse(synced_at) >= start);
  assert.ok(took < 2000);
});

test("a phone that has never sent its list is asked for it", async () => {
  const client = await connect("140003");
  await phone(client.key, "register", { token: "device" });
  const reading = list(client);
  await waitForPush(1);
  await share(client, { version: 1, alarms: [alarm] });
  const { alarms, warning } = await reading;
  assert.deepEqual(alarms, [alarm]);
  assert.equal(warning, undefined);
});

test("an unanswered read returns the last list after ten seconds and sends nothing later", async () => {
  const client = await stale("140004");
  const asked = now();
  const [{ synced_at, ...rest }, took] = await timed(list(client));
  assert.deepEqual(rest, { alarms: [alarm], warning });
  assert.ok(Date.parse(synced_at) < asked - minute);
  assert.ok(took >= 9500 && took < 12000, String(took));
  assert.equal(sent.length, 1);
  assert.equal(await skipToWake(client.key), false);
});

test("a push that takes too long to prepare is dropped with the read", async () => {
  const client = await stale("140005");
  let ready;
  const hold = new Promise((resolve) => (ready = resolve));
  authorize = async () => {
    await hold;
    return Response.json({ access_token: "google" });
  };
  assert.equal((await list(client)).warning, warning);
  ready();
  await new Promise((resolve) => setTimeout(resolve, 200));
  assert.deepEqual(sent, []);
});

test("only a copy taken after the request counts as the answer", async () => {
  const client = await stale("140006");
  // The phone contacts the Worker just before the read, but its copy is held up.
  const { as_of } = await fetched(client);
  await skip(client.key, 1000);
  let result;
  const reading = list(client).then((value) => (result = value));
  await waitForPush(1);
  const older = [
    { version: 2, as_of },
    { version: 3 },
    { version: 4, as_of: now() + minute },
    { version: 5, as_of: "soon" },
  ];
  for (const copy of older) {
    const reply = await phone(client.key, "sync", { ...copy, alarms: [] });
    assert.equal(reply.status, 200);
  }
  await new Promise((resolve) => setTimeout(resolve, 200));
  assert.equal(result, undefined);

  // Another read joins the same wake-up rather than trusting the delayed copy.
  const second = list(client);
  await share(client, { version: 6, alarms: [alarm] });
  await reading;
  assert.deepEqual(result.alarms, [alarm]);
  assert.equal(result.warning, undefined);
  assert.equal((await second).warning, undefined);
  assert.equal(sent.length, 1);
});

test("a delayed copy still leaves the warning when nobody answers", async () => {
  const client = await stale("140007");
  const { as_of } = await fetched(client);
  await skip(client.key, 1000);
  const reading = list(client);
  await waitForPush(1);
  await phone(client.key, "sync", { version: 2, as_of, alarms: [] });
  assert.equal((await reading).warning, warning);
  // Nor does it look fresh to the next read, which cannot wake the phone.
  answer = () => new Response(null, { status: 503 });
  assert.equal((await list(client)).warning, warning);
});

test("an answer overtaken by a later change still proves the list is current", async () => {
  const client = await stale("140008");
  const { as_of: before } = await fetched(client);
  await skip(client.key, 1000);
  const reading = list(client);
  await waitForPush(1);
  const { as_of } = await fetched(client);
  // Numbered in the order they were taken, so the later copy stays.
  await phone(client.key, "sync", { version: 3, as_of: before, alarms: [] });
  await phone(client.key, "sync", { version: 2, as_of, alarms: [alarm] });
  const { alarms, warning } = await reading;
  assert.deepEqual(alarms, []);
  assert.equal(warning, undefined);
});

test("a copy taken before a confirmed change cannot hide that it is missing", async () => {
  const client = await stale("140009");
  const creating = set(client, now() + 60 * minute);
  await waitForPush(1);
  const {
    as_of,
    commands: [command],
  } = await fetched(client);
  await acknowledge(client, command);
  assert.equal((await creating).status, "confirmed");
  await phone(client.key, "sync", { version: 2, as_of, alarms: [alarm] });
  answer = () => new Response(null, { status: 503 });
  await skip(client.key, 11000);
  assert.equal((await list(client)).warning, warning);
  // The copy the phone takes after applying it has the alarm.
  const added = { ...alarm, alarm_id: command.alarm_id };
  await share(client, { version: 3, alarms: [alarm, added] });
  assert.equal((await list(client)).warning, undefined);
});

test("reads at the same time share one wake-up, across assistants", async () => {
  const first = await stale("140010");
  const second = await connect("140011", first.key);
  const reads = [list(first), list(first), list(second)];
  await waitForPush(1);
  reads.push(list(second));
  await new Promise((resolve) => setTimeout(resolve, 200));
  await share(first, { version: 2, alarms: [] });
  for (const { alarms, warning } of await Promise.all(reads)) {
    assert.deepEqual(alarms, []);
    assert.equal(warning, undefined);
  }
  assert.equal(sent.length, 1);
});

test("a read returns its request's outcome as it is after the phone answers", async () => {
  const client = await stale("140012");
  const queued = await set(client, now() + 60 * minute);
  assert.equal(queued.status, "queued");
  await skip(client.key, 15000);
  const reading = list(client, { request_id: queued.request_id });
  await waitForPush(2);
  const { as_of, commands } = await fetched(client);
  assert.equal(commands.length, 1);
  await acknowledge(client, commands[0]);
  const added = { ...alarm, alarm_id: queued.alarm_id };
  await phone(client.key, "sync", { version: 2, as_of, alarms: [added] });
  const { alarms, warning, request } = await reading;
  assert.deepEqual(alarms, [added]);
  assert.equal(warning, undefined);
  assert.deepEqual(request, { ...queued, status: "confirmed", revision: 1 });
});

test("a read shares a request's wake-up and leaves its deadline and retries alone", async () => {
  const client = await stale("140013");
  await skip(client.key, minute - (now() % minute));
  const start = now();
  const deadline = Math.floor(start / minute) * minute + 60 * minute;
  const creating = set(client, deadline);
  await waitForPush(1);
  // The request's push has just left, so the read waits for that one.
  assert.equal((await list(client)).warning, warning);
  assert.equal(sent.length, 1);
  await creating;
  // The read waits ten seconds of real time. Starting it at 15 seconds ends
  // that wait 5 seconds before the request's own retry at 30, so counting the
  // pushes when it returns never races that retry (#49).
  assert.ok(now() < start + 15000, "The request took too long");
  await skip(client.key, start + 15000 - now());
  // Too long ago to wait for, so this read sends its own.
  assert.equal((await list(client)).warning, warning);
  assert.equal(sent.length, 2);
  while (now() < start + 3 * minute && (await skipToWake(client.key)))
    await new Promise((resolve) => setTimeout(resolve, 50));
  assert.deepEqual(
    times.map((at) => Math.round((at - start) / 5000) * 5),
    [0, 15, 30, 90, 210],
  );
  const { commands } = await fetched(client);
  assert.equal(Date.parse(commands[0].deadline), deadline);
});

test("a request made while a read's push is being prepared shares it", async () => {
  const client = await stale("140014");
  let ready;
  const hold = new Promise((resolve) => (ready = resolve));
  let preparing = 0;
  authorize = async () => {
    preparing++;
    await hold;
    return Response.json({ access_token: "google" });
  };
  const reading = list(client);
  await until(() => preparing);
  const creating = set(client, now() + 60 * minute);
  await until(async () => (await fetched(client)).commands.length);
  await new Promise((resolve) => setTimeout(resolve, 100));
  ready();
  await waitForPush(1);
  const { as_of, commands } = await fetched(client);
  await acknowledge(client, commands[0]);
  const added = { ...alarm, alarm_id: commands[0].alarm_id };
  await phone(client.key, "sync", { version: 2, as_of, alarms: [added] });
  assert.equal((await creating).status, "confirmed");
  assert.equal((await reading).warning, undefined);
  assert.equal(sent.length, 1);
  assert.equal(preparing, 1);
});

test("repeated reads send at most five pushes, then one every six minutes", async () => {
  const client = await stale("140015");
  const start = now();
  // A refused push ends the wait at once, but still counts.
  answer = () => new Response(null, { status: 503 });
  for (let i = 0; i < 8; i++)
    assert.equal((await list(client)).warning, warning);
  assert.equal(sent.length, 5);
  for (let i = 0; i < 12; i++) {
    await skip(client.key, 2 * minute);
    await list(client);
  }
  assert.equal(sent.length, 9);
  assert.ok(now() - start < 25 * minute);
  // Requests do not use up this allowance or wait for it.
  answer = () => Response.json({});
  // Still waiting when the Worker stops.
  set(client, now() + 60 * minute).catch(() => {});
  await waitForPush(10);
});

test("a read sends nothing while the provider asks us to wait, and passes its hold on", async () => {
  const client = await stale("140016");
  answer = () =>
    new Response(null, { status: 429, headers: { "retry-after": "240" } });
  const [held, took] = await timed(list(client));
  assert.equal(held.warning, warning);
  assert.ok(took < 2000);
  assert.equal(sent.length, 1);
  answer = () => Response.json({});
  const [again, quick] = await timed(list(client));
  assert.equal(again.warning, warning);
  assert.ok(quick < 2000);
  // A new request keeps to the same hold.
  const start = times[0];
  // Still waiting when the Worker stops.
  set(client, now() + 60 * minute).catch(() => {});
  await until(async () => (await fetched(client)).commands.length);
  assert.equal(sent.length, 1);
  await skipToWake(client.key);
  await waitForPush(2);
  assert.equal(Math.round((times[1] - start) / 5000) * 5, 240);
});

test("a read returns at once when no push can reach the phone", async () => {
  const client = await connect("140017");
  await share(client, { version: 1, alarms: [alarm] });
  await skip(client.key, 2 * minute);
  const [untokened, took] = await timed(list(client));
  assert.deepEqual(untokened.alarms, [alarm]);
  assert.equal(untokened.warning, warning);
  assert.ok(took < 2000);

  // Google reports a dead token on the first read. Later reads do not use it.
  await phone(client.key, "register", { token: "dead" });
  answer = () =>
    Response.json(
      { error: { details: [{ errorCode: "UNREGISTERED" }] } },
      { status: 404 },
    );
  for (let i = 0; i < 2; i++)
    assert.equal((await list(client)).warning, warning);
  assert.equal(sent.length, 1);
});
