// Approvals whose browser step never finishes (#110), and what a disconnected
// assistant leaves behind while another stays paired (#117).
import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/worker.js";
const {
  connect,
  pending,
  exchange,
  phone,
  share,
  rpc,
  initialize,
  kept,
  skip,
  secret,
  dispose,
} = await import("./client.js");
after(dispose);

// The phone's code and the browser step it allows both end five minutes after
// the code was made.
const CODE_LIFETIME = 5 * 60_000;

const call = async (client, name, input) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: input }))
    .structuredContent;
const grantOf = async (client) =>
  (await initialize(client.access_token))._meta.grant_id;
const approvals = (key, grant_ids) => phone(key, "approvals", { grant_ids });
const states = async (key, grant_ids) => {
  const reply = await approvals(key, grant_ids);
  assert.equal(reply.status, 200);
  return (await reply.json()).approvals;
};
// Saved values the Worker holds only while an assistant can read the phone (#21).
const PAIRED_ONLY = ["fcm", "pairing_epoch", "snapshot", "wake"];
const pairedValues = async (key) =>
  (await kept(key)).saved.filter((name) => PAIRED_ONLY.includes(name));
// Cleanup runs on the Worker's own timer, so give it a moment after the clock moves.
async function eventually(check) {
  let last;
  for (let i = 0; i < 100; i++) {
    last = await check();
    if (last === true) return;
    await new Promise((resolve) => setTimeout(resolve, 20));
  }
  assert.fail(`Still ${JSON.stringify(last)}`);
}

const manual = {
  alarm_id: "m1",
  revision: 1,
  enabled: true,
  scheduled_at: "2099-01-20T01:30:00Z",
  label: "Gym",
  created_by: "user",
  last_modified_by: "user",
  last_modified_at: "2026-12-20T08:00:00Z",
  last_time_changed_by: "user",
};

test("an approval whose browser step never finishes expires and leaves nothing behind", async () => {
  const request = await pending("270001");
  const { key, request_id } = request;
  assert.equal((await request.decide("allow")).status, 200);
  // The phone may register and share its list before the browser finishes.
  assert.equal(
    (await phone(key, "register", { token: "device-270001" })).status,
    200,
  );
  assert.equal(
    (await share(request, { version: 1, alarms: [manual] })).status,
    200,
  );
  assert.deepEqual(await states(key, [request_id]), {
    [request_id]: "pending",
  });

  await skip(key, CODE_LIFETIME + 1000);

  await eventually(async () => {
    const left = await pairedValues(key);
    return left.length === 0 || left;
  });
  assert.equal((await phone(key, "fetch")).status, 401);
  assert.equal(
    (await phone(key, "register", { token: "device-270001" })).status,
    401,
  );
  assert.equal((await request.finish()).status, 400);
  assert.deepEqual(await states(key, [request_id]), { [request_id]: "ended" });
});

test("disconnecting the last connected assistant drops the phone's list even after an unfinished approval", async () => {
  const key = secret();
  const abandoned = await pending("270002", key);
  assert.equal((await abandoned.decide("allow")).status, 200);
  // The person generates another code before returning to the first browser.
  const working = await connect("270003", key);
  assert.equal((await abandoned.finish()).status, 400);
  assert.equal(
    (await phone(key, "register", { token: "device-270003" })).status,
    200,
  );
  assert.equal(
    (await share(working, { version: 1, alarms: [manual] })).status,
    200,
  );
  const grant = await grantOf(working);
  assert.deepEqual(await states(key, [abandoned.request_id, grant]), {
    [abandoned.request_id]: "ended",
    [grant]: "connected",
  });

  assert.equal((await phone(key, "revoke", { grant_id: grant })).status, 200);

  assert.deepEqual(await pairedValues(key), []);
  assert.equal((await phone(key, "fetch")).status, 401);
  assert.deepEqual(await states(key, [abandoned.request_id, grant]), {
    [abandoned.request_id]: "ended",
    [grant]: "ended",
  });
});

test("the phone hears whether each approval is connected, still waiting for the browser, or gone", async () => {
  const request = await pending("270004");
  const { key, request_id } = request;
  const unknown = crypto.randomUUID();
  assert.deepEqual(await states(key, [request_id, unknown]), {
    [request_id]: "pending",
    [unknown]: "ended",
  });
  assert.equal((await request.decide("allow")).status, 200);
  assert.deepEqual(await states(key, [request_id]), {
    [request_id]: "pending",
  });
  await exchange(request);
  assert.deepEqual(await states(key, [request_id]), {
    [request_id]: "connected",
  });

  const cancelled = await pending("270005");
  assert.equal((await cancelled.decide("cancel")).status, 200);
  assert.deepEqual(await states(cancelled.key, [cancelled.request_id]), {
    [cancelled.request_id]: "ended",
  });

  for (const bad of [undefined, "id", ["not-a-grant"], Array(51).fill(unknown)])
    assert.equal((await approvals(key, bad)).status, 400);
});

test("disconnecting one of two assistants removes its unsent request details at once and keeps the other's", async () => {
  const key = secret();
  const leaving = await connect("270006", key);
  const staying = await connect("270007", key);
  assert.equal(
    (await share(staying, { version: 1, alarms: [manual] })).status,
    200,
  );
  const created = await call(leaving, "set_alarm", {
    idempotency_key: "leaving-set",
    date: "2099-01-10",
    time: "09:00",
    time_zone: "Asia/Kolkata",
    label: "Dentist",
    external_source: "calendar:personal",
    external_id: "dentist-10",
    reference_time: "2099-01-10T09:30:00+05:30",
    offset_minutes: 30,
    metadata: { note: "Bring the X-ray" },
  });
  assert.equal(created.status, "queued");
  const changed = await call(leaving, "update_alarm", {
    idempotency_key: "leaving-update",
    alarm_id: manual.alarm_id,
    expected_revision: 1,
    changes: { label: "Gym with Sam", metadata: { note: "Locker 12" } },
  });
  assert.equal(changed.status, "queued");
  const other = await call(staying, "set_alarm", {
    idempotency_key: "staying-set",
    date: "2099-01-11",
    time: "08:00",
    time_zone: "Asia/Kolkata",
    label: "Station",
  });
  assert.equal(other.status, "queued");

  const grant_id = await grantOf(leaving);
  assert.equal((await phone(key, "revoke", { grant_id })).status, 200);

  const after = await kept(key);
  const row = (table, request_id) =>
    after[table].find((stored) => stored.request_id === request_id);
  assert.deepEqual(row("requests", created.request_id), {
    request_id: created.request_id,
    payload: null,
    key: null,
    digest: null,
  });
  assert.deepEqual(row("updates", changed.request_id), {
    request_id: changed.request_id,
    payload: null,
    key: null,
    digest: null,
  });
  const staysWith = row("requests", other.request_id);
  assert.equal(JSON.parse(staysWith.payload).label, "Station");
  assert.equal(staysWith.key, "staying-set");
  assert.equal(staysWith.digest, "kept");
  // The other assistant still reads the phone's list.
  assert.ok(after.saved.includes("snapshot"));
  assert.equal(
    (await call(staying, "list_alarms", { request_id: other.request_id }))
      .request.status,
    "queued",
  );
});
