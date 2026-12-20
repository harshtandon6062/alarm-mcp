# Stay small on the server and delete what can no longer be used

Harsh decided these on 20 December 2026, after the Cloudflare free-tier review (#152) and the open retention questions (#19, #24, #95, #132). They supersede earlier recommendations where they differ. Deferred work is listed in the [roadmap](../roadmap.md), apart from current release requirements.

## Server and infrastructure

- **Access tokens stay at one hour.** #152 estimates that the mixed population fits about 190 daily users on the free plan once PR #150 lands, and the token lifetime does not change that much. Revocation stays immediate because every MCP call and renewal checks the phone's revoked list.
- **OAuth storage stays in Workers KV** (ADR 0002). Moving it into Durable Objects waits until real usage needs it.
- **The Worker stays on Cloudflare's free plan** until real usage needs more. The existing database optimizations come first: cleanup only when something is due, one Durable Object request per Worker call and no duplicate phone fetch after a delivery (#152, roadmap).
- **Staging and production get separate Cloudflare accounts at release,** because free-plan quotas are per account. No account is created and nothing is deployed without Harsh's approval. The existing `agent-alarm` Worker stays staging, and production gets a fresh Worker whose address Harsh chooses.

## Retention

- **Visible request history stays seven days.** `list_alarms` with a `request_id` answers from a request's minimal outcome until seven days after it settled, or seven days after its deadline if it never settled (#19). Recent on the phone also stays seven days.
- **Duplicate protection is kept separately** for as long as a replay could still do something. An idempotency key guards until its request's deadline, and `creation_replays` keeps a creation's key and digest until its original time even after an edit moved the alarm earlier (#24). Neither depends on the seven-day lookup.
- **Automatic offline cleanup from #24 stays.** It must not regress.
- **#17 and #19 defaults are confirmed** (Harsh, 20 December). From #17: a pending edit that moves the time later must still reach the phone before the original time; a cancel drops only the same assistant's unsent edits; edits to an alarm already on the phone are not combined. From #19: only the phone's word proves non-delivery; the "Alarm not set" notice is only for new alarms; an outcome stays readable until the alarm's time when that is more than seven days away; the phone keeps its own answer records, until the three-stage cleanup below is built. The fifth #19 default, "history cleanup on next contact", is described precisely in the next section.

### What "history cleanup on next contact" means today

#19 first ran the Worker's cleanup (`Commands.housekeep()` in `worker/src/commands.js`) only when an assistant or the phone contacted the installation, so an idle installation kept its history until the next contact. #24 (dc0cd4d) kept that and added a timer: `cleanupAt()` computes the next time anything is due and the Durable Object's own alarm runs `housekeep()` then, without any contact and without sending a push. This is the automatic offline cleanup Harsh preserved. On contact and on that timer the same pass:

- trims a request's details at its deadline, keeping only the creation's time (and whether it had an external reference) or an edit's confirmed new time;
- deletes a creation's, edit's or cancellation's row with its minimal outcome seven days after it settled, or after its deadline if it never settled, carrying each alarm's last sequence into `sequences` first;
- deletes the matching rows in `ended`, `offered` and `targets`;
- deletes `creation_replays` rows once their replay window ends;
- deletes approvals the browser never finished (`pending_grants`) when their pairing code expires, and forgets the phone's list if nothing else keeps it paired (#110).

The assistant outcome records from #29 have their own end times, which the same timer also covers.

One record is still cleaned only when that pass happens to run for another reason: the `listed` table (#115, group E), which holds only alarm IDs that the phone's latest list left out. Its rows are due seven days after the alarm left the list, but `cleanupAt()` does not include that time, so an idle installation keeps those IDs until its next contact or its next scheduled cleanup. Nothing else on the Worker waits for contact. The phone's own answer records (receipts, update and cancellation answers) are not pruned at all yet (#132).

### Abandoned installations (#95)

Approved and built for the current release candidate: the Worker deletes an installation's data automatically 90 days after the phone last made authenticated contact. Assistant activity alone, including token renewals, does not extend the 90 days. The design must:

- let a phone that comes back after deletion reconnect safely, by pairing again, without any old grant or request coming back to life;
- never revive an expired command;
- leave alarms already scheduled on the phone untouched;
- keep whatever minimal revocation and duplicate-protection records are still needed until they too can no longer matter.

Harsh put it in the current release candidate on 20 December. As built (`Commands.lapse()` and `abandon()` in `worker/src/commands.js`):

- **Contact.** Only the phone's own routes, called with its installation key, count: fetch, time, ack, register, sync, allow, revoke and approvals. MCP calls and token renewals never do. The Worker saves the time at most once a day to keep writes down, so deletion comes within a day after the 90 days end, never before.
- **Deletion.** The Durable Object's own timer runs at that time, with no contact and no push, and so does any call that reaches the installation after it. It deletes the whole SQLite database with `deleteAll()`: saved list, push token, pairing epoch, requests, outcomes, idempotency keys, replay guards, sequences and the alarm. Nothing waiting can be fetched again, so no expired command can come back.
- **What stays.** Only the IDs of the installation's grants (connected, waiting or disconnected), each until 90 days after the deletion, the refresh token lifetime. A token renewed just before the deletion could otherwise renew until then. Every MCP call and renewal checks this list, so those grants get 401 and `invalid_grant`, and a refused renewal also removes the stored OAuth grant. When the last ID goes, the timer deletes the database again and nothing remains. Duplicate protection needs nothing more, because no grant of the forgotten installation can call again.
- **Coming back.** A phone that returns gets 401 on its paired routes and `ended` for its saved approvals, as after the last disconnection (#21), and pairs again with a new code and a new grant. The new grant sees nothing old. The phone's own alarms and Recent are never touched by the Worker.
- **Installations from before this change** have no saved contact. The first call that reaches one after the change, from the phone, an assistant or the timer, starts its 90 days. This matters only for the staging Worker; production starts fresh.

`worker/test/abandoned.test.js` covers each point. The privacy policy draft states the limit; the Play Data safety answers record it.

### Android answer records (#132)

Approved: the phone's creation receipts, update answers and cancellation answers are cleaned in three stages, never by age alone.

1. Keep the full answer while the Worker may still need it: until it is delivered and no confirmation or reconciliation is pending.
2. Then keep only what stops a duplicate, where that is safe: enough to refuse a late copy of the same request.
3. Delete it once replay and recovery are both impossible, for example once the request's time has passed so no copy could schedule anything and the Worker can no longer ask about it.

The exact conditions for each stage must be established and tested before anything is deleted. Not built yet; see the [roadmap](../roadmap.md).
