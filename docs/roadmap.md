# Agent Alarm roadmap

Harsh, 20 December 2026. Agent Alarm stays focused on reliable control of real Android alarms by the assistants people already use: standalone alarms that an assistant can set, move and cancel remotely, scheduled only once the phone confirms them, delivered reliably, with clear reports when something fails. There is no monetization or advertising. Public text makes no claims about other apps that have not been checked.

[STATUS.md](../STATUS.md) tracks what is integrated. This page separates what the current release needs from what waits. Moving an item between sections needs Harsh's decision. Decisions behind it are in [ADR 0011](adr/0011-server-capacity-and-retention.md) and the issues named.

## Current release candidate

No new scope. Finish the approved work, then build the candidate:

- Group F: third-review fixes #133, #135, #136 and #141, docs #148 and Worker housekeeping #150 are integrated; #134 (#129) waits for a test fix.
- The capacity policy #146 (#128, ADR 0010), not on integration yet; it waits for a test fix.
- **Abandoned installation data (#95).** Harsh moved it into this candidate on 20 December: the Worker deletes an installation's data 90 days after the phone's last authenticated contact; assistant activity alone does not extend it; safe reconnection; no expired command revived; alarms already on the phone untouched (ADR 0011). Built on `cloud/95-abandoned-installations`, waiting for integration.
- One full run on the result, then the release candidate.
- Redeploying staging for the candidate's phone test (the app needs the Worker's `/phone/time`), only with Harsh's yes.
- The physical phone checklist on the candidate, which Harsh receives when the candidate is ready. It is mandatory before release.
- Example calendar workflows for assistants, as documentation only, with compatibility unverified until tested: [calendar workflows](calendar-workflows.md). No calendar permissions or calendar code.

## After the candidate, before public release

These are required or decided for release but are not part of the current candidate. Harsh decides when each one starts.

- **Separate Cloudflare accounts** for staging and production, and the production Worker, production push key, support address and site launch. Each needs Harsh's approval; nothing is created or deployed without it.
- **Direct Boot.** Not now. Harsh decides after the candidate is ready whether to build it. If approved, his preferred approach is minimal device-protected state, enough to schedule and ring alarms before the first unlock, with labels, metadata and other sensitive details kept in credential-protected storage until unlock. Today an alarm due after a restart but before the first unlock does not ring and is marked Missed after unlock.
- **Background stops on some phones (#106).** Decide after the candidate's phone test, which compares battery settings (#102).

## After release

- **Android answer record cleanup (#132).** Approved approach: three stages (full answers while confirmation or recovery is pending, then minimal duplicate protection where safe, then deletion once replay and recovery are impossible), with the exact conditions established and tested first. No age-based eviction (ADR 0011).
- **Worker cost follow-ups from #152,** in order of gain: run whole-table cleanup only when something is due, which also lets the `listed` table's seven-day cleanup be scheduled (ADR 0011); one Durable Object request per Worker call; skip the phone's duplicate fetch and sync after a delivery. None of them weakens security, revocation, privacy or reliability. Each needs its own ticket and tests first.
- **Later infrastructure, only when real usage justifies it:** moving OAuth storage from Workers KV into Durable Objects, and Workers Paid. Access tokens stay at one hour.
- **Android's per-app alarm limit (#155).** Detect it without relying on the wording of Android's refusal, for example by counting the app's own registrations. No architectural change.
- **Optional native calendar tracking** (below).

## Optional native calendar tracking (post-release)

Not part of the current candidate and not a release dependency. The goal is alarms that follow calendar events without an assistant run each time. To explore:

- Watching Android's local calendars on the phone, only calendars the person selects.
- An alarm offset before each event, set by the person.
- Moving the alarm when its event moves, and cancelling it when the event is cancelled.
- Leaving out all-day, declined and optional events.
- Persistent rules that an assistant can set up through MCP.
- A rolling scheduling window that stays within Android's alarm limits (ADR 0010, arriving with #146).
- No duplicate alarms, and clear handling when the person edits or deletes a calendar alarm by hand.
- Calendar contents stay on the phone by default.
- Calendar permission is asked for only when the person turns the feature on.

Prefer rules that run on the phone without a recurring AI call. Avoid connecting the Worker directly to Google Calendar unless a real need appears.
