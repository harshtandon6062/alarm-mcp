# Implementing Agent Alarm in the cloud

Harsh sets scope, priorities and approvals. Duet coordinates implementation and integration after an explicit start. T3 can advise or review on request. See [current status](../../STATUS.md), [product](../product.md), [ticket graph](../proposed-tickets.md), [tracker](issue-tracker.md) and [domain decisions](domain.md).

## Assign and recover

1. On start or recovery, check for a pause, existing tasks, branch tips, open issues, native dependencies, labels and Actions results. An open prerequisite counts when integrated and verified. Never assign the same work twice. Resume an existing branch after checking that its task has stopped.
2. Give each ticket one fresh cloud checkout and branch from a named integration commit, except when continuing saved work such as #9. Use stock Duet cloud tasks on Opus 5.5 high. Parallelize independent work, respecting the five-task ceiling. Serialize overlapping edits and integrations. Each machine sees only pushed work.
3. Follow the project skills under .claude/skills. One task replaces one local worktree. Duet starts separate tasks for implementation, integration and review. Do not rely on nested background agents, local paths or installing skills mid-session. Test one public behavior at a time through MCP, Android or the end-to-end flow. Demonstrate failure first and record independent expected results. Report missing evidence explicitly.
4. Push checkpoint commits to the assigned branch with issue references such as (#9). Avoid automatic closing keywords, force pushes and credentials. Record base, head, tests and gaps. Honor steering immediately. On pause, stop assigning work, checkpoint safely, and require explicit resumption. When a task reports, check for steering and advance eligible work within the authorized scope. If status writes fail, return the report to Harsh.
5. After five minutes without progress, diagnose and try one bounded recovery. Escalate a repeated stall or ten minutes without progress. A deliberate timeout test is expected work. Stop immediately on host instability. Report the last good step and what remains. Never relax a failing test to unblock a merge.

## Build and verify

Use JDK 17, Android SDK 36 and Node 22.19+ on cloud machines. Run the relevant commands from the repository root.

```sh
(cd worker && npm ci && npm test && npm run test:expiry)
(cd android && ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :devicetest:assembleDebug :app:testDebugUnitTest :app:lintDebug)
python3 ci/android-tests.py list
```

Use local fixtures only. See [Android](../../android/README.md) and [Worker](../../worker/README.md). Never run destructive instrumentation on a personal phone. Harsh handles account access and real-device testing.

## GitHub Actions

Use only after the owner confirms included minutes and a spending cap. Keep at most one emulator running across the project. Schedule one run at a time. Concurrent pending jobs can replace each other. Never count a skipped, missing or cancelled run as a pass.

The [workflow](../../.github/workflows/android-emulator.yml) must be present on the pushed ticket branch. Push to cloud/**, duet/** or t3/control-alarms-locally with a final commit message containing `[emulator-full]` for the complete run or `[emulator-editor]` for editor-only debugging. Other pushes skip the expensive job. A retry can use an empty marker commit. Verify that a run actually starts for that SHA. If the integration cannot trigger Actions, report the permission gap. No secrets are needed.

Use the disposable API 36 Google Play runner. The script expects one test per instrumentation call. It preserves paired restart phases and the assistant permission fixture, runs a local Worker and includes the real ten-minute timeout. Compare logs with the discovered inventory. Read logs and fix failures in the same task. Keep diagnostics free of personal data and credentials. Report minutes used.

## Integration and review

A dedicated integration task updates the candidate from the latest integration tip and reruns affected checks before acceptance. Resolve conflicts there. For a new combined tree, push a candidate branch with the marker and verify it before updating integration. Reuse evidence only for identical trees. Verify the remote tip has not advanced and use a normal non-force push. Verify the resulting tree and record the merge SHA and check links. Only one integration writer may operate. Update status and labels. Do not merge to main.

Milestone 1 passed. Complete #24 before milestone 3 and #28 before release. Use two fresh review tasks at each gate for standards and specification coverage. Keep findings separate, assign fixes to a fresh task and verify them. Review the whole integration against 88a91e9 and #1 at the final gate. Record results before closing tickets. Real-phone release checks remain mandatory. Obtain Harsh's approval for spending, deployment, main changes and publication.
