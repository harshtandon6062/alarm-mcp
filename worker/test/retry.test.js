import { test, after, beforeEach } from "node:test";
import assert from "node:assert/strict";
import {
  connect,
  rpc,
  phone,
  dispose,
  google,
  now,
  restart,
  skip,
  skipToWake,
} from "./client.js";

after(dispose);

const minute = 60000;
let sent, answer, authorize;
beforeEach(() => {
  sent = [];
  answer = () => Response.json({ name: "projects/fake/messages/1" });
  authorize = () => Response.json({ access_token: "google" });
  google.fetch = (request) => {
    if (request.url === "https://oauth2.googleapis.com/token")
      return authorize();
    sent.push(now());
    return answer(sent.length);
  };
});

/** Pairs a phone at the start of a minute, so deadlines fall on whole minutes from then. */
async function paired(code) {
  const client = await connect(code);
  await phone(client.key, "register", { token: "device-" + code });
  await skip(client.key, minute - (now() % minute));
  return client;
}
function request(client, deadline, key = "k1") {
  const [date, time] = new Date(deadline).toISOString().split("T");
  return rpc(client.access_token, "tools/call", {
    name: "set_alarm",
    arguments: {
      idempotency_key: key,
      date,
      time: time.slice(0, 5),
      time_zone: "UTC",
    },
  })
    .then((result) => result.structuredContent)
    .catch(() => {});
}
async function waitForPush(count) {
  for (let i = 0; sent.length < count; i++) {
    assert.ok(i < 500, "No push");
    await new Promise((resolve) => setTimeout(resolve, 10));
  }
}
/** Seconds after `start`, ignoring the few milliseconds each step really takes. */
const seconds = (start) =>
  sent.map((at) => Math.round((at - start) / 5000) * 5);
async function runUntil(client, end) {
  while (now() < end && (await skipToWake(client.key)))
    await new Promise((resolve) => setTimeout(resolve, 20));
}

test("an unanswered request wakes the phone at the agreed intervals", async () => {
  const client = await paired("130001");
  const start = now();
  request(client, start - (start % minute) + 24 * 60 * minute);
  await waitForPush(1);
  await runUntil(client, start + 60 * minute);
  assert.deepEqual(
    seconds(start),
    [0, 30, 90, 210, 510, 1410, 2310, 3210, 4110],
  );
});

test("wake-ups speed up in the last 15, 5 and 1 minutes and stop at the deadline", async () => {
  for (const [code, minutes, expected] of [
    // The gap to 2310 no longer fits once 15 minutes remain.
    [
      "130002",
      40,
      [
        0, 30, 90, 210, 510, 1410, 1710, 2010, 2100, 2160, 2220, 2280, 2340,
        2370,
      ],
    ],
    // At 2100 the gap since 1410 is already too long.
    [
      "130003",
      50,
      [
        0, 30, 90, 210, 510, 1410, 2100, 2400, 2700, 2760, 2820, 2880, 2940,
        2970,
      ],
    ],
    ["130004", 1, [0, 30]],
  ]) {
    sent = [];
    const client = await paired(code);
    const start = now();
    request(client, start + minutes * minute);
    await waitForPush(1);
    await runUntil(client, start + 2 * 60 * minute);
    assert.deepEqual(seconds(start), expected);
    assert.equal(await skipToWake(client.key), false);
  }
});

const commands = async (client) =>
  (await (await phone(client.key, "fetch")).json()).commands;
async function waitForCommands(client, count) {
  let waiting;
  for (let i = 0; (waiting = await commands(client)).length < count; i++) {
    assert.ok(i < 200, "Missing request");
    await new Promise((resolve) => setTimeout(resolve, 10));
  }
  return waiting;
}

test("requests from two assistants share each wake-up for a phone", async () => {
  const first = await paired("130005");
  const second = await connect("130006", first.key);
  let ready;
  const hold = new Promise((resolve) => (ready = resolve));
  const start = now();
  await new Promise((preparing) => {
    authorize = async () => {
      preparing();
      await hold;
      return Response.json({ access_token: "google" });
    };
    request(first, start + 180 * minute);
  });
  request(first, start + 20 * minute, "k2");
  request(second, start + 240 * minute);
  await waitForCommands(first, 3);
  ready();
  await waitForPush(1);
  // The earliest deadline sets the pace until it passes.
  await runUntil(first, start + 25 * minute);
  assert.deepEqual(
    seconds(start),
    [0, 30, 90, 210, 510, 810, 900, 960, 1020, 1080, 1140, 1170, 2070],
  );
});

test("a new request wakes the phone at once and restarts the intervals", async () => {
  const client = await paired("130007");
  const start = now();
  request(client, start + 24 * 60 * minute);
  await waitForPush(1);
  await runUntil(client, start + 20 * minute);
  await skip(client.key, start + 30 * minute - now());
  request(client, start + 24 * 60 * minute, "k2");
  await waitForPush(7);
  await runUntil(client, start + 33 * minute);
  assert.deepEqual(
    seconds(start),
    [0, 30, 90, 210, 510, 1410, 1800, 1830, 1890, 2010],
  );
});

function acknowledge(client, { request_id, alarm_id }, failed) {
  return phone(client.key, "ack", {
    request_id,
    alarm_id,
    sequence: 1,
    ...(failed
      ? { status: "failed", code: "exact_alarm_access_required" }
      : {
          status: "applied",
          revision: 1,
          applied_at: new Date(now()).toISOString(),
        }),
  });
}

test("wake-ups stop once the phone has answered every request", async () => {
  const client = await paired("130008");
  const start = now();
  const answers = [
    request(client, start + 20 * minute),
    request(client, start + 24 * 60 * minute, "k2"),
  ];
  const waiting = await waitForCommands(client, 2);
  waiting.sort((a, b) => a.deadline.localeCompare(b.deadline));
  await waitForPush(1);
  await acknowledge(client, waiting[0]);
  assert.equal(await skipToWake(client.key), true);
  // The confirmed request no longer brings its deadline forward.
  await runUntil(client, start + 20 * minute);
  // The second request may have arrived just after the first wake-up left.
  assert.deepEqual([...new Set(seconds(start))], [0, 30, 90, 210, 510, 1410]);
  await acknowledge(client, waiting[1], true);
  assert.equal(await skipToWake(client.key), false);
  assert.deepEqual(
    (await Promise.all(answers)).map(({ status }) => status),
    ["confirmed", "failed"],
  );
});

test("a restarted Worker sends the next saved wake-up on time without being contacted", async () => {
  const client = await paired("130009");
  const start = now();
  request(client, start + 24 * 60 * minute);
  await waitForPush(1);
  await runUntil(client, start + 3 * minute);
  await skip(client.key, start + 8.5 * minute - 3000 - now());
  await restart();
  await waitForPush(5);
  await runUntil(client, start + 10 * minute);
  assert.deepEqual(seconds(start), [0, 30, 90, 210, 510, 1410]);
});

const quota = (headers) => () =>
  Response.json(
    { error: { code: 429, status: "RESOURCE_EXHAUSTED" } },
    { status: 429, headers },
  );

test("no wake-up is sent before the provider allows it, even for a new request", async () => {
  const client = await paired("130010");
  const start = now();
  answer = quota({ "retry-after": "240" });
  request(client, start + 24 * 60 * minute);
  await waitForPush(1);
  await skipToWake(client.key);
  await waitForPush(2);
  assert.deepEqual(seconds(start), [0, 240]);

  answer = () => Response.json({});
  await skip(client.key, minute);
  request(client, start + 24 * 60 * minute, "k2");
  await waitForCommands(client, 2);
  await restart();
  await skipToWake(client.key);
  await waitForPush(3);
  await runUntil(client, start + 9 * minute);
  assert.deepEqual(seconds(start), [0, 240, 480, 510, 570]);
});

test("a quota error without a wait time holds wake-ups for a minute, even near a deadline", async () => {
  const client = await paired("130011");
  const start = now();
  answer = quota();
  request(client, start + 3 * minute);
  await waitForPush(1);
  await runUntil(client, start + 10 * minute);
  assert.deepEqual(seconds(start), [0, 60, 120]);
});

test("a provider can give the wait as a date, and from its sign-in service", async () => {
  const client = await paired("130012");
  const start = now();
  let attempts = 0;
  authorize = () => {
    if (attempts++) return Response.json({ access_token: "google" });
    const date = new Date(start + 10 * minute).toUTCString();
    return new Response(null, {
      status: 503,
      headers: { "retry-after": date },
    });
  };
  request(client, start + 24 * 60 * minute);
  await waitForCommands(client, 1);
  while (!attempts) await new Promise((resolve) => setTimeout(resolve, 10));
  await skipToWake(client.key);
  await waitForPush(1);
  assert.deepEqual(seconds(start), [600]);
});

test("failed sends keep to the agreed intervals", async () => {
  const client = await paired("130013");
  const start = now();
  answer = (count) => {
    if (count === 1) throw new Error("Network down");
    return new Response(null, { status: count === 2 ? 500 : 401 });
  };
  request(client, start + 24 * 60 * minute);
  await waitForPush(1);
  await runUntil(client, start + 3 * minute);
  assert.deepEqual(seconds(start), [0, 30, 90, 210]);
});

test("a token Google no longer accepts is dropped until the phone registers again", async () => {
  const client = await paired("130014");
  const start = now();
  answer = () =>
    Response.json(
      {
        error: {
          code: 404,
          status: "NOT_FOUND",
          details: [
            {
              "@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError",
              errorCode: "UNREGISTERED",
            },
          ],
        },
      },
      { status: 404 },
    );
  request(client, start + 24 * 60 * minute);
  await waitForPush(1);
  assert.equal(await skipToWake(client.key), false);
  // The request itself is still waiting for the phone's next contact.
  assert.equal((await commands(client)).length, 1);
  answer = () => Response.json({});
  await skip(client.key, 10 * minute);
  await phone(client.key, "register", { token: "replacement" });
  await runUntil(client, start + 11 * minute);
  assert.deepEqual(seconds(start), [0, 630, 690]);
});
