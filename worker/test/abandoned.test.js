// Abandoned installations (#95, ADR 0011). A lost, reset or uninstalled phone
// never disconnects its assistants, so the Worker forgets the installation 90
// days after the phone's last authenticated contact. Assistant activity alone
// does not count as contact. A phone that comes back pairs again from nothing.
import { test, after } from "node:test";
import assert from "node:assert/strict";

process.env.WORKER_ENTRY = "test/worker.js";
const {
  connect,
  dispose,
  elapse,
  forgetContact,
  form,
  ids,
  kept,
  nothingKept,
  phone,
  resource,
  rpc,
  secret,
  share,
  storedGrants,
} = await import("./client.js");

after(dispose);

const day = 24 * 60 * 60_000;
const airport = {
  alarm_id: "a1",
  revision: 2,
  enabled: true,
  scheduled_at: "2099-01-15T01:30:00Z",
  label: "Airport",
  created_by: "user",
  last_modified_by: "user",
  last_modified_at: "2026-12-14T18:05:00Z",
  last_time_changed_by: "user",
};
const call = async (client, name, args) =>
  (await rpc(client.access_token, "tools/call", { name, arguments: args }))
    .structuredContent;
const list = (client, args = {}) => call(client, "list_alarms", args);
const renew = (client) =>
  form("/token", {
    grant_type: "refresh_token",
    refresh_token: client.refresh_token,
    client_id: client.client_id,
    resource,
  });
// The assistant renews its token, as Claude does before a call.
async function renewed(client) {
  const renewal = await renew(client);
  assert.equal(renewal.status, 200, "the assistant can still renew");
  return { ...client, ...(await renewal.json()) };
}
async function refusedRenewal(client) {
  const renewal = await renew(client);
  assert.equal(renewal.status, 400);
  assert.equal((await renewal.json()).error, "invalid_grant");
}
const approvals = async (key, grant_ids) =>
  (await (await phone(key, "approvals", { grant_ids })).json()).approvals;

test("90 days after the phone's last contact the Worker forgets the installation, with no contact needed", async () => {
  const key = secret();
  let client = await connect(key);
  assert.equal(
    (await share(client, { version: 1, alarms: [airport] })).status,
    200,
  );
  await elapse(key, 89 * day);
  client = await renewed(client);
  assert.deepEqual((await list(client)).alarms, [airport]);
  await elapse(key, 3 * day);
  // Read through the test entry only, so nothing contacts the installation.
  const { saved, requests, updates, cancels } = await kept(key);
  assert.deepEqual(
    { saved, requests, updates, cancels },
    { saved: [], requests: [], updates: [], cancels: [] },
  );
  assert.equal((await phone(key, "fetch")).status, 401);
});

test("assistant activity alone does not extend the 90 days", async () => {
  const key = secret();
  let client = await connect(key);
  for (let month = 0; month < 3; month++) {
    await elapse(key, 30 * day);
    client = await renewed(client);
    assert.equal((await list(client)).alarms, null);
  }
  // Day 92: the assistant renewed and called on day 90, the phone never answered.
  await elapse(key, 2 * day);
  await refusedRenewal(client);
  assert.deepEqual(await approvals(key, [ids(client).grant_id]), {
    [ids(client).grant_id]: "ended",
  });
});

test("each contact from the phone starts the 90 days again", async () => {
  const key = secret();
  let client = await connect(key);
  await elapse(key, 60 * day);
  client = await renewed(client);
  assert.equal((await phone(key, "fetch")).status, 200);
  await elapse(key, 60 * day);
  // 120 days since pairing, 60 since the phone's last contact.
  client = await renewed(client);
  assert.equal((await list(client)).alarms, null);
  assert.equal((await phone(key, "fetch")).status, 200);
  await elapse(key, 89 * day);
  client = await renewed(client);
  await elapse(key, 3 * day);
  await refusedRenewal(client);
  assert.equal((await phone(key, "fetch")).status, 401);
});

test("a phone that comes back pairs again from nothing, and no old grant or request comes back", async () => {
  const key = secret();
  const old = await connect(key);
  const created = await call(old, "set_alarm", {
    idempotency_key: "k1",
    date: "2099-01-15",
    time: "07:00",
    time_zone: "Asia/Kolkata",
    label: "Airport",
  });
  // The phone never fetched it, and its deadline is decades away.
  assert.equal(created.status, "queued");
  await elapse(key, 92 * day);
  // Until it pairs again the phone is told it is not paired.
  assert.equal((await phone(key, "fetch")).status, 401);
  assert.equal((await phone(key, "register", { token: "device" })).status, 401);
  assert.deepEqual(await approvals(key, [ids(old).grant_id]), {
    [ids(old).grant_id]: "ended",
  });
  const fresh = await connect(key);
  const fetched = await (await phone(key, "fetch")).json();
  assert.deepEqual(fetched.commands, []);
  assert.equal(fetched.reconcile, undefined);
  assert.equal(
    (await list(fresh, { request_id: created.request_id })).request.status,
    "unavailable",
  );
  assert.deepEqual(await list(fresh), {
    alarms: null,
    synced_at: null,
    warning: "Current alarms are unavailable.",
  });
  await refusedRenewal(old);
  // The old grant can never be approved again.
  assert.deepEqual(await approvals(key, [ids(old).grant_id]), {
    [ids(old).grant_id]: "ended",
  });
});

test("what refuses old assistants is kept until their tokens can no longer renew, then nothing remains", async () => {
  const key = secret();
  let client = await connect(key);
  assert.equal((await phone(key, "register", { token: "device" })).status, 200);
  await elapse(key, 89 * day);
  // Renewed just before the deletion, so without it this token could renew
  // until day 179.
  client = await renewed(client);
  await elapse(key, 3 * day);
  assert.equal(await nothingKept(key), false);
  await refusedRenewal(client);
  assert.equal(await storedGrants(ids(client).installation_id), 0);
  await elapse(key, 91 * day);
  assert.equal(await nothingKept(key), true);
});

test("an installation from before this change gets 90 days from its next use", async () => {
  const key = secret();
  let client = await connect(key);
  assert.equal(
    (await share(client, { version: 1, alarms: [airport] })).status,
    200,
  );
  await forgetContact(key);
  await elapse(key, 60 * day);
  // Unknown until now, so nothing was deleted.
  client = await renewed(client);
  assert.deepEqual((await list(client)).alarms, [airport]);
  await elapse(key, 92 * day);
  assert.deepEqual((await kept(key)).saved, []);
});
