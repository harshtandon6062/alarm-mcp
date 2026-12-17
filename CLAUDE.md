# Agent Alarm

Start with `integration/agent-alarm`. The original `main` branch is a planning baseline. Use the assigned branch for ticket work. Check the current Git history before relying on this handoff. Reading the repository does not authorize implementation, deployment, or a merge to main.

Read [AGENTS.md](AGENTS.md), [glossary](GLOSSARY.md), [product decisions](docs/product.md), [active ADRs](docs/adr), [command examples](docs/command-examples.md) and the [ticket graph](docs/proposed-tickets.md). ADR 0004 supersedes 0003. See [GitHub specification #1](https://github.com/harshtandon6062/alarm-mcp/issues/1) and its sub-issues. Open issues can already be integrated because closure follows final review.

## Handoff on 17 December 2026

The integrated code at `d08ab30` includes #2 through #8, #10, #13, #18 and #22. Milestone 1 passed. See the [Android checks](android/README.md) and [Worker checks](worker/README.md). Live deployments may lag the source.

Ticket #9 is separate on `t3/control-alarms-locally` at `a102a61`, based on `a02f67f`. The laptop froze after 112 of 126 emulator checks passed. Reconcile the list refresh from #13 and verify the 14 unfinished tests and affected behaviour before integration. Never run the automated device suite on a personal phone. It can change permissions, clear data and set a test PIN.

The owner approved limited outcome sharing for #14. See the product document. Cloud orchestration is still under discussion. Check the current assignment before launching tasks. If the local workflow calls for unavailable worktrees or subagents, report that limitation.

## Skills

The six project skills under [.claude/skills](.claude/skills) are copies from Matt Pocock's [skills repository](https://github.com/mattpocock/skills), under its [MIT license](.claude/skills/LICENSE). If automatic discovery is unavailable, read the relevant SKILL.md and referenced files directly. Keep credentials, signing material, live configuration and device identifiers out of Git.
