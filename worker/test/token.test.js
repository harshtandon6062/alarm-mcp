// How the Worker signs in to Google before it wakes a phone (#113).
import { test, after, beforeEach } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/worker.js";
const { connect, rpc, phone, dispose, google, restart, send, skip } =
  await import("./client.js");

after(dispose);

const minute = 60000;
let signIns, sends, signIn, deliver;
beforeEach(() => {
  signIns = 0;
  sends = 0;
  // Google's token endpoint answers with the token's lifetime in seconds.
  // https://developers.google.com/identity/protocols/oauth2/service-account#httprest
  signIn = () => Response.json({ access_token: "google", expires_in: 3599 });
  deliver = () => Response.json({ name: "projects/fake/messages/1" });
  google.fetch = async (request) => {
    if (request.url === "https://oauth2.googleapis.com/token") {
      signIns++;
      return signIn();
    }
    sends++;
    return deliver(request);
  };
});

async function paired(code) {
  const client = await connect(code);
  await phone(client.key, "register", { token: "device-" + code });
  return client;
}
/** Sets an alarm and confirms it from the phone once its wake-up has gone out. */
async function setAndConfirm(client, key) {
  const before = sends;
  const result = rpc(client.access_token, "tools/call", {
    name: "set_alarm",
    arguments: {
      idempotency_key: key,
      date: "2099-01-15",
      time: "07:00",
      time_zone: "UTC",
    },
  });
  await waitForSends(before + 1);
  let commands = [];
  for (let i = 0; !commands.length; i++) {
    assert.ok(i < 300, "The request never reached the phone");
    await new Promise((resolve) => setTimeout(resolve, 10));
    ({ commands } = await (await phone(client.key, "fetch")).json());
  }
  for (const { request_id, alarm_id } of commands)
    await phone(client.key, "ack", {
      request_id,
      alarm_id,
      status: "applied",
      sequence: 1,
      revision: 1,
      applied_at: new Date().toISOString(),
    });
  return (await result).structuredContent;
}
async function waitForSends(count) {
  for (let i = 0; sends < count; i++) {
    assert.ok(i < 500, "No push");
    await new Promise((resolve) => setTimeout(resolve, 10));
  }
}

test("two wake-ups within the token's lifetime sign in to Google once", async () => {
  await restart();
  const client = await paired("150001");
  assert.equal((await setAndConfirm(client, "k1")).status, "confirmed");
  assert.equal((await setAndConfirm(client, "k2")).status, "confirmed");
  assert.equal(sends, 2);
  assert.equal(signIns, 1);
});

test("a token close to its expiry is replaced before the next wake-up", async () => {
  await restart();
  const client = await paired("150002");
  await setAndConfirm(client, "k1");
  await waitForSends(1);
  // Fifty-six minutes into a token that lasts an hour.
  await skip(client.key, 56 * minute);
  await setAndConfirm(client, "k2");
  await waitForSends(2);
  assert.equal(signIns, 2);
});

test("a token Google refuses is not used again", async () => {
  await restart();
  const client = await paired("150003");
  deliver = () =>
    sends === 1
      ? new Response(null, { status: 401 })
      : Response.json({ name: "projects/fake/messages/1" });
  await setAndConfirm(client, "k1");
  await setAndConfirm(client, "k2");
  await waitForSends(2);
  assert.equal(signIns, 2);
});

test("a slow sign-in leaves the send its own time", async () => {
  await restart();
  const client = await paired("150004");
  await send("/test/logs");
  const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  let delivered;
  const done = new Promise((resolve) => (delivered = resolve));
  signIn = async () => {
    await wait(3000);
    return Response.json({ access_token: "google", expires_in: 3599 });
  };
  deliver = async () => {
    await wait(6000);
    delivered();
    return Response.json({ name: "projects/fake/messages/1" });
  };
  rpc(client.access_token, "tools/call", {
    name: "set_alarm",
    arguments: {
      idempotency_key: "k1",
      date: "2099-01-15",
      time: "07:00",
      time_zone: "UTC",
    },
  }).catch(() => {});
  await done;
  await wait(500);
  const logs = await (await send("/test/logs")).json();
  assert.ok(
    logs.some(([line]) => line?.fcm_status === 200),
    "Google's answer to the send never arrived",
  );
});
