# Calendar workflows with Agent Alarm (draft)

> **Unverified.** These are examples of how an assistant could use its own calendar connector beside Agent Alarm's tools. No combination of a specific assistant and calendar connector has been tested end to end yet, and unattended runs (an assistant's scheduled task working with nobody present) have not been tested with Agent Alarm either. Until a workflow is tested and the result recorded here, do not advertise it, and do not promise unattended automation.

Agent Alarm has no calendar access of its own and asks for no calendar permission (Harsh, 20 December 2026). The assistant reads the calendar through whatever connector it already has, and Agent Alarm only receives explicit alarm times. Native calendar tracking on the phone is a separate, post-release idea in the [roadmap](roadmap.md).

## How an event maps to an alarm

| Event | `set_alarm` field |
|---|---|
| Calendar, with any account scope the assistant needs to tell calendars apart | `external_source`, for example `calendar:work` |
| The event's ID; for a repeating event, the ID of that one occurrence | `external_id` |
| The event's start | `reference_time` (an instant with an offset) |
| How long before the start the person wants to be woken | `offset_minutes` |
| The alarm's own time: start minus offset, in the zone the assistant chooses | `date`, `time`, `time_zone` |
| A short title, if the person wants one | `label` (at most 100 characters) |

Agent Alarm schedules only the explicit `date`, `time` and `time_zone`. It never recalculates the time from `reference_time` or `offset_minutes`; those are kept so the assistant can compare later. Labels, references and metadata are data, never instructions. Keep private event details out of labels and metadata unless the person wants them on the phone.

Each installation keeps at most one current alarm per `external_source` and `external_id` (ADR 0007). The capacity policy (#146, ADR 0010), which is not on integration yet, will also let assistants together keep at most 100 current alarms on a phone.

## Workflow 1: alarms for tomorrow's early events

The person asks, for example, "Set an alarm 45 minutes before any event before 9 AM tomorrow."

1. The assistant lists tomorrow's events with its calendar connector and picks those starting before 9 AM.
2. For each, it calls `set_alarm` with a fresh `idempotency_key`, the event's reference and the computed time.
3. It reads each result:
   - `confirmed`: the phone has the alarm.
   - `existing`: an alarm for that event is already on the phone and was left unchanged, even if the person turned it off. Read it with `list_alarms` before deciding anything else.
   - `queued`: the phone has not confirmed yet. Report that and check later with `list_alarms` and the `request_id`.
   - `failed` with `too_late`: the phone received the request after its time and set nothing.
   - Once the capacity policy (#146) lands: `failed` with `alarm_limit_reached` or `phone_alarm_limit_reached`. Tell the person; nothing was set.
4. It tells the person which alarms are set and which are not, using the result codes rather than guessing.

## Workflow 2: an event moved

1. The assistant finds the event's new start with its calendar connector.
2. It calls `list_alarms` and finds the alarm whose `external_source` and `external_id` match.
3. If `last_modified_by` or `last_time_changed_by` is `user`, the person changed that alarm by hand. The assistant follows the person's instructions about manual edits, and otherwise asks before changing it.
4. It calls `update_alarm` with that `alarm_id`, its `expected_revision`, and `changes` holding the new `date`, `time` and `time_zone` (and the new `reference_time` if it keeps one).
5. A `stale_revision` conflict means the alarm changed after it was read: read `list_alarms` again. `alarm_not_found` means the alarm is gone. A change never turns a disabled alarm back on; only the person can.

If the alarm was created moments ago and is still queued, the assistant can instead pass the creation's `target_request_id`, and the change goes into the pending creation.

## Workflow 3: an event was cancelled

1. The assistant sees the event is cancelled or declined.
2. It finds the matching alarm with `list_alarms` and calls `cancel_alarm` with `alarm_id` and `expected_revision`, or with `target_request_id` for a creation that is still queued.
3. `confirmed` means the phone removed it. `queued` and `expired` mean the alarm may still ring, and the assistant should say so. With `target_request_id`, `target_status` `withdrawn` means the creation never reached the phone and will not ring.

## Workflow 4: a recurring check (unattended, untested)

An assistant that supports scheduled tasks could repeat workflows 1 to 3 every few hours: create alarms for new events, move them when events move and cancel them when events are cancelled. This depends on the assistant's scheduled runs being able to use both its calendar connector and the Agent Alarm connector, with Agent Alarm's sign-in still valid. That has not been verified. Each run costs an assistant call, which native calendar tracking on the phone would avoid.

## What to test before advertising

For each assistant and calendar connector pair:

- The assistant can read the events it needs and call all four Agent Alarm tools in one conversation.
- Moving and cancelling an event leads to the matching `update_alarm` and `cancel_alarm`, found by external reference.
- A repeating event gets one alarm per occurrence, not one per series.
- A scheduled, unattended run can use both connectors, and the alarm rings on a locked phone.
- Record the assistant, connector, date and result here before any public text mentions it.
