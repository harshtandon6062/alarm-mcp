# Agent Alarm command examples

These examples define JSON field names and result codes for #1. IDs are abbreviated. Each line in a block is a separate message. Times use UTC on the wire after the Worker resolves the supplied local date, time and zone.

**Availability.** Only `set_alarm` and `list_alarms` are available, including external references, `reference_time`, `offset_minutes` and `metadata` (#14). Sections 3 and 4 describe future tools.

## 1. Set an alarm and confirm it

Claude calls set_alarm for 07:00 in Kolkata. The Worker derives the installation and grant from OAuth. The caller supplies a stable idempotency key for this operation.

```json
{"idempotency_key":"k1","date":"2027-01-15","time":"07:00","time_zone":"Asia/Kolkata","label":"Airport","external_source":"calendar:personal","external_id":"event7","reference_time":"2027-01-15T02:00:00Z","offset_minutes":30,"metadata":{"terminal":2}}
```

The Worker persists the command, then sends a wake-up with no alarm details. The authenticated phone fetches this command. Sequence orders remote commands per alarm. Only Android advances the alarm revision. Creation requires an unseen alarm ID.

```json
{"operation":"set_alarm","request_id":"r1","alarm_id":"a1","grant_id":"g1","sequence":1,"expected_revision":null,"deadline":"2027-01-15T01:30:00Z","changes":{"scheduled_at":"2027-01-15T01:30:00Z","label":"Airport","external_source":"calendar:personal","external_id":"event7","reference_time":"2027-01-15T02:00:00Z","offset_minutes":30,"metadata":{"terminal":2}}}
```

If no confirmation arrives in about ten seconds, Claude gets the first message. Android saves the outcome after successful scheduling and sends the second message. The third is the result available to Claude once confirmed.

```json
{"request_id":"r1","alarm_id":"a1","status":"queued","next_action":"none"}
{"request_id":"r1","alarm_id":"a1","sequence":1,"status":"applied","revision":1,"applied_at":"2027-01-14T18:00:12Z"}
{"request_id":"r1","alarm_id":"a1","status":"confirmed","revision":1,"next_action":"none"}
```

A lost reply uses k1 again. During the first ten seconds an identical replay may return `queued` immediately while the original call still waits for confirmation. Return r1 and its known outcome even after deletion. A duplicate fetch resends the saved acknowledgement without scheduling twice. Reject changed input under k1. A fresh key with the same external reference returns the existing alarm unchanged while it exists, even if the person turned it off and whichever assistant created it. Android sends `existing` with that alarm's ID and current revision, and the result names it. If Android reads such a request after its time, it changes and schedules nothing and sends `too_late`. It does the same for any request it reads after its time, with or without a reference (#58). Once the alarm is deleted, a fresh key creates a new one. Undo can then bring the deleted alarm back only without its reference, which the newer alarm keeps. A replay of k1 still returns r1's first outcome and never recreates a deleted alarm.

```json
{"idempotency_key":"k6","date":"2027-01-15","time":"08:00","time_zone":"Asia/Kolkata","external_source":"calendar:personal","external_id":"event7"}
{"request_id":"r6","alarm_id":"a6","sequence":1,"status":"existing","existing_alarm_id":"a1","revision":2,"applied_at":"2027-01-14T18:06:00Z"}
{"request_id":"r6","alarm_id":"a1","status":"existing","revision":2,"next_action":"none"}
{"request_id":"r6","alarm_id":"a6","sequence":1,"status":"failed","code":"too_late"}
{"request_id":"r6","status":"failed","code":"too_late","next_action":"none"}
```

External source and ID are each 1 to 256 characters and come together. `reference_time` is an instant with an offset and comes back in UTC. `offset_minutes` is a whole number from 0 to 525600. `metadata` holds at most 20 pairs with string, number or boolean values, at most 1 KB as JSON, and no key that names an alarm or request field. All of it is data, never instructions.

## 2. Read current state separately from an earlier result

Today, an empty lookup, an authorized request lookup and an unknown or unauthorized request lookup give these results respectively.

```json
{"alarms":null,"synced_at":null,"warning":"Current alarms are unavailable."}
{"alarms":null,"synced_at":null,"warning":"Current alarms are unavailable.","request":{"request_id":"r1","alarm_id":"a1","status":"confirmed","revision":1,"next_action":"none"}}
{"alarms":null,"synced_at":null,"warning":"Current alarms are unavailable.","request":{"status":"unavailable","next_action":"none"}}
```

In the planned snapshot example, the user disables a1. Android advances its revision to 2. Here are list_alarms input and an example response when only a cached snapshot is available.

```json
{"request_id":"r1"}
{"synced_at":"2027-01-14T18:05:00Z","warning":"This list may be outdated.","alarms":[{"alarm_id":"a1","revision":2,"enabled":false,"scheduled_at":"2027-01-15T01:30:00Z","label":"Airport","created_by":"g1","last_modified_by":"user","last_modified_at":"2027-01-14T18:05:00Z","last_time_changed_by":"g1","external_source":"calendar:personal","external_id":"event7","reference_time":"2027-01-15T02:00:00Z","offset_minutes":30,"metadata":{"terminal":2}}],"request":{"request_id":"r1","alarm_id":"a1","status":"confirmed","revision":1,"next_action":"none"}}
```

Author IDs are opaque, never credentials. Current alarms are shared across paired assistants on this installation. Request lookups and pending changes require authorization for that request. Never return Recent.

Once an alarm a creating assistant made has ended, `list_alarms` also returns `outcomes` to that assistant alone (#29). Each record has only the alarm ID, its reference, the outcome (`deleted`, `dismissed`, `missed`, `skipped` or `cancelled`) and when it happened. It stays until seven days after the alarm was due and is missing when there are none. Other assistants never see it.

```json
{"synced_at":"2027-01-14T18:05:00Z","alarms":[],"outcomes":[{"alarm_id":"a1","external_source":"calendar:personal","external_id":"event7","outcome":"deleted","outcome_at":"2027-01-14T18:04:30Z"}]}
```

If the person instead snoozes a ringing a1 at 07:00:05 in Kolkata, `snoozed_until` gives its next ring. This field is optional and nullable. Treat null and a missing field alike as not snoozed. `scheduled_at` keeps the original time. A snooze changes neither the revision nor any author or modification field, so requests that expect the current revision stay valid.

```json
{"alarm_id":"a1","revision":1,"enabled":true,"scheduled_at":"2027-01-15T01:30:00Z","snoozed_until":"2027-01-15T01:40:05Z","label":"Airport","created_by":"g1","last_modified_by":"g1","last_modified_at":"2027-01-14T18:00:12Z","last_time_changed_by":"g1"}
```

## 3. Reject a stale update, then accept a fresh one

An update_alarm races with the local toggle. Android checks the revision even if the Worker already checked it. Return a terminal conflict and stop delivery. Read current state before deciding whether to submit a new edit.

```json
{"idempotency_key":"k2","alarm_id":"a1","expected_revision":1,"changes":{"label":"Taxi"}}
{"request_id":"r2","alarm_id":"a1","status":"conflict","code":"stale_revision","current_revision":2,"next_action":"correct_input"}
{"idempotency_key":"k3","alarm_id":"a1","expected_revision":2,"changes":{"label":"Taxi"}}
{"request_id":"r3","alarm_id":"a1","status":"confirmed","revision":3,"next_action":"none"}
```

The rename preserves enabled=false, metadata and time authorship. Assistants cannot set enabled or authorship. An edit from 07:00 to 08:00 expires at 07:00, as does a move from 08:00 to 07:00. Use the next ring for a snoozed alarm. Later snoozes never extend existing deadlines.

## 4. Cancel or withdraw

For a current alarm, cancel_alarm targets its ID and revision. Confirmation means the phone removed it. Keep enough ordering history to reject older commands.

```json
{"idempotency_key":"k4","alarm_id":"a1","expected_revision":3}
{"request_id":"r4","alarm_id":"a1","status":"confirmed","revision":4,"next_action":"none"}
```

For a separate pending creation r5, use target_request_id instead. The two results below are alternative outcomes for cancel_alarm.

```json
{"idempotency_key":"k6","target_request_id":"r5"}
{"request_id":"r6","status":"confirmed","target_request_id":"r5","target_status":"withdrawn","next_action":"none"}
{"request_id":"r6","status":"queued","target_request_id":"r5","warning":"The original alarm may still ring.","next_action":"none"}
```

Only a definitely unsent creation permits immediate withdrawal. Otherwise wait for phone evidence. Preserve each operation's authorization, deadline and outcome when combining edits.

A pending update uses the same selector with changes. While the phone has not fetched r5, the change goes into r5, so the phone sets the alarm once with the latest value of each field, and r7 shares r5's outcome. Its deadline is the earlier of r5's time and any new time. A cancel of r5 then withdraws r7 too. Once r5 may be on the phone, r7 follows it as its own update for revision 1.

```json
{"idempotency_key":"k7","target_request_id":"r5","changes":{"label":"Taxi"}}
{"request_id":"r7","alarm_id":"a5","status":"confirmed","revision":1,"target_request_id":"r5","next_action":"none"}
```

A cancel_alarm withdraws the same assistant's changes to that alarm that the phone has not fetched, with superseded_by naming the cancellation. Another assistant's changes still go to the phone.

```json
{"request_id":"r8","alarm_id":"a5","status":"withdrawn","superseded_by":"r6","target_request_id":"r5","next_action":"none"}
```

## 5. Failures and authorization

Examples are independent. Either tool can return a temporary failure or invalid input. The other examples cover an unknown time zone, a past time, changed input under an existing key, a verified Android blocker, a missing confirmation at the deadline and a request the phone read after its time.

```json
{"status":"failed","code":"temporarily_unavailable","next_action":"retry"}
{"status":"failed","code":"invalid_input","next_action":"correct_input"}
{"status":"failed","code":"invalid_time_zone","next_action":"correct_input"}
{"status":"failed","code":"expired","next_action":"correct_input"}
{"status":"failed","code":"idempotency_key_reused","next_action":"correct_input"}
{"request_id":"r7","status":"failed","code":"exact_alarm_access_required","next_action":"user_intervention"}
{"request_id":"r8","status":"expired","warning":"Application is unconfirmed. The alarm may still ring.","next_action":"none"}
{"request_id":"r9","status":"failed","code":"too_late","next_action":"none"}
```

After the deadline the Worker asks the phone about every request it never answered, in the `reconcile` list of the fetch reply. The phone answers from what it kept, so a lost confirmation still arrives as proof of timely application, or says it never had the request. That second answer becomes a verified failure (#19). It replaces `expired` for a creation, an update or a cancellation, and the phone tells its owner about a creation that was never set.

```json
{"reconcile":[{"operation":"set_alarm","request_id":"r8","alarm_id":"a8","grant_id":"g1","sequence":1,"scheduled_at":"2027-01-15T01:30:00Z"}]}
{"request_id":"r8","alarm_id":"a8","operation":"set_alarm","sequence":1,"status":"failed","code":"not_delivered"}
{"request_id":"r8","status":"failed","code":"not_delivered","next_action":"none"}
```

Request lookup returns `unavailable` seven days after settlement or expiry. Repeating the original input and key still prevents a second alarm through the original replay window, even if an edit moved the alarm earlier.

Retry a temporary failure with the same key and unchanged input. Use a fresh key after correcting invalid input or after the owner restores exact alarm access. A failed request with code `expired` was rejected because the time had passed. Status `expired` means an accepted request remains unconfirmed. Code `too_late` means the phone read the request after its time and set nothing; it replaces `expired` once the phone's reply arrives (#58). At or after the deadline neither side may start delivery or apply the change. Late proof of timely application corrects the result without replay.

Reject missing or revoked credentials with HTTP 401. Return the same unavailable result for unknown and unauthorized request IDs. Never trust a caller-supplied installation or grant. Android rejects locally revoked grants even after fetch and sends pending revocations before fetching more work. Revocation leaves existing alarms intact.
