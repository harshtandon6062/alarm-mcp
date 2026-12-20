# Pair Claude with Agent Alarm

Run from this directory with Node 22.19 or later.

```sh
npm ci
npm test
npm run test:expiry
```

The last command includes a five-minute wall-clock check for unused, pending and approved codes. The tests use local workerd, SQLite and KV. They do not contact Claude. The MCP endpoint supports initialization (protocol versions 2025-03-26, 2025-06-18 and 2025-11-25; an unsupported request gets 2025-11-25), ping, set_alarm, list_alarms for current alarms and request lookup, update_alarm and cancel_alarm. The delivery tests use an ephemeral signing key and intercept both Google OAuth and FCM locally.

## Phone smoke test

Start `npm run dev -- --ip 127.0.0.1 --port 8787`. In a second shell in this directory, use JDK 17, Kotlin 2.2+ and a local copy of `org.json:json:20250517` pointed to by `JSON_JAR`. Android supplies org.json in the app.

```sh
kotlinc ../android/app/src/main/java/com/harshtandon/alarmmcp/pairing/PairingClient.kt \
  test/Phone.kt -classpath "$JSON_JAR" -d /tmp/alarm-pairing-test.jar
kotlin -classpath "/tmp/alarm-pairing-test.jar:$JSON_JAR" com.harshtandon.alarmmcp.pairing.PhoneKt
```

The smoke test creates a temporary installation, submits a generated code, reopens the phone client, approves Claude and reads the local redirect without following it. It exchanges the authorization code locally, checks that MCP initialization works before and after token renewal without naming the installation or grant, and checks that disconnecting the grant on the phone stops the renewed token. It never prints credentials.

## Integration with #2

Add `<uses-permission android:name="android.permission.INTERNET" />` under the manifest root. Show the following composable from the Connect assistant action and return to the alarm list on completion. Use the configured HTTPS Worker origin without a trailing slash. Pass the application’s private no-backup directory. The code uses the existing Compose, Material 3 and coroutine dependencies.

```kotlin
import com.harshtandon.alarmmcp.pairing.PairingScreen

PairingScreen(workerOrigin, applicationContext.noBackupFilesDir) {
  showPairing = false
}
```

Use the same origin for the Worker’s `ORIGIN` binding. The committed Wrangler settings target loopback and local KV only. A hosted connector needs a configured KV namespace, the SQLite Durable Object binding and a public HTTPS origin. No deployment is part of #3.

## Connection boundaries

- Each installation generates a random 256-bit bearer key per origin. The Worker derives the installation ID by hashing the key. Future phone endpoints must use the same derivation. The key survives app restarts and stays out of backups.
- The Worker picks six random decimal digits when the phone asks for a code, so `/phone/start` reveals nothing about codes other phones hold and the only way to guess one is through entry, which counts failures (#109). A SQLite Durable Object reserves the code for five minutes and claims it atomically. Regeneration frees the earlier code and invalidates any request made with it. Five incorrect suffix guesses for the same three-digit prefix lock matching waiting codes until regeneration or expiry. This can also affect another waiting phone with the same prefix. Code generation, authorization and entry each have a limit of 25 attempts per source per minute.
- The browser uses dynamic client registration, S256 PKCE and the [Claude connector callback](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp). The phone checks for a pending request on demand. Allow authorizes one browser completion. Cancel denies it. The browser must return to Claude to complete OAuth.
- The initial refresh lifetime is 90 days. Each successful refresh starts a new 90-day window. Ordinary tool calls with an existing access token leave it unchanged. This is a configurable default for the owner to revisit. Set `refreshTokenTTL` and `refreshTokenIdleTTL` together in `src/index.js`. Client registrations last twice that long (180 days) because the provider renews them on token exchange only in their second half. That leaves a full idle window before renewal becomes necessary.
- OAuth records live in Workers KV. MCP handlers receive verified `ctx.props.installation_id` and `ctx.props.grant_id`. Use these for authorization on every tool call. Initialization does not return them, because assistants do not need them (#112). The pairing code never authenticates a phone or MCP request.

## Remote scheduling

Call `set_alarm` with `idempotency_key`, `date` (YYYY-MM-DD), `time` (HH:mm), an IANA `time_zone` and an optional `label`. Ambiguous and nonexistent local times require correction. An assistant may tie the alarm to a commitment with `external_source` and `external_id`, and add `reference_time`, `offset_minutes` and up to 20 `metadata` pairs. A fresh key for a commitment that already has a current alarm gets status `existing` with that alarm, unchanged. The phone decides, because only it knows whether the alarm still exists. See [command examples](../docs/command-examples.md).

The Worker stores one request per grant and key in the installation's SQLite Durable Object. A high-priority FCM data message carries only a constant sync flag. The phone authenticates with its installation key to register a token, fetch pending commands and acknowledge scheduling. An FCM response cannot confirm an alarm. Without evidence the tool returns queued after about ten seconds. Use the original key for an identical replay. Disconnecting one assistant is described under [Disconnecting one assistant (#20)](#disconnecting-one-assistant-20).

### Live configuration

Use the same Firebase project for the Android registration and the sender. Enable the [FCM HTTP v1 API](https://firebase.google.com/docs/cloud-messaging/send/v1-api) and authorize a service account to send messages. Supply the service account JSON as a Worker secret named `FCM_SERVICE_ACCOUNT` outside the repository. The sender reads `project_id`, `client_email` and the PKCS#8 `private_key`. It never sends these credentials to the app. Each Worker isolate keeps Google's access token in memory and reuses it until five minutes before it expires, so wake-ups do not sign in again each time (#113). The token is never stored or logged. Signing in and sending each have their own time limit, 5 and 8 seconds. Without this secret or a registered device token, requests remain available for authenticated fetch.

Configure both SQLite bindings, OAuth KV and an HTTPS origin before using a hosted connector. The local Android driver runs separately from Wrangler and must only bind to loopback.

### Hosted deployment

Keep account-specific values in the ignored `wrangler.live.jsonc`. Copy `wrangler.jsonc`, then set `ORIGIN` to the public HTTPS address, `workers_dev` to true, `preview_urls` to false and the `OAUTH_KV` ID to the hosted namespace. The committed file stays limited to loopback. Pass `--config wrangler.live.jsonc` to every hosted command and supply the service account on stdin.

```sh
npx wrangler deploy --config wrangler.live.jsonc
npx wrangler secret put FCM_SERVICE_ACCOUNT --config wrangler.live.jsonc < path/to/service-account.json
```

The account needs a `workers.dev` subdomain first. Its name is shared by every Worker in the account and appears in the connector URL.

The [unattended Claude runs](../android/README.md#unattended-claude-runs-6) used this setup. `test/drop-ack.js` is the temporary entry point for the lost-acknowledgement check. It drops one applied confirmation per phone until the `DROP_ACK_UNTIL` instant and adds no routes. Restore `src/index.js` straight after using it.

### Checks for #4

The 15 December 2026 run of `npm run test:expiry` passed all 19 tests, including real-time pairing expiry. The 16 December rerun of `npm test` passed all 18 default tests. These cover MCP discovery, wall-clock queue timeout, zone conversion, input and deadline rejection, matching phone evidence, duplicate submission, exact alarm access failure and a signed FCM request to a local intercept. The intercept fetched the persisted command before returning an FCM response. Wrangler's local dry run bundled both SQLite classes.

Pair again when upgrading the development scaffold from #3. Earlier approvals lack the local approval record used for command authorization.

### Request lookup and replay (#5)

Call `list_alarms` with the `request_id` returned by `set_alarm`. The `request` field reports that operation's outcome, including its original revision after confirmation. Unknown IDs and IDs belonging to other grants both return `request.status = "unavailable"`. A confirmed request alone cannot tell you whether the alarm still exists.

The default suite runs a real workerd restart with temporary SQLite and KV storage, discards an MCP response and retries the original key. It also verifies duplicate acknowledgement, pending and failed outcomes, same-phone grant isolation and cross-installation isolation. On 16 December 2026 `npm run test:expiry` passed all 22 tests, including real-time pairing expiry, and Wrangler bundled the Worker locally with both SQLite bindings. The [Android checks](../android/README.md#lost-replies-5) cover the phone side.

### Cancelling alarms (#16)

Call `cancel_alarm` with an `idempotency_key` and one selector:

- `alarm_id` and `expected_revision` from `list_alarms`, for a current alarm. Any paired assistant can cancel any current alarm. If the saved list already shows a newer revision, the call returns a `stale_revision` conflict with `current_revision` at once and never reaches the phone.
- `target_request_id` from `set_alarm`, for the caller's own creation that is still pending. Other grants get `unknown_request`.

A creation the phone has never fetched is withdrawn at once without contacting the phone. The call returns `confirmed` with `target_status: "withdrawn"`, and the creation's own outcome, from a replay or `list_alarms`, becomes `withdrawn`. Once any fetch has returned the creation, even one whose reply was lost, the Worker treats it as possibly received.

Otherwise the Worker queues a `cancel_alarm` command for the phone with the next sequence for that alarm and waits about ten seconds. Its deadline is the alarm's next ring when the call arrived: the snooze time for a snoozed alarm, otherwise the scheduled time. A later snooze cannot extend it. Until the phone answers the call returns `queued` with a warning that the alarm may still ring. After the deadline it returns `expired` with the same warning as `set_alarm`, never success. A late answer from the phone is refused.

The phone answers with one of these:

| Phone answer | Result |
| --- | --- |
| `applied` with the new revision | `confirmed` with that revision |
| `prevented`: the phone never applied the creation and refuses it from then on | For a cancellation of a creation that is still open, `confirmed` with `target_status: "withdrawn"`, and the creation is withdrawn. Otherwise `conflict` with `alarm_not_found` and `next_action: "none"` |
| `absent`: the phone applied the alarm once and it is gone | `conflict` with `alarm_not_found` and `next_action: "none"`. An open creation stays open, so its own receipt still settles it |
| `conflict` with `stale_revision` | `conflict` with `current_revision` and `next_action: "correct_input"` |

"Withdrawn" always means the creation was prevented, never that an alarm was removed. An alarm that was set is only reported cancelled when the phone confirms its removal, and until then the call keeps its warning that the alarm may still ring (Harsh's decision B2, recorded in `docs/adr/0008-assistant-cancellation.md`).

Idempotency keys are shared with `set_alarm`, so a key used by one tool is `idempotency_key_reused` in the other. A creation that already ended cannot be withdrawn and returns `request_not_pending` with its status. An alarm the phone had but its latest list leaves out returns `conflict` with `alarm_not_found` and `next_action: "none"` at once, without reaching the phone (ADR 0008, B1; #115). The Worker knows the phone had it when an earlier list showed it, or when a paired assistant's request found it there as `existing` before that list was taken. It remembers only the IDs, for seven days after the list first left an alarm out, and forgets them when the last assistant goes. Like `stale_revision`, the answer comes from the newest list the Worker has after asking the phone for a fresh one. An ID it never knew returns `unknown_alarm`. These `unknown_alarm` and `request_not_pending` failures are not saved, so the key can be used again.

`test/cancel.test.js` covers each row above, immediate withdrawal, the queued warning, expiry at the alarm's time, input checks and an alarm the latest list left out (#115). `test/reconcile.test.js` covers the seven days, and `test/clear.test.js` that a new pairing knows none of the old IDs.

### Disconnecting one assistant (#20)

The phone posts `{"grant_id":"…"}` to `/phone/revoke` with its installation key. The ID is the pairing request ID that `initialize` returns as `grant_id`. The call needs no other grant, answers `{"status":"revoked"}` and succeeds again when repeated, because the phone retries until it hears back. An ID that is not a request ID returns 400.

- From then on that grant's MCP calls get 401 with `Bearer error="invalid_token"`, and a refresh or a late code exchange gets `invalid_grant`. The Durable Object checks this on every call, so it holds before the stored OAuth grant and its tokens are removed in the background.
- Its requests and cancellations still waiting for the phone are never fetched or woken for again. Their rows stay, so a receipt the phone saved before it disconnected is still received. A change the phone already applied stays in place.
- What that assistant wrote goes at once, even while other assistants stay paired (#117): its requests lose their details (label, references, offset and metadata), idempotency keys and input digests. An update keeps only its new time, if it had one, in case the phone already applied it.
- Other grants, their work and the phone's alarms are untouched. When the last grant goes, the phone's `/phone/fetch` gets 401 as it did before pairing.
- An Allow that is revoked before the browser finishes never becomes a grant: `/finish` returns 400. Pairing again makes a new grant with a new ID, so discarded work never resumes.
- New grants record `grant_id` in their OAuth metadata so the stored grant can be found. Grants made before this change carry no such ID. Their stored records go when the assistant next tries to renew, or when they expire, and the checks above refuse them meanwhile.

When the last grant goes, the Worker also forgets what it held for assistants. See [After the last assistant goes (#21)](#after-the-last-assistant-goes-21).

`test/disconnect.test.js` covers each point above with two assistants on one phone. `test/grant-cleanup.test.js` checks the stored details after one of two assistants is disconnected.

### Allow before the browser finishes (#110)

Allow on the phone does not connect the assistant by itself. Until the browser's Continue finishes the OAuth step, the grant only waits: it has no credentials, but the phone may register its push token, fetch and share its list as before. The browser must finish before the pairing code expires, five minutes after the phone generated it. If it doesn't, because the tab was closed or the person generated a new code first, the waiting grant goes at that expiry, from the Worker's own timer. When no other assistant is connected, the saved list, push token and pairing epoch go with it, as after the last disconnection. An installation has one code at a time, so a new Allow also drops any earlier grant still waiting.

The phone posts `{"grant_ids":["…"]}` (up to 50 IDs) to `/phone/approvals` with its installation key and gets `{"approvals":{"<id>":"connected"|"pending"|"ended"}}`. `pending` means the browser can still finish. `ended` means it never can, or the grant was disconnected, so the phone removes that approval. The app asks when Settings > Connected assistants opens and on each contact that registers its token, and lists a waiting approval as "Finish connecting in Claude" instead of connected.

Grants that the staging Worker installed before this change, on Allow, stay as they are. `test/grant-cleanup.test.js` covers expiry, an abandoned Allow followed by a second pairing, and each state.

### After the last assistant goes (#21)

While any assistant stays paired, disconnecting another leaves the saved list as it was. Once the last one is disconnected, nothing may read the phone's alarms, so the Worker keeps only what guards against replays and abuse:

- The saved list, the record of what a read asked for and the changes waiting to appear in it are deleted. So are the phone's push token and its wake-up count. The phone registers its token again when it pairs again.
- Each request, change and cancellation keeps its IDs, grant, sequence, deadline and outcome. Its details, idempotency key and input digest go: labels, times, references and metadata. A receipt the phone saved earlier is still received after it pairs again, and a later change to an alarm never reuses a sequence the phone has seen. The usual seven-day retention from #19 then removes the rest.
- The list of disconnected grants stays, so a late approval never revives one. Google's request to wait and the reads' push allowance stay too. So does the time of the phone's last contact, so all of this goes 90 days later if the phone never returns (#95).

An Allow whose browser step never finished counts as gone too once its code expires (#110).

Pairing again starts from nothing: `list_alarms` returns null alarms until the phone sends a fresh list, which it does on its first contact after Allow. An alarm the Worker knows only from a disconnected assistant's confirmed creation is `unknown_alarm` to `update_alarm` and `cancel_alarm` until that list arrives. The new grant never sees the old grants' requests, as before.

`test/clear.test.js` covers each point. Its storage check reads the Worker's state through the test entry point only. The [Android check](../android/README.md) `DeliveryTest#afterTheLastAssistantGoesLocalAlarmsStayAndPairingAgainSharesOnlyAFreshList` covers the phone side.

### Abandoned installations (#95)

A lost, reset or uninstalled phone never disconnects its assistants, and revoking the connector in Claude does not reach the Worker. So the Worker forgets an installation 90 days after the phone's last authenticated contact (Harsh's decision, ADR 0011; in the current release candidate).

- **Contact** is any of the phone's own routes called with its installation key: fetch, time, ack, register, sync, allow, revoke and approvals. MCP calls and token renewals never count, so an assistant that keeps calling cannot keep a lost phone's data alive. The Worker saves the time at most once a day, so deletion comes within a day after the 90 days end, never before.
- **Deletion** runs on the Durable Object's own timer, with no contact and no push, or on the first call after that time, whichever comes first. `deleteAll()` removes the whole database: saved list, push token, pairing epoch, requests and outcomes, idempotency keys, replay guards, sequences and the timer. No waiting command can be fetched again.
- **What stays** is only the IDs of the installation's grants, for 90 more days, the refresh token lifetime. Until then their MCP calls get 401 and their renewals `invalid_grant`, which also removes the stored OAuth grant. When the last ID goes, nothing remains.
- **A phone that comes back** gets 401 on its paired routes and `ended` for its saved approvals, as after the last disconnection, and pairs again with a new code. The new grant sees no old request, list or alarm ID. The Worker never touches alarms on the phone.
- **Installations from before this change** start their 90 days at the first call that reaches them after it, from the phone, an assistant or the timer. Only the staging Worker has any.

`test/abandoned.test.js` covers each point with the test clock.

### Delivery retries (#18)

Each phone has one saved wake-up time, held in a Durable Object alarm. A wake-up covers every request waiting for that phone. The schedule lives in `src/retry.js`.

- A new request goes out at once, then after 30 seconds, 1, 2, 5 and 15 minutes, repeating at 15. It restarts these intervals for the whole phone. Requests that arrive while a wake-up is being prepared share it.
- The gap is at most 5 minutes in the last 15 minutes, 1 minute in the last 5 and 30 seconds in the last one. The earliest waiting deadline sets the pace. A longer gap already running is cut short at the boundary.
- Wake-ups stop when the phone has confirmed or refused every request, or the last deadline passes.
- `Retry-After` from Google sign-in or FCM holds all wake-ups for that phone, including those for new requests. A 429 without it holds them for 60 seconds, [as Google asks](https://firebase.google.com/docs/cloud-messaging/scale-fcm#errors). This can outlast the 30 second cap or the deadline.
- If FCM reports the token as `UNREGISTERED` or `INVALID_ARGUMENT`, the Worker deletes it. Requests keep waiting for the phone's next contact. A new token counts as an attempt, because the phone fetches when it registers.
- If the service account is absent or the phone has no registered token, the Worker cannot plan a send. Restoring the service account alone does not create a missing wake-up. The next phone fetch can still collect pending commands.
- With both present, temporary failures during sign-in or sending keep to the same intervals.

The Worker saves the next retry before contacting Google. It saves a provider hold when Google replies. Each FCM reply logs only its HTTP status in `fcm_status`. A 200 means Google accepted the wake-up. Only the phone can confirm the alarm. A sign-in failure before sending gives no FCM status.

### Delayed wake-ups

The [late push in the unattended run](../android/README.md#unattended-claude-runs-6) reached the phone after its Google connection recovered. Every retry uses that same connection. While it is down, [FCM can replace a waiting message with another using the same collapse key](https://firebase.google.com/docs/cloud-messaging/customize-messages/setting-message-lifespan). More sends cannot force a reconnect.

Once a wake-up reaches the phone, it fetches all still-valid commands. A late wake-up carries no alarm details and cannot revive an expired request. Concurrent fetches can return the same IDs. The phone reuses the original receipt and the Worker accepts repeated confirmations. If the connection stays down until the deadline and the phone makes no other contact, delivery can expire.

`test/retry.test.js` runs the production Worker on a clock that tests move forward (`test/worker.js`). workerd's own saved alarm still decides when each wake-up fires. The tests' `skipToWake` returns only once the wake-up it moved the clock to has ended, push included, so a slow runner cannot record a push late or let it land in the next test (#108). One check restarts workerd and waits in real time without contacting the Worker. FCM and Google sign-in are intercepted locally.

The tests let `set_alarm` return queued before simulating delivery. They cover sign-in failure before a send, a rejected send, an accepted push that never arrives, and registration after a request was queued without a token. A ten-minute delay followed by three simultaneous fetches exercises one expired request and one still valid.

On 16 December 2026, `npm run test:expiry` passed all 40 tests, including 17 for #18. A separate local check rejected first application at the deadline and accepted duplicate receipts for earlier application after expiry. The production bundle includes the status log and excludes the test clock and log capture. These checks used no live services.

After the milestone 1 fixes on 17 December, `npm test` passed 49 checks and skipped the timed pairing expiry check. `npm run test:expiry` passed all 50. The approval fault test observes registration returning 401 after an interrupted Allow and 200 after browser completion repairs the grant. A scripted phone checked the local Android driver with one wake-up, two commands, a failed first receipt, a confirmed second request and a successful receipt resend without redelivery. Syntax checks, Prettier, the local Wrangler dry run and `npm audit` passed.

### Current alarms (#13)

The phone posts its whole current list to `/phone/sync` as `{"version":3,"as_of":1797501360000,"alarms":[…]}`, using the alarm fields in the [command examples](../docs/command-examples.md). It numbers every copy. The Worker keeps only the latest list for an installation and drops fields it does not recognize.

`as_of` is the Worker's own clock. `/phone/fetch` returns it, and so does `/phone/time`, which returns only `{"as_of":…}` and hands over nothing waiting, so a list sent after a change on the phone leaves unfetched work withdrawable (#111). The phone sends it back with a copy taken afterwards. It shows how current a copy is, however long it took to arrive and whatever the phone's clock says. A copy without it, or with a time still to come, is saved but never counts as current. A late copy with a lower number does not replace the list. Its `as_of` still counts, because the saved copy was taken later.

`list_alarms` returns the list to every assistant paired with the phone, with `synced_at` set to the time the Worker received it. `alarms` and `synced_at` are null until the first sync. The saved list is fresh when all of these hold:

- Its `as_of` is less than a minute old.
- Its `as_of` is no earlier than the last time a read asked the phone for a list.
- It includes every change the phone has confirmed, or was taken after the confirmation.

A fresh list returns at once. Otherwise the Worker wakes the phone and waits up to ten seconds. If the phone answers, the call returns its list without a warning. If not, the call returns the last list with a warning. Only the requesting grant can look up its creation, update or cancellation by `request_id`. The lookup runs after the wait, so its outcome includes anything the phone confirmed meanwhile.

#### Wake-ups for reads

- The push is the same as for a request: the generic sync flag and nothing else.
- A read waits for a push sent in the last ten seconds, or one being prepared, instead of sending another. Reads by several assistants share one in the same way, as does a request made while a read's push is being prepared.
- Reads never change a request's deadline or its [planned wake-ups](#delivery-retries-18). Nothing is planned for a read, so no push follows once the call has returned.
- Reads can send five pushes to a phone in a burst, then one every six minutes. This allowance is shared by all its assistants. FCM allows an app [20 of these pushes per phone, then one every three minutes](https://firebase.google.com/docs/cloud-messaging/throttling-and-quotas#collapsible_throttling), so reads leave room for alarm requests.
- The call returns at once with the warning if no push can help: the allowance is used up, Google has asked us to wait, Google refused the push, or there is no push token or service account. A `Retry-After` received by a read also holds requests.

A phone that does not answer and a missing token both give the saved list with a warning. A phone that has never sent a list gives null alarms. A fault in the Worker's storage still gives `temporarily_unavailable`.

A snoozed alarm carries `snoozed_until`, its next ring, while `scheduled_at` and `revision` stay the same. The field is null or missing for other alarms.

The list never alters a request's outcome. A request stays queued, then expired, until the phone confirms or refuses it, even if a current list lacks its alarm.

`test/refresh.test.js` covers reads of an older list on the clock described in [delivery retries](#delivery-retries-18), and `test/list.test.js` covers the list itself.

On 17 December 2026 `npm run test:expiry` passed all 76 tests, and `npm audit` found no vulnerabilities. Wrangler's local dry run bundled the Worker. The phone side is covered by the [Android checks](../android/README.md#current-alarms-13). These checks used no live services.

### Commitments (#14)

`set_alarm` accepts `external_source` and `external_id` together, each 1 to 256 characters, an optional `reference_time` with an offset, an optional whole `offset_minutes` from 0 to 525600 and optional `metadata`. Metadata holds at most 20 pairs, at most 1 KB as JSON (4 KB before #128; alarms that already have more keep it), with string, finite number or boolean values. A key may not repeat the name of an alarm, request or tool field, in any case. Anything else is `invalid_input` and nothing reaches the phone. `reference_time` is stored and returned in UTC. These fields are part of the idempotency key's input, so changing any of them under the same key gives `idempotency_key_reused`. A request without them keeps the digest it had before.

The Worker passes them to the phone in the command's `changes` and never interprets them. The phone decides whether a current alarm already has the reference, because the Worker's copy of the list may be out of date. It answers `existing` with that alarm's ID and revision. The result then carries that alarm's ID instead of the one the request offered. The Worker accepts `existing` only for a request with a reference, applied before its deadline. Once the deadline passes the Worker drops the reference with the other details but keeps the fact that there was one, so a lost `existing` answer that the phone sends again later still settles the request (#116). If the phone reads such a request after its time, it schedules nothing and answers `too_late`. Since Harsh's decision of 18 December 2026 (#58) the phone answers `too_late` for any request it reads after its time, with or without a reference, and the Worker accepts it for any request and returns it as `failed` with code `too_late` and `next_action` none. This replaces the uncertain `expired` result, because the phone knows nothing was set. When no reply arrives at all, the result stays `expired` with its warning that the alarm may still ring. A replay of any key returns its first outcome, so it never recreates a deleted alarm.

`list_alarms` returns the reference, `reference_time`, `offset_minutes` and `metadata` with each alarm that has them. Its description, like that of `set_alarm`, tells assistants to treat them as data.

`test/references.test.js` covers the schema, 33 invalid inputs, the limits, `existing`, `too_late`, deletion and replay, and the list.

### Updating an alarm (#15)

Call `update_alarm` with `idempotency_key`, `alarm_id`, the `expected_revision` from `list_alarms` and `changes`. A change can hold a new `date`, `time` and `time_zone` together, `label`, `reference_time`, `offset_minutes` and `metadata`. Null removes a field, and new metadata replaces all the old pairs. The external reference and `enabled` cannot be changed, because only the person turns an alarm on or off.

- The Worker refuses a revision it already knows is stale with `conflict`, `stale_revision` and `current_revision`, and sends nothing. The phone checks the revision again before it applies anything, and answers the same conflict if the person changed the alarm meanwhile. An alarm the phone no longer has gets `conflict` with `alarm_not_found`. When the phone's latest list already leaves out an alarm it had, the Worker gives that answer at once, as for `cancel_alarm` (#138). Both end the request with `next_action` `correct_input`.
- The deadline is the alarm's next ring when the assistant asked, which is its snooze if it is snoozed, or the new time if that is earlier. A later snooze does not extend it. So a move from 07:00 to 08:00 expires at 07:00 and can never add an 08:00 ring after the 07:00 one. A request whose deadline has passed, or whose alarm is ringing, is `expired`.
- A confirmed change carries the new revision. A new time ends a snooze and makes the assistant `last_time_changed_by`. A rename leaves the time's author alone.
- The phone answers a request once and repeats that answer, so a replay of the key returns its first outcome.
- An alarm whose creation is still queued is `unknown_alarm` for now.

`test/update.test.js` covers the schema, refusal before delivery, the phone's conflicts, deadlines with snoozes, a confirmed move before the next sync, validation and key reuse, expiry and a ringing alarm.

Updates and cancellations for one alarm share its sequence, and a key used by one of the two tools cannot be reused by the other. `test/update-cancel.test.js` covers both.

### Outcomes of an assistant's alarms (#29)

The phone adds `outcomes` to each list it posts to `/phone/sync`: one record per ended alarm that an assistant created, as `{"alarm_id","created_by","scheduled_at","outcome","outcome_at"}` with optional `external_source` and `external_id`. `outcome` is `deleted`, `dismissed`, `missed`, `skipped` or `cancelled`. A malformed record refuses the whole copy with 400. Other fields, such as a label or metadata, are dropped.

- The records follow the list's version rule: a late copy with a lower number never replaces them.
- The Worker keeps only records whose `created_by` is a grant still paired with the phone. It drops a grant's records when the phone disconnects it, and drops them again from any copy that arrives later, so a copy taken before the disconnection cannot bring them back. Pairing again makes a new grant, which never sees the old records.
- A record goes seven days after its alarm was due (the outcome’s `scheduled_at` includes the final snooze), even if the phone sends nothing more. The Durable Object's alarm also fires then, so the record leaves storage on time.
- `list_alarms` returns `outcomes` with only the caller's records and only `alarm_id`, the reference, `outcome` and `outcome_at`. The field is missing when there are none. It is separate from `request`: a confirmed request can have an alarm that was later cancelled.
- An outcome never blocks a fresh `set_alarm` for the same commitment, and a replay of an old key still returns its first outcome without reaching the phone.
- The authorization page and the tool description say what an assistant learns and for how long. The phone's approval prompt says the same.

`test/outcomes.test.js` covers grant isolation and the shared fields, the five outcomes and malformed records, retention by due time with an early deletion and an offline expiry, disconnection with a late copy and fresh pairing, the separation from request status, fresh creation and replay, and the disclosures.


### Late confirmations and retention (#19)

A request whose deadline passes with no answer from the phone stays `expired`, with its warning, until the phone says what became of it. Missing evidence never counts as failure.

- Every `/phone/fetch` reply carries `reconcile`, a list of such requests for grants still paired, when there are any: `operation`, `request_id`, `alarm_id`, `grant_id`, `sequence`, and for a creation only its `scheduled_at`, so the phone can tell its owner. Nothing in it can be applied.
- The phone answers through `/phone/ack` as it would have answered the request. Proof that it applied the request before the deadline confirms it, as before. If the phone never had the request it answers `{"status":"failed","code":"not_delivered"}`, which the Worker accepts only after the deadline, for creations, updates and cancellations alike. The result is `failed` with code `not_delivered` and `next_action` none, a verified failure: nothing changed and the alarm will not ring. Changes folded into a creation share its outcome. Once an outcome is saved no other answer replaces it.
- The phone keeps every answer it gave, so a late copy of a request it reported as never received is refused for good. A creation whose registration with Android was interrupted gets no answer, because Android may still ring it.

Retention runs on contact and on the Worker’s scheduled alarm, even without an FCM token. Cleanup shares the timer with delivery retries and does not itself send a push.

- Once delivery can no longer happen, a creation keeps only its time, and whether it had an external reference, until the phone has answered, and an update only a confirmed new time. Labels, references and metadata go.
- Request lookup returns `unavailable` seven days after settlement, or seven days after the deadline if the phone never answers. A retry with the same key and input can still receive its original result while the input remains valid.
- Moving a queued creation earlier shortens its delivery deadline. A separate replay record preserves the original deadline, key, digest, grant, request ID and result until the original time. It contains no alarm label or custom metadata and is cleared when the grant is revoked.
- Each alarm remembers the last sequence its changes used, so a later change never reuses the number of a forgotten one.

`test/reconcile.test.js` covers late proof for creations, updates and cancellations, `not_delivered` before and after the deadline, a folded change and a targeted cancellation, the seven days from the deadline and from a late confirmation, replay protection until the alarm's time, trimmed details and sequences after older changes are forgotten. Its storage check reads the Worker's SQLite through the test entry point only. `test/android.js` gained `/test/soon`, `/test/skip` and `/test/lookup` for the Android end-to-end check.

### Capacity (#128)

Harsh's 20 December policy, recorded in ADR 0010.

- `set_alarm` refuses a new alarm once assistants have 100 current alarms on the phone, counting every paired assistant's, alarms that are off or snoozed, creations still waiting for the phone and creations confirmed since the last list. Manual alarms do not count. The answer is `{"status":"failed","code":"alarm_limit_reached","limit":100,"next_action":"user_intervention"}` and nothing reaches the phone or is kept against the key. If the list may be outdated the Worker asks the phone once first, and a refusal still counted from an old list adds `"warning":"Counted from a list that may be outdated."`. A request whose `external_source` and `external_id` match a current alarm is never refused, so the phone can answer `existing`.
- The phone checks the same limit and may answer a creation with `alarm_limit_reached`, which the Worker passes on with the same fields and the `request_id`. When Android already holds every alarm it lets the app register (#145), the phone answers a creation or a move with `phone_alarm_limit_reached`, passed on with `next_action: user_intervention`.
- New metadata from `set_alarm` and `update_alarm` is at most 1 KB. The phone's list may still carry larger metadata from before, unchanged.
- `/phone/sync` accepts up to 1 MB. Past 64 KB the Worker first checks that the credential belongs to a paired installation (one extra Durable Object call, only for such a list). Every other path stays at 64 KB.

`test/capacity.test.js` covers the upload sizes, the metadata limit, the shared count, the commitment exception, the outdated-list warning and both of the phone's refusals.
