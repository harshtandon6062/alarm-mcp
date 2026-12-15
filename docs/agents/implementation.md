# Implementing Agent Alarm

Use Matt Pocock’s installed skills. Obtain explicit approval before deviating. Use the shared glossary, current ADRs and product decisions. ADR 0004 supersedes 0003.

## Preparation

Use to-spec after planning approval. Use to-tickets to propose standard-sized, independently verifiable vertical slices. Show the numbered dependency graph for approval before filing GitHub sub-issues. After approval and publication use handoff to start a fresh T3 orchestration thread. Verify the environment, including Android Studio, SDK, Google Play emulator and a real Android phone. Ensure the project instructions and shared decisions are present in a committed baseline before creating worktrees. Agree on shared command examples before parallel coding.

## Execution

Use implement-spec with GPT-6.3 Astra coordinating. Delegate hands-on work including debugging. Rank implementation tickets by difficulty across the spec. Give the harder half to GPT-6.3 Astra and the remainder to Claude Opus 5.5. Use a fresh agent, branch and worktree per ticket based on the integration branch. Run tdd one observable behaviour at a time. Use wizard for human-only setup and keep secrets out of the repository.

Launch every initially unblocked ticket and start each newly unblocked ticket immediately after its prerequisites are integrated and verified. Coordinate expensive builds and emulator use. Implementers incorporate the latest integration branch before reporting completion. Dedicated merger agents integrate changes one at a time and verify the result. Reference issue numbers in commits without automatic closing keywords. Keep main unchanged during implementation until final approval.

## Early parallel work

The owner approved starting independent work before the first review. Keep GitHub blockers as integration requirements. Use the following exceptions for starting work in isolated branches. Do not merge these milestone 2 branches until #7 passes.

- Once #2 and #3 are integrated and verified, start #4 alongside #8 (list and editor), #10 (ringing and snooze) and #22 (permission and pairing guidance). Give #4 priority for changes to scheduling and delivery. Keep #8 focused on the editor and list, #10 on ringing, and #22 on access prompts and connection screens. Coordinate shared Android entry points at merge time.
- Once #4 and #5 are integrated and verified, start #13 (current list) and #18 (delivery retries) alongside #6. Keep #6 on the milestone 1 build. Changes to request lookup and delivery must retain the tested #5 behaviour.
- Use one worktree per ticket. Serialize Android builds and emulator sessions with `flock /tmp/agent-alarm-gradle.lock`, releasing it between checks. Use software graphics with Vulkan disabled and KVM enabled. Give milestone 1 tests priority. Before each early branch merges, incorporate the reviewed integration tip and rerun affected checks.

## Escalation

Include these instructions in every delegation. Bound network operations and builds. After five minutes without measurable progress, check the cause and attempt one safe recovery, preserving downloads and edits. If the retry stalls, ten minutes pass without progress, or human access is required, report the blocker immediately through a parent-visible question or handback. Include the last successful step, evidence, attempted recovery and independent work still possible. Report host instability immediately and stop the affected operation. A planned timed test or waiting for the shared emulator lock is distinct from a stalled process.

## Recovery

Use native T3 auto-resume. At the first real usage limit verify delegated recovery. Preserve worktrees and unfinished edits. On resume reconcile GitHub dependencies, integration commits, checks, T3 threads and worktrees. Continue interrupted work in the original thread and worktree only after checking it has not resumed or completed. Avoid duplicate assignments, separate progress files and scheduled reminders by default. Escalate unsupported recovery before changing strategy.

## Reviews

Prove unattended delivery first, then complete v1, then validate release readiness. At each milestone run code-review with fresh parallel reviewers against the milestone scope. Resolve findings and verify fixes before unlocking the next milestone. Also review the entire integration branch against the original baseline and full specification. Use Astra for standards and Opus for specification coverage. Delegate final fixes to a fresh implementer and rerun checks. Record outcomes and close tickets only after final review and fixes per the [tracker conventions](issue-tracker.md). Report the integration branch and clean up completed implementation worktrees.
