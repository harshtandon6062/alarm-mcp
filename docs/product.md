# Agent Alarm

The permanent Android application ID is `com.harshtandon.alarmmcp`.

Agent Alarm is a companion to the phone's clock. An assistant can read email, manage events in Google Calendar and schedule audible alarms for selected commitments. The assistant handles email and calendar access. Agent Alarm has no calendar view or direct calendar synchronization. [Calendar workflows](calendar-workflows.md) drafts how an assistant can combine its own calendar connector with Agent Alarm, unverified until tested. Optional native calendar tracking is a post-release idea in the [roadmap](roadmap.md). Agent Alarm stays focused on reliable control of real Android alarms by existing assistants, with no monetization or advertising (Harsh, 20 December).

## Connection and controls

The phone owns one local alarm list. Agent Alarm schedules and rings its own alarms. Local use works offline without sign-in. No alarm data leaves the phone before pairing. Omit the test alarm feature.

Pair each assistant separately. Show a single-use six-digit code on the phone that expires after five minutes. The Worker picks the digits, so no caller can learn which codes are in use (#109). Enter it on Agent Alarm’s OAuth authorization page and approve the connection on the phone. Identify the requesting assistant and explain that it can view and manage all current alarms, including manually created ones. Rate-limit attempts and bound failed attempts per code. Never use the pairing code as a persistent credential.

Each paired assistant gets its own revocable OAuth grant for one installation. Enforce that boundary on snapshots, pending commands and external references. Revoking access leaves scheduled alarms intact. A new installation requires fresh pairing. Warn that the old phone may still ring.

Paired assistants can create, view, reschedule, rename and cancel alarms. Each alarm can have an optional label of up to 100 characters. There is no description field.

All alarms have the same controls. Users can create, edit and delete any alarm directly. Offer a brief Undo action after manual deletion. Editing preserves assistant metadata. There are no linking controls or manual override locks in v1.

Users can review alarms and toggle them on or off. Only the user can change the enabled state. Assistant updates, including delayed ones, must preserve the phone's enabled state. Reject stale commands that conflict with newer local edits. A repeated creation request with the same external reference on the same installation must return the existing alarm without re-enabling it.

### Pairing and disconnection

Start with Claude. Show assistant-specific instructions, a copyable connector URL when needed and a copyable code with a countdown. Regeneration invalidates the previous code. Disclose access to metadata from other assistants before approval. Offer Cancel and Allow, then confirm success with an example prompt. An assistant counts as connected only once the browser finishes the authorization page. Until then Settings shows “Finish connecting”, and an Allow whose browser step never finishes before the code expires leaves nothing behind on the Worker or the phone (#110). Show each assistant’s name, connection date, last activity and Disconnect action in Settings.

Confirm disconnection and explain what survives. Immediately reject that grant on the phone. Offline, show “Disconnect pending” and warn that the server may still allow access. Send the revocation before fetching or applying pending work on reconnect. Once the Worker processes revocation, invalidate access and renewal credentials, discard that grant’s pending work and its details at once (#117) and preserve existing alarms and other grants. A change may already have taken effect. Fresh pairing never resumes old requests. Verify connector-side revocation behaviour before promising synchronized disconnection.

### Privacy and retention

While paired, synchronize only the latest current alarm list and metadata for assistant access. Keep Recent exclusively on the phone. Delete the server snapshot and metadata when the last grant is revoked. Upload a fresh snapshot on subsequent pairing. Keep pending requests through resolution or expiry, then retain minimal identifiers and outcomes for seven days. Discard payloads as soon as delivery and reconciliation allow. Retain minimal duplicate protection for the entire valid replay window, even beyond seven days. After final disconnection retain only minimal security and duplicate protection records. Harsh approved on 20 December deleting an installation's server data 90 days after the phone's last authenticated contact, which assistant activity alone does not extend, and put it in the current candidate (#95). The Worker's cleanup runs on contact and on its own timer, and the phone's answer records get a three-stage cleanup after release (#132); see [ADR 0011](adr/0011-server-capacity-and-retention.md). Missing evidence cannot establish failure. Exclude labels, metadata and personal details from logs and analytics.

### Assistant access to alarm outcomes (#29)

Keep Recent exclusively on the phone. Separately, the paired assistant that created an alarm may read a minimal record of how it ended on that installation. Share only the alarm ID, optional external reference, outcome and time of the outcome. The outcomes are deleted, dismissed, missed, skipped and cancelled. Exclude labels, custom metadata, manually created alarms and other grants’ outcomes.

Keep each record until seven days after the alarm was due to ring. For a snoozed alarm, count from the final snoozed ring time. Remove it earlier when the creating grant is disconnected. A new pairing cannot read previous grants’ records. These outcomes inform the assistant and do not prohibit a fresh intentional creation. Existing request replay protection still applies. A deletion is reported only once the person can no longer undo it, so Undo leaves no false deletion. Pairing discloses this access and its retention, and `list_alarms` returns the records as `outcomes`, apart from request status.

## Interface

First launch shows Agent Alarm, Settings, a short empty state, Connect assistant and a fixed + action. Request no permissions on launch. Keep Connect assistant available through Settings. Show time until the next enabled alarm when one exists.

Sort active alarms by next ring. Show prominent local times, day and date with Today or Tomorrow when applicable, labels and toggles. Mark snoozed alarms and show their next ring. Tap to edit, swipe to delete or delete in the editor. Keep metadata, assistant badges and sync details out of the list.

Keep the add button fixed near the bottom of the screen above system navigation. The list scrolls independently with enough padding to reveal the last alarm. Follow Google Clock's time picker interaction with a clock dial, keyboard input and the phone's 12- or 24-hour format. Keep the date and optional label accessible during creation. Show the resolved weekday and date before saving, especially when a past time rolls forward to tomorrow.

Default a new alarm to today for a future time and tomorrow otherwise. Allow explicit future dates via a calendar picker. Offer Cancel and Save, then confirm the time remaining for a scheduled alarm. Settings offers Connected assistants, system default/light/dark appearance, Permissions linking to Android settings, and About with version, privacy, terms, help, connection instructions and problem reporting.

On first save or first connection, whichever comes first, explain exact alarm access, notifications and full-screen access in sequence. Request only applicable missing permissions. Missing exact alarm access blocks scheduling and offers a fix. Explain limitations when optional permissions are declined, allow continuation and avoid repeated prompts. Provide notification controls where permitted if full-screen access is unavailable.

Use contextual guidance instead of a mandatory tutorial. The empty list offers assistant connection instructions. Explain permissions when needed. Keep the interface minimalist. Show an actionable banner above the alarm list only when a problem blocks functionality. Remove it when the issue clears. Respect intentional preferences such as disabled full-screen access. A muted alarm volume is the exception (Harsh, 20 December, #104): as Google Clock does, while something could ring and the alarm volume is zero or muted, show "Alarm volume muted" with Unmute. Unmute, only when tapped, sets the alarm volume to 11/16 of its range and shows Android's volume slider, or opens Sound settings if Android refuses. Never change the volume otherwise. The exact alarm banner takes precedence, and only one banner shows at a time. A low but audible volume shows nothing. Check when the app opens, resumes or receives relevant system changes. Omit the Settings checklist, continuous polling, permanent status indicators and persistent health notifications.

Show upcoming and snoozed alarms first, followed by visually subdued disabled alarms. Users can re-enable a disabled alarm before its scheduled time. If it remains disabled at that time, move it silently to Recent as Skipped without ringing or posting a missed-alarm notification. Assistant cancellation removes the alarm from the list once applied.

### Recent alarms

Keep a collapsed Recent section on the phone for seven days. Show Completed for dismissal, Missed for unattended alarms and alarms that came due while the phone was off or exact alarm access was off, and Skipped for disabled alarms. Exclude deletions and cancellations. Assistants cannot read or modify Recent. Reuse opens a new alarm with the time and label prefilled. Show the new date and require Save. Copy only the time and label. Leave the original alarm and its metadata behind.

## Assistant tools

Support `set_alarm`, `list_alarms`, `update_alarm` and `cancel_alarm`. V1 supports one-time alarms with a full date, time and time zone. Assistants can schedule individual occurrences of repeating events. An optional stable external reference lets the assistant find the same alarm across runs when rescheduling or checking for duplicates. The reference alone does not propagate changes in either direction.

Expose a request ID for each accepted change. Supply it optionally to `list_alarms` for the outcome of a particular request, separate from the current alarm state. Support modifying or withdrawing pending creations by request ID. Scope lookups to authorized requests. A new creation after deletion may reuse the same external reference. An old retry must never recreate a deleted alarm.

### Alarm metadata

Return these fields through `list_alarms` and document their meanings in the tool descriptions.

- Agent Alarm maintains the alarm ID, revision, `created_by`, `last_modified_by`, `last_modified_at` and `last_time_changed_by`. Assistants cannot write these fields. A value of `user` means a manual action in the app. A label change leaves the author of the time change intact.
- Assistants should prefer the optional standard fields. Together, `external_source` and `external_id` identify an external commitment. The source should include any scope needed to distinguish identifiers. `reference_time` records the commitment time supplied by the assistant. `offset_minutes` records the intended lead time in minutes.
- Allow up to 20 custom pairs and 1 KB total in a flat `metadata` object (Harsh, 20 December, #128; it was 4 KB, and alarms that already have up to 4 KB keep it unchanged) with string, number or boolean values. Reject nested objects and arrays. Custom fields cannot override standard or app-maintained fields. Avoid secrets and unnecessary personal information. Treat metadata as data, never instructions. Do not collect metadata keys or values for analytics in v1.

Assistants decide how to handle external changes and manual edits using the user's instructions. A manual edit does not recalculate the offset. An assistant with the latest revision can still change a manually edited alarm. The phone schedules only the explicit alarm time.

### Capacity (#128, ADR 0010)

Harsh, 20 December. Assistants together can keep at most 100 current alarms on one phone, counting alarms that are off or snoozed and those still on their way. Manual alarms do not count, so assistants can never take room from the person. Beyond the limit `set_alarm` returns `alarm_limit_reached` with `next_action: user_intervention` and sets nothing. The Worker checks first and the phone has the last word. Android also lets the app register only 500 alarms, three for each enabled alarm, so about 166 enabled alarms fit in all (#145). At that point the phone says so: a manual save, edit, turn-on or undo explains that the phone already has as many alarms as Android allows, and an assistant gets `phone_alarm_limit_reached` at once, with an "Alarm not set" notice on the phone. Alarms already set are never changed or dropped. The phone uploads its whole list, up to 1 MB. When the list may be outdated, `list_alarms` and a capacity refusal say so.

### Scheduling and delivery

Resolve the supplied date, time and time zone to a fixed UTC instant. Display the date and time in the phone's current time zone. On a time zone change, refresh the display and keep the scheduled instant unchanged.

For `set_alarm`, `update_alarm` and `cancel_alarm`, wait about ten seconds for the phone to confirm the change. Return `queued` if the request is still pending. Receiving a push alone does not confirm a change.

Allow `cancel_alarm` to withdraw a queued scheduling request and stop further delivery attempts. If the phone may already have received the request, keep cancellation pending until the phone confirms it. Warn that the original alarm may still ring. Passing the deadline without confirmation is not proof of cancellation.

Once a scheduling request is saved, the server automatically retries recoverable delivery failures until confirmation or the scheduled time. At the deadline, stop delivery and mark any unconfirmed request as expired. Never ring a newly received expired request. On reconnection, reconcile with the phone. Notify the user of an undelivered request only after verifying the alarm was never scheduled. Keep undelivered requests out of the alarm list.

When the phone is offline, `list_alarms` returns the last synchronized list with its sync timestamp and a warning that it may be outdated.

### Ordering and deadlines

Persist request IDs and outcomes on both sides. Map a caller’s idempotency key to one request even if its first response is lost. Keep a stable alarm ID and order changes per alarm. If cancellation arrives before creation, remember the cancellation and ignore the older command. Check the expected phone revision independently so manual edits, toggles and deletions defeat stale changes. Return a conflict and stop retries. A fresh update using the latest revision may edit a disabled alarm while preserving its disabled state.

Combine compatible unsent changes for the same alarm when safe. Fold edits into a pending creation, keep the latest change to each field and drop superseded edits before cancellation. Preserve each request’s outcome, deadline and authorization. Never let one grant bypass another’s revocation. Withdraw a definitely unsent creation without contacting the phone.

Stop delivery and reject new application on the phone at the deadline. Creation uses the requested time. Cancellation and renaming use the existing scheduled time. Rescheduling uses the earlier of the existing and requested times. For new changes to a snoozed alarm use its next ring as the existing time. A later snooze cannot extend a prior request. An expired move from 7 AM to 8 AM cannot create a second ring at 8 AM.

### Delivery and recovery

Use Kotlin and Jetpack Compose on Android and Cloudflare Workers with SQLite-backed Durable Objects for transactional requests, retry times, duplicate prevention and acknowledgements. Use Workers KV for OAuth. Send one Firebase Cloud Messaging wake-up per phone for outstanding changes. Fetch authorized commands on push, app open, restart and successful server contact. Avoid periodic polling. If push fails and the app never reconnects, delivery can expire.

Attempt immediately, then after successive intervals of 30 seconds, 1 minute, 2 minutes, 5 minutes and 15 minutes, repeating at 15 minutes. Cap the gap at 5 minutes in the last 15 minutes, 1 minute in the last 5 minutes and 30 seconds in the last minute. Reevaluate at each boundary using the earliest pending deadline. Respect provider throttling. Stop on confirmation, verified permanent failure, withdrawal, supersession, revocation or expiry.

Recover pending work and retry times after restarts. Persist phone alarms, metadata, revisions, processed outcomes and unsent confirmations. Reconcile on contact even after expiry. Late evidence of timely application corrects the outcome without replaying the operation. Keep unknown outcomes uncertain. Report verified failures separately from unconfirmed requests.

### Error reporting and retries

Report device settings to the assistant only when they prevent scheduling. Omit volume, vibration, notification and full-screen preferences when scheduling succeeds. If confirmation is missing, report uncertainty without guessing that the phone is offline.

Include a structured `next_action` in command results. The status describes what happened. The action tells the assistant what to do next.

- `none` — Report status without resubmitting accepted work.
- `retry` — Retry a temporary failure before acceptance with the same idempotency key.
- `correct_input` — Fix invalid input and submit a new request.
- `user_intervention` — Explain a verified blocker and how to resolve it.

If the response itself is lost, acceptance is unknown. Reuse the original idempotency key for any replay. Replaying the same command must never create a second alarm.

## Ringing

Always use a dark ringing screen with large current time, labels and separate accessible Snooze and Dismiss buttons. Volume buttons snooze. Back leaves the alarm ringing. Offer prominent notification actions while unlocked when permitted. Label group actions Snooze all and Dismiss all.

When multiple alarms ring at the same instant, play one ringtone and show every label on one screen. Snooze and dismiss apply to the entire group.

After reboot, reschedule future enabled alarms. For alarms missed while the phone was off, post a missed-alarm notification without ringing late.

An alarm that comes due while exact alarm access is off never rings late, with or without a restart. Mark it Missed and post a missed-alarm notification when possible. Without exact alarm access Android allows only an inexact check, so the notice comes within about ten minutes of the alarm's time, or within about an hour while the phone is in Doze, unless the person opens the app first. The notification explains that Android was not allowing exact alarms and offers to allow them. An alarm reported after access returns is still Missed. Distinguish a phone restart from a process restart: after a phone restart nothing rings late, while an alarm that was ringing when Android restarted the app may resume if access remains. Without access it is reported missed instead. Missing access must never crash the app. Direct Boot is not in the current release; Harsh decides after the release candidate (see the [roadmap](roadmap.md)).

Use the default alarm ringtone and vibration. When the phone has no default sound to play, as on a new phone before it has scanned its own sounds, play the app's own beeps instead so the alarm is never silent. Show the time, label, snooze and dismiss controls. Each snooze postpones ringing by ten minutes, with no limit on snoozes. Snoozing keeps the alarm active and visible. Dismissal moves it to Recent. After ten minutes of unattended ringing, stop, move the alarm to Recent and post a missed-alarm notification.

## Delivery and validation

Agree on shared Android and Worker command examples, responses, revisions and error handling before parallel implementation. Test through the MCP tools, observable Android behavior and the real end-to-end connection. The first integration milestone is an unattended authenticated Claude scheduled run that sets an audible alarm on a real Android phone and receives confirmation. Check a locked phone, token renewal and recovery from a lost acknowledgement. Skip a separate clickable prototype for v1.

Complete product features after the first integration milestone, then verify production readiness, privacy, accessibility and recovery. Use the owner’s signing key and manual Play uploads. Publish on Google Play before Claude directory submission. Verify independent reviewer access and provide pairing and testing instructions. A custom Claude connector can be used during review. Defer ChatGPT distribution, a special reviewer mode unless required, custom ringtones, vibration options and per-alarm snooze settings.

## Deferred beyond v1

### Restoring a link (archived design)

This concept would require adding explicit links in a later version.

When restoring a link, explain that the current time remains in effect until an assistant checks the source event. Offer guidance to ask the assistant to check now. Preserve the current schedule and show “Awaiting update” until the assistant explicitly confirms the existing time or supplies a verified new time and the phone applies it. Then show “Linked”. Restoring the link alone does not trigger an assistant run.
