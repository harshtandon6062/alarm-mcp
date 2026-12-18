# Agent Alarm · 18 December 2026

**Duet is orchestrating** under Harsh's start message of 17 December. Check issue comments and labels for live assignments, claims and pauses before assigning work. A clone, routine or status question does not resume work.

Start from `integration/agent-alarm`. Read its actual HEAD with `git rev-parse HEAD` and confirm with `git ls-remote origin refs/heads/integration/agent-alarm`. Latest app merge is 0fa6339 (#11). Main remains at 88a91e9.

## Verified on integration

13 of 28 sub-issues are integrated. Issues remain open until final review. Verify the history and test evidence when resuming.

- #2 9ade624, #3 0b2cb52 plus d918401 and Android wiring in 9ade624
- #4 149293e, #5 0c0a690, #6 ca086ef and #7 759028d (milestone 1 reviewed)
- #10 8fef4b5, #18 d72b8d8, #8 d5e0cc1, #22 a422e31 and #13 a02f67f plus d08ab30
- #9 118fdf5, merging draft PR #30 at 3fec2bb. Its tree is the tree tested by [Actions run 50184909167](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50184909167): 127 of 127 methods on the hosted API 36 Play emulator, including the real ten-minute timeout (10 min 26 s). [Evidence](docs/evidence/9.tsv) lists that run. The integration task repeated the local checks on 118fdf5: Android build, unit tests (7), lint (0 errors), test APKs, CI runner tests (14), Worker tests (73 pass, 3 skipped) and expiry tests (76).
- #11 0fa6339, merging draft PR #35 at c693a81. Its tree is the tree tested by [Actions run 50206437468](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50206437468), attempt 2: 132 of 132, including the ten-minute timeout and the real emulator restart pair. Attempt 1 on the same tree passed 131 of 132 (see known flaky tests). [Evidence](docs/evidence/11.tsv) lists attempt 2. The integration task repeated the Android build, unit tests (7), lint (0 errors), test APKs, CI runner tests (18) and discovery (132) on 0fa6339. The Worker is unchanged since 6a049af.

## Cloud workflow measurements (#9)

- A full emulator run takes about 53 minutes. A single-class probe takes 13 to 20 minutes. #9 used about 783 Actions minutes this month, roughly $4.70 of the $18 included.
- Unattended continuation worked through PR subscriptions and task reports.
- Android cmdline-tools 17093898 install SDK packages without a licence prompt. They recorded the standard `android-sdk-license`. Check the recorded licence after installing.

## Known flaky tests

Rerun before treating these as regressions. Never relax their assertions.

- `DeliveryTest#aConfirmationThatCannotBeSentIsRetriedWithoutAnotherWakeUp` failed once with a Compose teardown error, in attempt 1 of run 50206437468 on #11's tree. Code outside #11. Passed on the rerun.
- `devicetest.RestartRecoveryTest` (the restart pair) now waits up to five minutes for Android's boot broadcast to reach the app. It failed red before #11's fix existed, but it has not been seen failing without the fix since that wait was added, so the wait has not been re-checked against an unfixed app.

- On a freshly booted emulator the first one to three cases can time out. Seen only in single-class probes, such as `LocalAlarmTest#anAlarmStillRingsWhenAnotherRegistrationFailsOnRestart` and early `RingingTest` cases.
- `RingingTest#snoozingPostponesTheWholeGroupByTenMinutesAgainAndAgain` failed once, in the #9 task's run 13.
- `RingingTest#tenUnattendedMinutesStopTheGroupAndReportEachAlarmMissed` measured under 595 s once, in the #9 task's run 12.
- The runner's "Alarm sound played" line shows "not found" because Android's audio event log drops the player's start. It does not affect results.

## Open product questions for Harsh

- When Android redelivers a ring request for an alarm that is still due while exact-alarm access is off, `RingingService` still throws at `startForeground` with the `SYSTEM_EXEMPTED` type. 5c29bee fixed the snoozed and already-rung cases only. How the app should behave here is Harsh's decision. Do not change it without that decision.
- Alarms that come due after a phone restart but before the first unlock do not ring. They are marked Missed after the unlock. Whether the app should support Direct Boot so they ring is Harsh's decision.
- Alarms that come due while exact-alarm access is off, with no restart, are not marked Missed. How they should be reported is Harsh's decision.

## Next work and decisions

- #12 is now eligible (#9 and #11 integrated). #14 (draft PR #34) and #16 (draft PR #36) are held for Harsh's product decisions. Do not integrate them until he answers.
- #15 waits for #14. #20 waits for #16. #29 waits for #12, #14, #16 and #20.
- Harsh approved minimal grant-specific outcomes. #14 owns reference identity, #12 establishes private history before #29 owns sharing and retention, and #24 depends on #29. Confirm how snooze affects expiry before implementing that edge case.
- Defer real-phone release checks to the feature-complete candidate. No deployment, spending, main merge or publication without Harsh's approval.
- Only the integration task edits this file, at acceptance or handoff. Use issue comments and labels for live assignments, checkpoints and pauses. Record active branch, base and tested SHA, next action, blockers and evidence. Use Git history and run results to resolve stale entries.
- Probe branches `cloud/9-probe`, `cloud/9-probe-localalarmtest` and `cloud/9-probe-devicetest-exactalarmaccesstest` remain. Their PRs #31, #32 and #33 are closed without merging.
