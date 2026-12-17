# Triage labels

Each skill role uses the same label in GitHub Issues.

| Label | Meaning |
| --- | --- |
| `needs-triage` | Awaiting initial assessment |
| `needs-info` | Waiting for clarification |
| `ready-for-agent` | Fully specified for independent agent implementation |
| `ready-for-human` | Requires human involvement |
| `wontfix` | Intentionally declined |

## Cloud progress

Keep the five triage labels. Use at most one additional progress label per ticket. An eligible unclaimed ticket has no progress label. Check dependencies before assigning it.

- `in-progress` means one task owns the ticket.
- `needs-integration` means the branch awaits integration checks.
- `integrated` means merged and verified, still open for final review.
- `blocked` means a prerequisite or external decision is missing. Remove it when the dependency is verified.

The parent specification is not an implementation assignment.
