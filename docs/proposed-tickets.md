# Agent Alarm v1 · Approved tickets for [specification #1](https://github.com/harshtandon6062/alarm-mcp/issues/1)

Use GitHub issue numbers for assignments. The original numbered plan and A/O assignments below are historical. Duet now coordinates cloud tasks under the [cloud workflow](agents/implementation.md). Each dependency requires verified integration. See [STATUS.md](../STATUS.md) for current work.

## Milestone 1 · Prove the overnight alarm

1. [#2](https://github.com/harshtandon6062/alarm-mcp/issues/2) **Ring a local alarm offline** (O). No blockers. Save a dated alarm with exact alarm access, hear it while locked and dismiss it without an account.
2. [#3](https://github.com/harshtandon6062/alarm-mcp/issues/3) **Pair Claude with one phone** (A). No blockers. Complete OAuth with a single-use code, phone approval, limited attempts and renewable installation-scoped access. Deny expired or rejected attempts.
3. [#4](https://github.com/harshtandon6062/alarm-mcp/issues/4) **Deliver a remote alarm** (A). Needs 1, 2. Accept set_alarm, persist it, wake the phone, fetch the change and return confirmation or a queued request ID after about ten seconds.
4. [#5](https://github.com/harshtandon6062/alarm-mcp/issues/5) **Survive a lost reply** (A). Needs 3. Replay a request across restarts, resend a saved confirmation and verify just one alarm exists. Look up the request through list_alarms.
5. [#6](https://github.com/harshtandon6062/alarm-mcp/issues/6) **Prove an unattended Claude run** (O). Needs 4. Record a scheduled run on a real locked phone, including renewal, audible ringing and recovery after a dropped confirmation. Flag any missing evidence.

**Gate M1** [#7](https://github.com/harshtandon6062/alarm-mcp/issues/7) requires 5 and its prerequisites. Run both milestone reviews, fix findings and verify before expanding scope.

## Milestone 2 · Complete the product

6. [#8](https://github.com/harshtandon6062/alarm-mcp/issues/8) **Create and edit from the main screen** (O). Needs M1. Deliver the empty state, clock dial, keyboard, date rollover, labels, sorted list, countdown and save feedback. Preserve the instant across time zones.
7. [#9](https://github.com/harshtandon6062/alarm-mcp/issues/9) **Control alarms locally** (O). Needs 6. Toggle, edit, swipe to delete and Undo. Preserve metadata and advance revisions for local changes.
8. [#10](https://github.com/harshtandon6062/alarm-mcp/issues/10) **Snooze and dismiss groups** (O). Needs M1. Show one dark ringing screen, labels, notification controls, volume snooze, Back behaviour, repeat snoozes and unattended timeout.
9. [#11](https://github.com/harshtandon6062/alarm-mcp/issues/11) **Recover alarms after reboot** (A). Needs 8. Restore future rings, including snoozes, and handle powered-off misses without late ringing.
10. [#12](https://github.com/harshtandon6062/alarm-mcp/issues/12) **Review and reuse past alarms** (O). Needs 7, 9. Show seven days of local Completed, Missed and Skipped outcomes, exclude cancellations and deletions, and copy only time and label on reuse.
11. [#13](https://github.com/harshtandon6062/alarm-mcp/issues/13) **Read the current alarm list** (O). Needs M1. Sync current alarms, revisions and authorship. Return a timestamp and stale warning when needed. Keep request outcomes separate.
12. [#14](https://github.com/harshtandon6062/alarm-mcp/issues/14) **Recognize existing commitments** (A). Needs 11. Validate metadata limits, match references across runs, preserve disabled state and distinguish a retry from fresh creation after deletion.
13. [#15](https://github.com/harshtandon6062/alarm-mcp/issues/15) **Update an alarm safely** (A). Needs 7, 8, 12. Rename, change metadata or reschedule using the expected revision. Reject stale edits and enforce the earlier deadline, including snoozes.
14. [#16](https://github.com/harshtandon6062/alarm-mcp/issues/16) **Cancel current or queued alarms** (A). Needs 8, 11. Withdraw unsent work, handle uncertain delivery, prevent out-of-order recreation and expire cancellation at the next scheduled ring.
15. [#17](https://github.com/harshtandon6062/alarm-mcp/issues/17) **Combine pending changes** (A). Needs 13, 14. Fold compatible edits into pending creations and handle supersession without losing authorization, deadlines or individual outcomes.
16. [#18](https://github.com/harshtandon6062/alarm-mcp/issues/18) **Retry delivery near deadlines** (A). Needs M1. Batch wake-ups per phone, adjust retry intervals, recover after restart and fetch on app contact. Stop on expiry or terminal outcomes.
17. [#19](https://github.com/harshtandon6062/alarm-mcp/issues/19) **Resolve late confirmations** (A). Needs 15, 16. Reconcile all operations, warn only on verified non-delivery, expire history after seven days and retain necessary replay protection.
18. [#20](https://github.com/harshtandon6062/alarm-mcp/issues/20) **Disconnect one assistant** (A). Needs 14. Revoke online or offline, discard its outstanding work, preserve other grants and existing alarms, and require new pairing.
19. [#21](https://github.com/harshtandon6062/alarm-mcp/issues/21) **Clear remote data after disconnection** (O). Needs 17, 18. Remove snapshots and unnecessary details after the final grant ends, verify local history survives and sync fresh data after pairing again.
20. [#22](https://github.com/harshtandon6062/alarm-mcp/issues/22) **Finish permissions and pairing guidance** (O). Needs M1. Guide first save or first connection, handle denied permissions, clear resolved banners and show copyable setup details, countdown and approval disclosures.
21. [#23](https://github.com/harshtandon6062/alarm-mcp/issues/23) **Finish appearance and Settings** (O). Needs 18, 20. Offer system, light and dark themes, connection activity, permissions links, help, reporting and policy links.

[Additional ticket #29](https://github.com/harshtandon6062/alarm-mcp/issues/29) **Share minimal alarm outcomes with the creating assistant**. Needs GitHub #9, #12, #14, #16 and #20. Keep Recent private. Apply grant isolation and due-time-based expiry.

**Gate M2** [#24](https://github.com/harshtandon6062/alarm-mcp/issues/24) requires plan items 10, 19 and 21, GitHub #29 and their prerequisites. Verify the complete product and resolve both reviews.

## Milestone 3 · Release readiness

22. [#25](https://github.com/harshtandon6062/alarm-mcp/issues/25) **Verify accessible device behaviour** (O). Needs M2. Exercise locked and unlocked controls, display sizes, accessibility, themes and permission changes on emulator and hardware. Fix observed regressions.
23. [#26](https://github.com/harshtandon6062/alarm-mcp/issues/26) **Verify isolation and recovery under failures** (A). Needs M2. Test multiple installations, revocation races, expired and reordered requests, redacted diagnostics, restart recovery and retry limits. Fix failures.
24. [#27](https://github.com/harshtandon6062/alarm-mcp/issues/27) **Prepare release and reviewer access** (O). Needs M2. Prepare signing and manual upload instructions, privacy disclosures and independent pairing steps. Verify reviewer requirements and document any external blockers.

**Gate M3** [#28](https://github.com/harshtandon6062/alarm-mcp/issues/28) requires 22–24. Run milestone reviews, then review the full integration branch against the baseline and specification. Verify fixes before closing issues. Keep publication separate from release preparation. Google Play precedes Claude directory submission.
