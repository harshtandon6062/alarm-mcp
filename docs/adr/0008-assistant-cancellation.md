# Report a cancellation only as far as the phone can confirm it

Harsh decided these rules for `cancel_alarm` (#16) on 18 December 2026.

- **A gone alarm is a conflict.** Cancelling an alarm the phone no longer has returns `conflict` with `alarm_not_found` and `next_action: "none"`, so the assistant knows the alarm will not ring without being told it removed it.
- **Withdrawn means the creation was prevented.** The phone answers `prevented` only when it never applied the alarm's creation and will refuse it from then on. Only then does the Worker report the creation `withdrawn`. When the phone applied the alarm once and it is gone it answers `absent`, which is `alarm_not_found` and leaves the creation open for its own receipt. An alarm that was set is reported cancelled only when the phone confirms its removal. Until then the call stays `queued` or `expired` with the warning that the alarm may still ring.
- **Any paired assistant can cancel any current alarm**, including manually created alarms and alarms created by other assistants, as `docs/product.md` already describes. Each cancellation must name the alarm's current revision, so an edit by the person or another assistant defeats it. Pairing must disclose this access before approval. Outcomes of past alarms stay with the assistant that created them (#29).
- **A later snooze cannot extend a cancellation.** Its deadline is the alarm's next ring when the assistant asked. The Worker refuses a removal applied after it and the phone applies nothing at or after it.
