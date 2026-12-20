# Agent Alarm

Start with `integration/agent-alarm`. The original `main` branch is a planning baseline. Use the assigned branch for ticket work. Check the current Git history before relying on this handoff. Reading the repository does not authorize implementation, deployment, or a merge to main.

Read [AGENTS.md](AGENTS.md), [glossary](GLOSSARY.md), [product decisions](docs/product.md), [active ADRs](docs/adr), [command examples](docs/command-examples.md), the [ticket graph](docs/proposed-tickets.md) and the [roadmap](docs/roadmap.md), which keeps deferred work apart from current release requirements. ADR 0004 supersedes 0003. See [GitHub specification #1](https://github.com/harshtandon6062/alarm-mcp/issues/1) and its sub-issues. Open issues can already be integrated because closure follows final review.

## Cloud handoff

Read [STATUS.md](STATUS.md) and the [cloud workflow](docs/agents/implementation.md) before assigning work. Check that this is the named integration or ticket branch. The default branch contains only the planning baseline. Every task must explicitly read these instructions and relevant skill files after checkout. Claim the issue before writing. Only the dedicated integration task may update STATUS.md or push integration.

Use JDK 17, Android SDK 36 and Node 22.19+. Read the [Android checks](android/README.md) and [Worker checks](worker/README.md). Use only disposable hosted runners for instrumentation. Never run these tests on a personal phone. They change permissions, clear data and set a test PIN. Live deployments may lag the source.

## Skills

The six project skills under [.claude/skills](.claude/skills) are copies from Matt Pocock's [skills repository](https://github.com/mattpocock/skills), under its [MIT license](.claude/skills/LICENSE). Always read the relevant SKILL.md and referenced files directly. Keep credentials, signing material, live configuration and device identifiers out of Git.
