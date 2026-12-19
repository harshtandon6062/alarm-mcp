# Milestone 2 standards review · #24

Independent static review of `759028d..3feb423`. These findings block passage pending reproduction, correction and hosted verification. The line numbers refer to the reviewed revision.

## High priority

1. **Access after revocation.** Worker commands.js lines 849–851 retain the grant across a refresh wait. Recheck it before returning data. Revoke one of two grants during a read, then publish a newer snapshot and verify only the remaining assistant sees it.
2. **Data returning after disconnect.** Worker connection.js lines 99–106 await body parsing after authorization. Check authorization at the write, including delayed uploads crossing a new pairing. Verify both snapshots and push registration.
3. **Premature cancellation confirmation.** Alarms.kt lines 459–462 save the removal answer before removing the alarm. DeliveryWorker.kt line 57 sends saved answers before fetching. Interrupt the operation between writes and verify restart completes removal before any confirmation, including after the deadline.
4. **Concurrent retries.** Worker commands.js lines 1154–1183 and 1570–1673 check request keys before refresh. Recheck the grant and key when saving. Exercise simultaneous retries and competing tools using one key with a stale snapshot.

## Reliability

5. **Interrupted edits.** Alarms.kt lines 376–388 and 641–642 can replace the Android ring before saving the change. Verify earlier and later local and remote edits interrupted immediately after registration. Reconcile the stored and scheduled time on restart.

The existing hosted suite passed on the reviewed tree. This review did not independently exercise a live connection.
