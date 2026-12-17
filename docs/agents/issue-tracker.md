# GitHub Issues

Track specifications and tickets in `harshtandon6062/alarm-mcp`. Before filing the first issue in a session, verify the target with `gh repo view --json nameWithOwner`. Only file issues in this repository.

- Publish a specification as a GitHub issue with `gh issue create --title "..." --body-file -`. Use a heredoc for multiline bodies.
- Look up numeric database IDs with `gh api repos/{owner}/{repo}/issues/<number> --jq .id`. Use issue numbers in URL paths and database IDs in request bodies.
- Create standard-sized vertical slices as sub-issues of the specification. After creating a ticket, use `gh api --method POST repos/{owner}/{repo}/issues/<spec-number>/sub_issues -F sub_issue_id=<ticket-database-id>`. If sub-issues are unavailable, start each ticket with `Part of #<spec-number>`.
- Read a ticket with `gh issue view <number> --json number,title,body,labels,comments`. Find work with `gh issue list --state open --label ready-for-agent`.
- Record native dependencies with `gh api --method POST repos/{owner}/{repo}/issues/<ticket-number>/dependencies/blocked_by -F issue_id=<blocker-database-id>`. If unavailable, list blockers in a `Blocked by: #<number>` line. For implementation, a blocker is satisfied when its work is integrated and verified, even while the issue is open. Verify the ticket reference in integration history and check the results before starting dependent work. Keep issues open through final review and fixes.
- Update labels with `gh issue edit <number> --add-label <label> --remove-label <old-label>`.
- Record the outcome with `gh issue comment <number> --body "..."` before closing with `gh issue close <number>`.

GitHub Issues define scope and ownership. Use draft PRs to `integration/agent-alarm` for checks and subscriptions. Link the issue without auto-closing it. Only the dedicated integration task may advance integration.
