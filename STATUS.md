# Agent Alarm · 18 December 2026

**Duet is orchestrating** under Harsh's start message of 17 December. Check issue comments and labels for live assignments, claims and pauses before assigning work. A clone, routine or status question does not resume work.

Start from `integration/agent-alarm`. Read its actual HEAD with `git rev-parse HEAD` and confirm with `git ls-remote origin refs/heads/integration/agent-alarm`. Latest app merge is 2de74ea (#14). Main remains at 88a91e9.

## Verified on integration

15 of 28 sub-issues are integrated. Issues remain open until final review. Verify the history and test evidence when resuming.

- #2 9ade624, #3 0b2cb52 plus d918401 and Android wiring in 9ade624
- #4 149293e, #5 0c0a690, #6 ca086ef and #7 759028d (milestone 1 reviewed)
- #10 8fef4b5, #18 d72b8d8, #8 d5e0cc1, #22 a422e31 and #13 a02f67f plus d08ab30
- #9 118fdf5, merging draft PR #30 at 3fec2bb. Its tree is the tree tested by [Actions run 50184909167](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50184909167): 127 of 127 methods on the hosted API 36 Play emulator, including the real ten-minute timeout (10 min 26 s). [Evidence](docs/evidence/9.tsv) lists that run. The integration task repeated the local checks on 118fdf5: Android build, unit tests (7), lint (0 errors), test APKs, CI runner tests (14), Worker tests (73 pass, 3 skipped) and expiry tests (76).
- #11 0fa6339, merging draft PR #35 at c693a81. Its tree is the tree tested by [Actions run 50206437468](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50206437468), attempt 2: 132 of 132, including the ten-minute timeout and the real emulator restart pair. Attempt 1 on the same tree passed 131 of 132 (see known flaky tests). [Evidence](docs/evidence/11.tsv) lists attempt 2. The integration task repeated the Android build, unit tests (7), lint (0 errors), test APKs, CI runner tests (18) and discovery (132) on 0fa6339. The Worker is unchanged since 6a049af.
- #12 7a55363, merging draft PR #39 at da6c4f9. Its tree is the tree tested by [Actions run 50225818636](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50225818636): 138 of 138 on the first attempt, including the ten-minute timeout. [Evidence](docs/evidence/12.tsv) lists that run. The integration task repeated the Android build, unit tests (7), lint (0 errors), test APKs, CI runner tests (18) and discovery (138) on 7a55363. The Worker is unchanged. Cancellations in Recent stay untested until #16 is integrated.
- Bug #38 f4e8a5a, merging draft PR #46 at 90c330a onto 5bf3e34 through candidate draft PR #47. Cause: when an alarm stopped, the app released the sound first and cancelled the alarm's own vibration afterwards. After ten minutes of ringing, releasing the sound took 128 ms on the hosted emulator, and in that gap the phone vibrated with no sound, which `RingingTest` twice caught after the ten-minute stop. The fix ends the vibration before releasing the sound; the new unit test `AlarmOutputsTest` failed before the fix and passes after it, and no assertion changed. PR #46's own run (50226780569, 132/132) tested it on 6e8de78, before #12, so the integration task ran the exact merge: [Actions run 50234324904](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50234324904) passed 138 of 138 on the first attempt, including the ten-minute timeout (10 min 25 s). [Evidence](docs/evidence/38.tsv) lists that run. The integration task repeated the Android build, unit tests (8), lint (0 errors), test APKs, CI runner tests (18) and discovery (138) on f4e8a5a. The Worker is unchanged. #38 is a bug, not one of the 28 sub-issues.
- #14 2de74ea, merging draft PR #34 at d2acaf9 onto 14ef8b0 through candidate draft PR #48. It validates commitment references and their metadata, returns the existing alarm when a reference matches (even if disabled), and tells a retry from a fresh creation after deletion, following Harsh's C1 to C5 choices. PR #34's own run tested 37aec2a, before #38, so the integration task ran the exact merge: [Actions run 50242053337](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50242053337) attempt 2 passed 145 of 145, including the ten-minute timeout (10 min 24 s). Attempt 1 on the same tree passed 144 of 145: the app crashed in Compose while a test screen closed, during `DeliveryTest#aLostConfirmationIsSentAgainWithoutReceivingTheRequestAgain`, a test from #5 that #14 does not touch (see known flaky tests). That was the one re-run; no test or assertion changed. [Evidence](docs/evidence/14.tsv) lists attempt 2. The integration task repeated the Android build, unit tests (8), lint (0 errors), test APKs, CI runner tests (18) and discovery (145) on 2de74ea. Worker `npm test` passed (80 pass, 3 skipped); the real-time `npm run test:expiry` failed 82 of 83 on `refresh.test.js:278`, a flake from #13 that also fails on 14ef8b0 without #14 (see known flaky tests).

## Cloud workflow measurements (#9)

- A full emulator run takes about 53 minutes. A single-class probe takes 13 to 20 minutes. #9 used about 783 Actions minutes this month, roughly $4.70 of the $18 included.
- Unattended continuation worked through PR subscriptions and task reports.
- Android cmdline-tools 17093898 install SDK packages without a licence prompt. They recorded the standard `android-sdk-license`. Check the recorded licence after installing.

## Known flaky tests

Rerun before treating these as regressions. Never relax their assertions.

- `DeliveryTest#aConfirmationThatCannotBeSentIsRetriedWithoutAnotherWakeUp` failed once with a Compose teardown error, in attempt 1 of run 50206437468 on #11's tree. Code outside #11. Passed on the rerun.
- `DeliveryTest#aLostConfirmationIsSentAgainWithoutReceivingTheRequestAgain` failed once the same way (app crash in Compose `Preconditions.kt:26` while the activity closed, reported as an incomplete instrumentation suite), in attempt 1 of run 50242053337 on #14's merge. Test from #5, untouched by #14. Passed on the rerun. A separate task is investigating this Compose teardown crash.
- Worker `refresh.test.js:278` ("a read shares a request's wake-up and leaves its deadline and retries alone") fails intermittently under `npm run test:expiry` (real time) with 3 pushes where 2 are expected. It came with #13 and fails on 14ef8b0 too (1 of 3 runs of that file); the plain `npm test` run is unaffected. A separate task is fixing it.
- `devicetest.RestartRecoveryTest` (the restart pair) now waits up to five minutes for Android's boot broadcast to reach the app. It failed red before #11's fix existed, but it has not been seen failing without the fix since that wait was added, so the wait has not been re-checked against an unfixed app.

- On a freshly booted emulator the first one to three cases can time out. Seen only in single-class probes, such as `LocalAlarmTest#anAlarmStillRingsWhenAnotherRegistrationFailsOnRestart` and early `RingingTest` cases.
- `RingingTest#snoozingPostponesTheWholeGroupByTenMinutesAgainAndAgain` failed once, in the #9 task's run 13.
- `RingingTest#tenUnattendedMinutesStopTheGroupAndReportEachAlarmMissed` measured under 595 s once, in the #9 task's run 12.
- The runner's "Alarm sound played" line shows "not found" because Android's audio event log drops the player's start. It does not affect results.

## Product decisions and open questions

- Harsh decided on 18 December (decision A): never ring late after a reboot; mark the alarm Missed and notify with guidance to restore exact-alarm access; distinguish reboot from process restart; a ringing alarm may resume after a process restart if access remains; never crash when access is missing. #40 (draft PR #43) implements this, applies the same Missed and notice to an alarm that comes due while access is off without a restart, and covers the `RingingService` crash left after 5c29bee.
- Harsh approved the #16 cancellation choices (B1 to B4) and the #14 commitment choices (C1 to C5) on 18 December. The ticket tasks record them in their issues and docs.
- Still open for Harsh: alarms due after a restart but before the first unlock do not ring and are marked Missed after the unlock. Whether to support Direct Boot is his decision.

## Next work and decisions

- Integration order: #40 (draft PR #43) next, with a full emulator run on the exact merge with the current tip. #38 is understood and fixed on integration, which lifts Harsh's hold on #16 (draft PR #36). #14 is now integrated, so #16 needs the current tip merged into its branch and its own exact-merge run. With #14 in, #15 is eligible to start.
- #15 waits for #14. #20 waits for #16. #29 waits for #14, #16 and #20.
- Harsh approved minimal grant-specific outcomes. #14 owns reference identity, #12 establishes private history before #29 owns sharing and retention, and #24 depends on #29. Confirm how snooze affects expiry before implementing that edge case.
- Defer real-phone release checks to the feature-complete candidate. No deployment, spending, main merge or publication without Harsh's approval.
- Only the integration task edits this file, at acceptance or handoff. Use issue comments and labels for live assignments, checkpoints and pauses. Record active branch, base and tested SHA, next action, blockers and evidence. Use Git history and run results to resolve stale entries.
- Probe branches `cloud/9-probe`, `cloud/9-probe-localalarmtest` and `cloud/9-probe-devicetest-exactalarmaccesstest` remain. Their PRs #31, #32 and #33 are closed without merging. Debug branches `cloud/38-probe-fast`, `cloud/38-probe-real`, `cloud/38-probe-real2` (PRs #41, #42, #45) and `cloud/40-probe` (PR #44) also remain, closed without merging; tasks here cannot delete branches.
