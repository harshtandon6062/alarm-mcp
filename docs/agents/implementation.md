# Implementing Agent Alarm

Use Matt Pocock’s installed skills. Obtain explicit approval before deviating. Use the shared glossary, current ADRs and product decisions. ADR 0004 supersedes 0003.

## Preparation

Use to-spec after planning approval. Use to-tickets to propose standard-sized, independently verifiable vertical slices. Show the numbered dependency graph for approval before filing GitHub sub-issues. After approval and publication use handoff to start a fresh T3 orchestration thread. Verify the environment, including Android Studio, SDK, Google Play emulator and a real Android phone. Ensure the project instructions and shared decisions are present in a committed baseline before creating worktrees. Agree on shared command examples before parallel coding.

## Execution

Use implement-spec with GPT-6.3 Astra coordinating. Delegate hands-on work including debugging. Rank implementation tickets by difficulty across the spec. Give the harder half to GPT-6.3 Astra and the remainder to Claude Opus 5.5. Use a fresh agent, branch and worktree per ticket based on the integration branch. Run tdd one observable behaviour at a time. Use wizard for human-only setup and keep secrets out of the repository.

Launch every initially unblocked ticket and start each newly unblocked ticket immediately after its prerequisites are integrated and verified. Coordinate expensive builds and emulator use. Implementers incorporate the latest integration branch before reporting completion. Dedicated merger agents integrate changes one at a time and verify the result. Reference issue numbers in commits without automatic closing keywords. Keep main unchanged during implementation until final approval.

## Recovery

Use native T3 auto-resume. At the first real usage limit verify delegated recovery. Preserve worktrees and unfinished edits. On resume reconcile GitHub dependencies, integration commits, checks, T3 threads and worktrees. Continue interrupted work in the original thread and worktree only after checking it has not resumed or completed. Avoid duplicate assignments, separate progress files and scheduled reminders by default. Escalate unsupported recovery before changing strategy.

## Reviews

Prove unattended delivery first, then complete v1, then validate release readiness. At each milestone run code-review with fresh parallel reviewers against the milestone scope. Resolve findings and verify fixes before unlocking the next milestone. Also review the entire integration branch against the original baseline and full specification. Use Astra for standards and Opus for specification coverage. Delegate final fixes to a fresh implementer and rerun checks. Record outcomes and close tickets only after final review and fixes per the [tracker conventions](issue-tracker.md). Report the integration branch and clean up completed implementation worktrees.
