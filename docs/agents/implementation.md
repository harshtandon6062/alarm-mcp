# Implementing Agent Alarm in the cloud

Harsh sets scope, priorities and approvals. Duet coordinates implementation and integration after an explicit start. T3 can advise or review on request. See [current status](../../STATUS.md), [product](../product.md), [ticket graph](../proposed-tickets.md), [tracker](issue-tracker.md) and [domain decisions](domain.md).

## Assign and recover

1. On start or recovery, check for a pause, existing tasks, branch tips, open issues, native dependencies, labels and Actions results. An open prerequisite counts when integrated and verified. Never assign the same work twice. Before writing, check existing claims, post a claim with task ID, base SHA and branch, then re-read the comments. The earliest valid active claim wins. Stop on a duplicate. Mark the winner in-progress. A replacement needs Duet to confirm the old task has stopped and explicitly name its successor on the issue. Recover and verify pushed commits first.
2. Give each ticket one fresh cloud checkout and branch from a named integration commit, except when continuing saved work such as #9. Start with #9 alone. Then parallelize independent work within available credit. Finish #12 before #29. Serialize overlapping edits and integrations. Each machine sees only pushed work.
3. Include explicit reads of CLAUDE.md, AGENTS.md, STATUS.md, this workflow and relevant .claude/skills/<skill>/SKILL.md files in every task brief. The sandbox did not auto-load them. Follow skill techniques within this cloud workflow. One task replaces one local worktree. Duet starts separate tasks for implementation, integration and review. Do not rely on nested background agents, local paths or installing skills mid-session. Test one public behavior at a time through MCP, Android or the end-to-end flow. Demonstrate failure first and record independent expected results. Report missing evidence explicitly.
4. Push checkpoint commits to the assigned branch with issue references such as (#9). Avoid automatic closing keywords, force pushes and credentials. Record base, head, tests and gaps on the issue. Open a draft PR to integration and mark the ticket needs-integration when verified. Only a dedicated integration task may edit STATUS.md or push integration, including setup changes. Honor steering immediately. On pause, stop assigning work, checkpoint safely, and require explicit resumption. When a task reports, check for steering and advance eligible work within the authorized scope. If status writes fail, return the report to Harsh.
5. After five minutes without progress, diagnose and try one bounded recovery. Escalate a repeated stall or ten minutes without progress. A deliberate timeout test is expected work. Stop immediately on host instability. Report the last good step and what remains. Never relax a failing test to unblock a merge.

## Build and verify

Use Node 22.19+ on cloud machines. Worker-only tasks skip Android setup. For Android, select or install JDK 17 first (on Ubuntu, `sudo apt-get update && sudo apt-get install -y openjdk-17-jdk-headless`). Set JAVA_HOME to that JDK and prepend its bin directory to PATH. Use the Android command-line tools under ANDROID_HOME. If missing, install the official tools into `$ANDROID_HOME/cmdline-tools/latest`. Check license coverage for this machine with Harsh before accepting terms. Never automatically accept new agreements.

```sh
java -version
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
sdkmanager 'platform-tools' 'platforms;android-36' 'build-tools;36.0.0'
```

Run the relevant commands from the repository root.

```sh
(cd worker && npm ci && npm test && npm run test:expiry)
(cd android && ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :devicetest:assembleDebug :app:testDebugUnitTest :app:lintDebug)
python3 ci/android-tests.py list
```

Use local fixtures only. See [Android](../../android/README.md) and [Worker](../../worker/README.md). Never run destructive instrumentation on a personal phone. Harsh handles account access and real-device testing.

## GitHub Actions

Use only after the owner confirms included minutes and a spending cap. On a laptop, keep at most one emulator running. On GitHub's hosted runners each pull request gets its own run, so separate pull requests may run side by side (owner, Dec 17 2026). Within one pull request, schedule one run at a time, because a newer pending run replaces an older one. Never count a skipped, missing or cancelled run as a pass.

Open a same-repo draft PR from `cloud/**` or `duet/**` into `integration/agent-alarm`. Subscribe to PR checks for wake-up. The [workflow](../../.github/workflows/android-emulator.yml) reads one PR title marker on open, reopen or new commits. Use `[emulator-full]` for acceptance, `[emulator-editor]` for editor debugging or `[emulator-class:alarm.ControlTest]` for one discovered class. Changing the title alone does not run CI. Push a checkpoint or empty commit after setting the marker. Remove it before unrelated pushes. Verify the merge ref, tested tree, base and head. Report missing permissions or license prompts. No secrets are needed.

Use the disposable API 36 Google Play runner. The script expects one test per instrumentation call. It preserves paired restart phases and the assistant permission fixture, runs a local Worker and includes the real ten-minute timeout. `[emulator-full]` runs on seven emulators at once, one job per shard; each of the two ten-minute cases has a shard to itself, and cases that depend on each other stay together on one phone. Other markers run on one emulator. The `result` job checks that every planned case passed exactly once and fails otherwise, so read that check, not a single shard's. Each shard keeps a `report.tsv` artifact and `result` keeps the combined `android-report`, in the evidence format. Compare logs with the discovered inventory. Read logs and fix failures in the same task. Keep diagnostics free of personal data and credentials. Report minutes used. Before each case the runner answers Wait on another app's "isn't responding" dialog, which the emulator's own apps sometimes leave in front. A case that failed while another process stopped responding runs once more, and the log and run summary say why; a case that builds on the one before never does. Each shard keeps a `report.tsv` artifact and `result` keeps the combined `android-report`, in the evidence format. Compare logs with the discovered inventory. Read logs and fix failures in the same task. Keep diagnostics free of personal data and credentials. Report minutes used.

## Integration and review

A dedicated integration task updates the candidate from the latest integration tip and reruns affected checks before acceptance. Resolve conflicts there. For a new combined tree, open a marked draft PR for the candidate and verify it before updating integration. Reuse evidence only for identical trees. Verify the remote tip has not advanced and use a normal non-force push. Verify the resulting tree and record the merge SHA and check links. Only one integration writer may operate. To avoid a second full run, have the integration task prepare STATUS.md on the candidate branch before requesting final checks, after the ticket owner hands off. Record the actual acceptance SHA on the issue and mark integrated. Do not merge to main.

Milestone 1 passed. Complete #24 before milestone 3 and #28 before release. Use two fresh review tasks at each gate for standards and specification coverage. Keep findings separate, assign fixes to a fresh task and verify them. Review the whole integration against 88a91e9 and #1 at the final gate. Record results before closing tickets. Real-phone release checks remain mandatory. Obtain Harsh's approval for spending, deployment, main changes and publication.

## Recovery handoff · 19 December

Harsh requested GitHub Actions for all testing. Keep builds, Worker tests, runner tests, lint and instrumentation off the laptop. The commands above describe what runs on hosted runners. On a same-repository draft PR to integration, include `[worker]` for both Worker suites or `[android-checks]` for runner tests, Android builds, unit tests and lint. The existing `[emulator-full]` marker also selects both groups. Set markers before opening, reopening or pushing. A title change alone does not start checks. Verify each expected job ran on the candidate tree.
