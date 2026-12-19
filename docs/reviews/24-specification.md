# Milestone 2 specification review · #24

Independent review of `759028d..3feb423` and the changes through `165b6db`. All four prerequisites (#12, #21, #23 and #29) are integrated. Passage remains blocked pending verification.

## Findings

1. **Duplicate creation after an earlier move.** In Worker commands.js, folding a move into an unsent creation shortens its delivery deadline. Housekeeping uses that deadline to discard the creation key. Set an alarm for day 30, move it to day 1 before delivery, confirm it and replay the initial key on day 9. The day 30 request is still valid and must not produce another alarm. Preserve the original replay window independently of the delivery deadline.
2. **Expired details can remain while offline.** Housekeeping runs on contact. The scheduled handler currently considers retries and alarm outcomes but omits request cleanup. Verify that storage discards unnecessary payloads at expiry and clears history after seven days even without a push token or subsequent client calls.
3. **Request status remains visible too long.** The day-eight case in reconcile.test.js expects full status for an alarm still in the future. #19 requires request lookup to become unavailable after seven days. Keep sufficient protection against duplicate execution through the valid replay window. This is separate from #29, where the creating assistant can see the alarm outcome for seven days after the final scheduled ring.

## Evidence and remaining proof

- [Integration evidence](../evidence/19-21-29.tsv) covers 212 emulator cases, including Android and MCP via the local Worker and final snooze expiry. The Worker expiry suite passed 144 cases on the integration base.
- [Milestone 1 live checks](../../android/README.md#unattended-claude-runs-6) covered unattended Claude scheduling, locked-phone ringing and token renewal. Lost acknowledgement recovery needed manual reopening. Those checks predate the complete product.
- Verify the final fixes on hosted CI. Record a feature-complete live connection check with Harsh before passing #24. No live deployment or device changes are authorized by this report.
