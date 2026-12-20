# Agent Alarm for Android

Needs JDK 17 and the Android 36 SDK, with `ANDROID_HOME` set or `sdk.dir` in `local.properties`.

```sh
./gradlew assembleDebug
./gradlew connectedDebugAndroidTest
```

The instrumented tests use a Google Play API 36 emulator. They change exact alarm access, set and remove a screen lock PIN, move the clock, and clear the app's data, so do not run them on a phone in use. Uninstall the app first: one test needs exact alarm access to start denied. Remove any `adb reverse` for port 8787, which the pairing tests use.

Tests that withdraw exact alarm access live in `devicetest`, outside the app's process, because Android kills the app when access is withdrawn.

Debug builds pair with the [local Worker](../worker/README.md) at `http://127.0.0.1:8787` after `adb reverse tcp:8787 tcp:8787`. Release builds need `-PworkerOrigin=https://…`, the four page addresses and the release `firebase.xml`, and stop before compiling without them, unless `-PallowMissingReleaseValues=true` marks a local test build (#118, see [signing and upload](../docs/release/signing-and-upload.md#release-build)).

## Checking permissions and pairing (#22)

Install the debug APKs for the app, its instrumentation tests and `devicetest`. Run
`pairing.ApprovalTest` and `pairing.PairingScreenTest` without forwarding port 8787.
Run `devicetest.ExactAlarmAccessTest` and `devicetest.PermissionGuidanceTest` with the
`com.harshtandon.alarmmcp.devicetest/androidx.test.runner.AndroidJUnitRunner` runner.

For assistant alarm recovery, first run the [local delivery check](#local-delivery-check).
After it confirms the Airport alarm, stop the driver and remove port forwarding. Keep
the app data and alarm intact. Run the following on the same disposable emulator.

```sh
adb -s emulator-5554 shell am instrument -w -e assistantAlarm true \
  -e class com.harshtandon.alarmmcp.devicetest.AssistantAlarmAccessTest \
  com.harshtandon.alarmmcp.devicetest/androidx.test.runner.AndroidJUnitRunner
```

The check withdraws access and verifies that Android removes the ring. Allowing access
again must restore one ring at the confirmed time, even after reopening the app offline.
`alarm.AlarmDeliveryTest` separately checks that an interrupted registration and a
confirmed alarm each reach Android once and retain their own receipts.

`alarm.SnoozeTest` checks that returned access restores a snoozed alarm once at its snoozed
time, that one failed restore leaves the others scheduled, and that an alarm that came due
without access is not registered late. `ExactAlarmAccessTest` repeats the snooze check with
Android's own schedule. An alarm that came due without access moves to Recent as Missed
(#40); see "Alarms missed without exact alarm access (#40)" below.

| Behaviour | Test method |
| --- | --- |
| Explain each missing permission in turn on the first save, after a blocked save is fixed | `PermissionGuidanceTest#theFirstSaveExplainsEachMissingPermissionInTurn` |
| Keep the alarm when an optional permission is declined, and explain the limitation once | `PermissionGuidanceTest#decliningNotificationsKeepsTheAlarmAndExplainsTheLimitationOnce`, `PermissionGuidanceTest#decliningFullScreenAccessKeepsTheAlarmAndExplainsTheLimitationOnce` |
| Explain missing permissions before the first connection | `PermissionGuidanceTest#theFirstConnectionExplainsMissingPermissionsBeforePairing` |
| Show the banner while a saved alarm cannot ring, and clear it once fixed | `ExactAlarmAccessTest#aBannerOffersTheFixWhileASavedAlarmCannotRing` |
| Restore saved, snoozed and assistant alarms once when access returns | `ExactAlarmAccessTest#allowingExactAlarmsAgainWithTheAppClosedRestoresASavedAlarmOnce`, `ExactAlarmAccessTest#aSnoozedAlarmIsRestoredAtItsSnoozedTimeOnce`, `AssistantAlarmAccessTest` |
| Never ring late for an alarm that came due without access | `ExactAlarmAccessTest#anAlarmThatCameDueWithoutAccessDoesNotRingLate` |
| Report an alarm that came due without access as missed, with the fix, without opening the app | `ExactAlarmAccessTest#anAlarmThatComesDueWithoutAccessIsReportedMissedWithTheFix` |
| Withdrawing access while an alarm rings reports it missed and does not crash | `ExactAlarmAccessTest#withdrawingAccessWhileAnAlarmRingsReportsItMissedWithoutACrash` |
| Say an edit was not saved without access, keep what was typed, and save it after the fix | `ExactAlarmAccessTest#anEditWithoutAccessIsKeptUntilThePersonAllowsItAndSavesAgain` |
| Copy controls, countdown, expiry, regeneration, Allow, Cancel and lost replies | `PairingScreenTest` |

Run on 17 December 2026 at `8fe0815` on the API 36 software emulator. That build combines
this work with #8, #10 and #18.

| Suite | Passed |
| --- | ---: |
| ExactAlarmAccessTest | 5 of 5 |
| PermissionGuidanceTest | 4 of 4 |
| AssistantAlarmAccessTest | 1 of 1 |
| PairingScreenTest | 8 of 8 |
| ApprovalTest and ConnectAssistantTest | 3 of 3 |
| AlarmDeliveryTest, SnoozeTest and EditTest | 19 of 19 |
| DeliveryTest, with the local driver | 12 of 12 |
| RingingTest, without the ten-minute timeout test | 7 of 7 |
| LocalAlarmTest | 8 of 8 |
| CreateAndEditAlarmTest | 21 of 21 |
| Pairing with the local Worker through OAuth, MCP initialization and the banner (script) | 1 of 1 |

`lintDebug` reported no errors. `RegistrationTest` passed on the JVM.

The tests for restoring a snooze, continuing after one snooze fails to restore, and reporting
an edit made without access failed on the JVM with Android stubs before their fixes. The
device tests were not run without the behaviour they check, except for the first restore and
banner tests, which failed on an earlier build.

Every permission and pairing screen, the banner and the editor's messages were checked in
light appearance, dark appearance and at 200% text. No text was cut off, contrast was
readable, and every control was visible or could be reached by scrolling. The list still
showed "Next alarm in…" below the banner, which #9 has since fixed. TalkBack, versions before
Android 16 and a physical phone have not been tested.

## Checks for #2

Run on 15 December 2026 on an API 36 Google Play emulator with software graphics and the en-US 12-hour clock.

| Behaviour | Check | Result |
| --- | --- | --- |
| Save a future date and time without signing in | Instrumented | Pass |
| Refuse a time that has passed | Instrumented | Pass |
| Block saving without exact alarm access and open the Android setting that fixes it | Instrumented | Pass |
| Ring at the selected time on a PIN-locked phone, with the screen on, sound and vibration | Instrumented | Pass |
| Dismiss without unlocking, stopping sound and vibration | Instrumented | Pass |
| Keep the alarm, and still offer Dismiss in the open app, when notifications are declined | Instrumented | Pass |
| Ring and dismiss in airplane mode after the app's process was killed | Manual script | Pass |
| Pair with the local Worker, from code to MCP initialization | Manual script | Pass |

Sound and vibration were read from Android's player and vibrator state, not heard or felt. A physical phone has not been tested.

## Ringing, snooze and missed alarms (#10)

Alarms that ring together share one sound, dark screen and notification. `RingingTest` creates them as assistant requests to check that their receipts never change. It moves the emulator's clock to reach each snooze. The timeout test waits ten real minutes.

A new phone chooses its default alarm, ringtone and notification sounds only after it has scanned its own sounds, which on the hosted emulator takes a minute or two after its first start. Until then Android reports no default sound, so the first alarm used to ring with no sound at all. When no default sound plays, the app now plays its own short beeps (`res/raw/fallback_alarm.wav`, four 880 Hz beeps generated for this app), and logs that it did (#66). `RingingTest#anAlarmRingsAloudBeforeThePhoneHasChosenItsDefaultSounds` removes the three defaults to check this.

When an alarm stops, the app ends the vibration before it releases the sound (#38). After ten minutes of ringing, releasing the sound once took 128 ms on the hosted emulator, and in that gap the phone vibrated with no sound. That is why `RingingTest` twice found vibration after the ten-minute stop.

The ten unattended minutes count from when the alarm first started ringing, even if Android stops and restarts the app while it rings (#119). The app keeps each ringing alarm's start on the clock that counts from the phone's start, which changing the time does not move, and forgets it when the alarm stops ringing. `devicetest.RestartWhileRingingTest` ends the app's process three minutes into a ring and checks that the alarm still stops, and is reported missed, ten minutes after its first ring. It waits ten real minutes and has a phone of its own in a full run.

| Behaviour | Result |
| --- | --- |
| Show every label on one screen with one sound, and dismiss all without unlocking | Pass |
| Postpone the whole group by ten minutes, three times in a row, and ring again together | Pass |
| Keep snoozed alarms in the list, marked Snoozed with their next ring | Pass |
| Snooze a locked phone with either volume button | Pass |
| Keep ringing with the controls available after Back | Pass |
| Snooze all and Dismiss all from the notification over another app | Pass |
| Keep the ringing screen dark in light appearance | Pass |
| Stop after ten unattended minutes and post a missed-alarm notification for each | Pass |
| Leave request receipts unchanged after a snooze, dismissal or miss | Pass |
| Keep a snooze and its receipt after a restart, without registering the alarm again | Pass |
| Snooze an alarm whose registration was interrupted before it rang | Pass |
| Keep an alarm unsnoozed when Android rejects its next ring, and still snooze the others | Pass |

Run on 17 December 2026 at `d11100a`, which includes milestone 1, on the API 36 software emulator. `SnoozeTest` covers the last three rows with private storage and a controlled clock and scheduler. It simulates a restart by reopening the saved state.

| Suite | Passed |
| --- | ---: |
| SnoozeTest | 3 of 3 |
| RingingTest, including ten real minutes unattended | 8 of 8 |
| AlarmDeliveryTest | 8 of 8 |
| DeliveryTest | 9 of 9 |
| LocalAlarmTest | 8 of 8 |
| ApprovalTest and ConnectAssistantTest | 3 of 3 |

All 39 ran in one session from 10:36:43 to 10:54:34 IST, with host audio disabled and the charger connected. Package temperature peaked at 98 °C and available memory fell to 7.23 GiB. The only kernel message was a single KVM `Unhandled WRMSR` at boot. `lintDebug` reported no errors.

The tests for group labels, snoozing, volume buttons, notification snoozing and a rejected snooze failed before their part of the change. `LocalAlarmTest#anAlarmStillRingsWhenAnotherRegistrationFailsOnRestart` failed after the plain merge with milestone 1 and passed once the service rang every alarm the receiver confirmed. The Back, dark screen, receipt, restart and interrupted registration checks never failed, and the timeout test was not run without the timeout.

A snooze lasts ten minutes from the moment it is chosen. Volume buttons snooze only while the ringing screen is showing. If exact alarm access is withdrawn or Android rejects the next ring, Snooze leaves that alarm ringing because it could not ring again on time. The ringing service handling a partly snoozed group has not been tested.

Completed and missed alarms are saved on the phone with only their ID, time, label and outcome. Entries older than seven days are removed when the next alarm ends. Nothing shows them until #12. Restoring snoozes after a reboot is tracked in #11. A physical phone has not been tested.

## Creating and editing alarms (#8)

The editor opens on the clock dial. Tests that type a time first select "Switch to text input mode for the time input". `CreateAndEditAlarmTest` sets the emulator's zone so that it is about noon, switches the 12- or 24-hour setting in one test, and restores both.

| Behaviour | Test method |
| --- | --- |
| Empty list guidance and add button | `theEmptyListSaysHowToAddAnAlarmOrConnectAnAssistant` |
| Fixed add button that never hides the last alarm | `theAddButtonStaysPutAndNeverHidesTheLastAlarm` |
| Order, Today or Tomorrow, and time until the next alarm | `alarmsAreListedBySoonestRingWithTheirDayAndTheTimeUntilTheNextOne` |
| Dial in 12 hours | `theClockDialSetsTheTimeInThe12HourClock` |
| Dial and keyboard in 24 hours | `theClockDialAndKeyboardFollowThe24HourClock` |
| Resolved date, with a passed time set for tomorrow | `aTimeStillAheadIsSetForTodayAndAPassedTimeRollsForwardToTomorrow` |
| Optional label, kept after a restart | `anOptionalLabelIsShownWithItsAlarm`, `anAlarmIsStillListedWithItsLabelAfterTheAppRestarts` |
| Label limit of 100 characters | `aLabelOver100CharactersMustBeShortenedBeforeSaving` |
| Time remaining after saving | `savingConfirmsHowLongUntilTheAlarmRings` |
| Same ringing instant after a zone change, with the list or editor open | `changingThePhoneZoneMovesTheLocalTimeAndKeepsTheRingingInstant`, `anEditorLeftOpenAcrossAZoneChangeKeepsTheRingingInstant` |
| Edit, cancel, and recreate the screen mid-edit | `tappingAnAlarmEditsItInPlace`, `cancellingLeavesAnAlarmAsItWas`, `anUnsavedAlarmSurvivesTheScreenBeingRecreated` |
| A repeated assistant request leaves a manual edit alone | `aRepeatedRequestDoesNotUndoAManualEdit` |
| Order, time and countdown of a snoozed alarm use its next ring | `aSnoozedAlarmIsListedAndCountedDownByItsNextRing` |
| Editing a snoozed alarm starts at its next ring. A new time ends the snooze and a new label alone does not ([changed in #9](#controlling-alarms-9)) | `renamingASnoozedAlarmKeepsItsSnoozeAndItsOwnTime`, `aNewTimeForASnoozedAlarmReplacesTheSnooze`, `EditTest#editingEndsTheSnoozeAndKeepsTheRequestThatCreatedTheAlarm` |
| An open, untouched editor follows an alarm that rings and is snoozed | `anUntouchedEditorFollowsAnAlarmThatRingsAndIsSnoozed` |
| An edit Android refuses says so and leaves the alarm and its snooze as they were | `anEditAndroidRefusesSaysSoAndLeavesTheAlarmSet`, `EditTest#anEditAndroidRefusesLeavesTheAlarmAndItsSnoozeAsTheyWere` |

`EditTest` uses private storage and a controlled clock and scheduler, like `SnoozeTest`. `anEditAndroidRefusesSaysSoAndLeavesTheAlarmSet` instead fills Android's limit on registered alarms, then cancels the extra ones.

Run on 17 December 2026 on the API 36 software emulator with the en-US locale. The app was the same in both runs: `79ea644` changes only tests.

| Suite | Commit | Passed |
| --- | --- | ---: |
| CreateAndEditAlarmTest | `79ea644` | 21 of 21 |
| EditTest | `b507c12` | 2 of 2 |
| LocalAlarmTest | `b507c12` | 8 of 8 |
| SnoozeTest and AlarmDeliveryTest | `b507c12` | 11 of 11 |
| DeliveryTest | `b507c12` | 9 of 9 |
| RingingTest, without the ten-minute timeout test | `b507c12` | 7 of 7 |
| ApprovalTest and ConnectAssistantTest | `b507c12` | 3 of 3 |

`lintDebug` reported no errors. The seven tests about snoozed alarms and refused edits failed on a build without that behaviour. `aTimeStillAheadIsSetForTodayAndAPassedTimeRollsForwardToTomorrow` failed before the editor was written. The other tests in `CreateAndEditAlarmTest` were not run without their behaviour.

The first run found two problems that are now fixed: Material 3 1.4.0's keyboard toggle announced the mode already in use, so the editor has its own, and the status bar icons were white on the light background. It also found checks that could not pass. The dial tests did not wait for the dial to move on to minutes, and two editor tests looked at a text field that the time picker hides. The 24-hour test missed that changing the setting from the shell does not notify the app.

Screenshots of the list, editor, calendar and snoozed alarms were checked in light appearance, and the list and editor also in dark appearance and at 200% text. Text stayed readable, and Cancel and Save stayed above the keyboard. In landscape the dial, date and label need scrolling. TalkBack and a physical phone have not been tested.

## Controlling alarms (#9)

Each alarm has a switch. Disabled alarms are listed last in quieter text. A row can be swiped either way to delete it. Screen readers offer Delete alarm as an action on the row, and the editor has a Delete alarm button. Undo is offered for about ten seconds.

| Behaviour | Test method |
| --- | --- |
| Turn an alarm off and on, schedule it once, and leave disabled alarms out of the countdown | `ControlAlarmsTest#theSwitchTurnsAnAlarmOffAndOnAndMovesItBelowTheOthers`, `ControlTest#turningAnAlarmBackOnSchedulesItOnce` |
| Cancel a snooze ring when its alarm is turned off | `ControlTest#turningASnoozedAlarmOffCancelsTheSnoozeRingUntilItIsTurnedOnAgain` |
| Leave an alarm off, and say why, when it cannot be scheduled | `ControlAlarmsTest#anAlarmAndroidRefusesToScheduleStaysOffAndSaysSo`, `ExactAlarmAccessTest#anAlarmCannotBeTurnedOnWithoutAccessAndReturnedAccessLeavesItOff` |
| Move a disabled alarm to Recent as Skipped without a ring or notification | `ControlAlarmsTest#aDisabledAlarmIsSkippedSilentlyWithTheAppOpenOrClosed` |
| Swipe or use the editor to delete, then undo | `ControlAlarmsTest#swipingEitherWayDeletesAnAlarmAndUndoBringsItBack`, `ControlAlarmsTest#deletingInTheEditorOffersUndoEvenAfterTheScreenIsRecreated` |
| Never bring a deleted alarm back for a repeated request | `ControlTest#aDeletedAlarmDoesNotRingOrReturnWhenItsRequestIsRepeated` |
| Never ring late after Undo | `ControlAlarmsTest#undoAfterTheAlarmsTimeSaysItWasNotRestoredAndNeverRings` |
| Keep a disabled alarm off when it is edited | `ControlAlarmsTest#editingADisabledAlarmKeepsItOff` |
| Rename a snoozed alarm without changing its time, snooze or the author of the time | `EditTest#renamingASnoozedAlarmKeepsItsTimeItsSnoozeAndWhoChoseTheTime` |
| Hide "Next alarm in…" while alarms are blocked | `ExactAlarmAccessTest#aBannerOffersTheFixWhileASavedAlarmCannotRing` |
| Send toggles, deletions and Undo to Claude | `DeliveryTest#claudeSeesAnAlarmTurnedOffDeletedAndRestored` |
| Names, 48 dp touch areas and deleting without a swipe at 200% text | `ControlAlarmsTest#theControlsHaveNamesRoomToTapAndAnAlternativeToSwipingInLargeText` |

- A snoozed alarm that is turned off keeps its snooze time, so it can be turned on again until then.
- Deleting and undoing each raise the revision by one.
- Once an alarm's time has passed, Undo leaves it deleted and says so. If it was off, it goes to Recent as Skipped.
- Undo without exact alarm access puts the alarm back as it was, below the banner that says alarms won't ring. It is scheduled when access returns. If Android refuses for another reason, the alarm comes back turned off with a message.
- Android reports a disabled alarm's time with an ordinary silent broadcast, up to ten minutes late or when the phone next wakes. The open app notices within a minute. If the broadcast is lost, the alarm moves to Recent when the app next starts.

`ControlTest` uses private storage and a controlled clock and phone. #8's `renamingASnoozedAlarmKeepsItsNextRingAndEndsTheSnooze` became `renamingASnoozedAlarmKeepsItsSnoozeAndItsOwnTime` because renaming must no longer end the snooze.

### Emulator checks

Run on 17 December 2026 on the muted API 36 emulator. The app code was the same in both sessions, and only tests changed between them.

| Checks | Passed |
| --- | ---: |
| `ControlTest` | 18/18 |
| `EditTest` | 5/5 |
| `ControlAlarmsTest` | 9/9 |
| `ExactAlarmAccessTest` | 3/3 selected of 7 |
| `DeliveryTest` | 1/1 selected of 16 |
| `CreateAndEditAlarmTest` | 1/1 selected of 21 |

**The regression suites have not run on the emulator with this change.** The charger was disconnected before that session could start, so no further session was started. `RingingTest`, `LocalAlarmTest`, `PermissionGuidanceTest`, `AssistantAlarmAccessTest`, the pairing tests and the rest of the three partly run suites remain.

| Session (IST) | Result |
| --- | --- |
| 14:09:00 to 14:11:32 | 30 passed and 2 failed. The screenshot script stopped early. |
| 14:16:45 to 14:21:53 | The 2 that failed and 5 more passed, and the screenshots were taken. |

Both failures were faults in the new tests. One waited for the open app without advancing Compose's test clock. The other measured the switch as drawn, 32 dp high, instead of the area that takes a tap.

Available memory stayed at or above 7.6 GiB and package temperature peaked at 97 °C. The charger stayed connected during both sessions and their five-minute pauses. The kernel journal showed one KVM `Unhandled WRMSR(0xc2)` at each boot.

The debug, instrumentation and release APKs built, the release APK unsigned. Both unit tests passed. `lintDebug` reported no errors. `AlarmDeliveryTest`, `SnoozeTest`, `EditTest`, `StoredAlarmsTest` and `ControlTest` also passed on the JVM with small Android stubs. The rules for toggling, skipping, deleting, Undo and renaming a snoozed alarm were written test-first there. The screen tests were not run without the behaviour they check.

The list, swipe, Undo and blocked list were checked in light appearance, dark appearance and at 200% text. The editor was checked in light appearance and in dark appearance at 200% text. TalkBack and a physical phone have not been tested.

### Cloud checks on the merged tree

On 17 December 2026 `cloud/9-controls` merged `integration/agent-alarm` at `8803082` into the work above without conflicts. On a disposable cloud machine with JDK 17 and Android SDK 36, the debug, instrumentation and `devicetest` APKs built, both unit tests passed and `lintDebug` reported no errors. The Worker's `npm test` passed with three tests skipped, and `npm run test:expiry` passed all 76. `ci/android-tests.py list` finds 127 instrumentation methods. The full emulator run on the GitHub-hosted runner is recorded on #9.

## Recovering alarms after a restart (#11)

Android forgets every alarm when the phone restarts. Once the phone has started, Agent Alarm gives back each enabled alarm's next ring, including a snooze, and each disabled alarm's silent skip, without the app being opened. An enabled alarm that came due while the phone was off moves to Recent as Missed and shows a "Missed alarm" notification. It never rings late. A disabled one moves to Recent as Skipped without a notification. Commands are fetched after this, as before.

| Behaviour | Test method |
| --- | --- |
| Give back each enabled ring once, a snooze at its snoozed time, and each disabled alarm's skip, leaving the list, Recent and receipts unchanged | `RecoveryTest#aRebootRestoresEachEnabledRingOnceIncludingASnooze` |
| Move enabled alarms due while the phone was off to Recent as Missed and return them for a notification, never ringing them; move disabled ones to Recent as Skipped | `RecoveryTest#alarmsDueWhileThePhoneWasOffAreMissedAndNeverRingLate` |
| Without exact alarm access after a restart, ring nothing, then give the rings back once when access returns | `RecoveryTest#withoutExactAlarmAccessAfterARebootTheRingsReturnOnceAccessDoes` |
| Across a real emulator restart: two rings and one skip come back before the app is opened, the snooze rings next, nothing rings late, one missed notification names the enabled alarm and none names the disabled one, and the list keeps only the future alarms | `RestartTest#beforeARestartAlarmsAreSetSnoozedDisabledAndDueSoon`, then `devicetest.RestartRecoveryTest#afterARestartOnlyFutureRingsReturnAndMissedAlarmsOnlyNotify` |

`RecoveryTest` uses private storage, a controlled clock and a fake phone, and simulates a restart by reopening the saved state with a phone that holds no alarms. The two emulator cases run as a pair. `ci/android-tests.py` opens the app once, restarts the emulator with `adb reboot`, waits for a new boot that a person could use, and runs the second case from the separate `devicetest` app, because instrumenting Agent Alarm itself would stop it and Android drops a stopped app's alarms. The second case waits up to five minutes for the alarms to return, because the hosted emulator tells apps that it has started one after another.

### Checks

On 18 December 2026 on a disposable cloud machine with JDK 17 and Android SDK 36, branched from `integration/agent-alarm` at `6a049af`, the debug, instrumentation and `devicetest` APKs built, both unit tests passed and `lintDebug` reported no errors. `ci/test_runner.py` passed 18 tests. `ci/android-tests.py list` finds 132 instrumentation methods. The Worker was not changed.

- `RecoveryTest` was written first and run on the JVM with a small `AtomicFile` stand-in. With recovery stubbed to do nothing, the first two tests failed. The access test passed even then, so it never failed. All three pass with the change. `AlarmDeliveryTest`, `ControlTest`, `EditTest` and `SnoozeTest` gave the same results on that stand-in with and without the change.
- The runner's restart tests failed before the restart support existed.
- On the GitHub-hosted API 36 emulator, the restart pair failed at the ring check without the boot receiver change, and passed with it. The first run with the receiver change also failed there, before the check waited for Android's start-up broadcast. That failed run showed the app was not stopped and held no alarms yet.

The full emulator run is recorded on #11.

Not tested: a physical phone, an alarm due between the restart and the first unlock (Android tells apps only after unlock, and the alarms are kept in storage that opens only then), and a phone that stays off for hours.

## Recent alarms and reuse (#12)

Below the alarm list, a collapsed Recent section shows the alarms that ended in the last seven days, latest first. Each shows its time, label, day and how it ended: Completed when dismissed, Missed when nobody answered it or the phone was off, and Skipped when it was off at its time. Deleted alarms never appear. Recent stays on the phone. Assistants cannot read or change it. An alarm leaves Recent seven days after it ended, when the app opens, while the list is on screen and when another alarm ends.

Reuse opens a new alarm with only the time and label filled in, on the next date that time comes, and nothing is set until Save. The new alarm is the person's own. It carries none of the original's identity, requester or history, and the original stays in Recent.

| Behaviour | Test method |
| --- | --- |
| Forget an ended alarm exactly seven days after it ended, even when nothing else ends, here and in storage | `alarm.RecentTest#anEndedAlarmLeavesRecentSevenDaysLaterEvenWhenNothingElseEnds` |
| Show nothing older than a week when the app opens after a week | `alarm.RecentTest#openingTheAppAfterAWeekShowsNoOldRecentAlarms` |
| Count a skipped alarm's seven days from its time | `alarm.RecentTest#aSkippedAlarmCountsItsSevenDaysFromItsTime` |
| Keep Recent collapsed, then show Completed, Missed and Skipped alarms with their time, and never a deleted one | `RecentAlarmsTest#recentIsCollapsedAndSaysHowEachAlarmEndedButLeavesOutDeletions` |
| Reuse an assistant's alarm: show New alarm with its time and label on tomorrow's date, set nothing on Cancel or before Save, save a new alarm of the person's own and leave Recent unchanged | `RecentAlarmsTest#reuseCopiesOnlyTheTimeAndLabelOntoTheNextDateAndWaitsForSave` |
| Reuse an unlabelled alarm whose time is still ahead today: keep today and an empty label | `RecentAlarmsTest#reusingATimeStillAheadTodayKeepsTodayAndAnEmptyLabel` |

The screen tests set the phone's zone so that it is about noon, as `CreateAndEditAlarmTest` does, so 6:30 AM falls tomorrow and 11:30 PM today.

### Checks

On 18 December 2026 on a disposable cloud machine with JDK 17 and Android SDK 36, branched from `integration/agent-alarm` at `6e8de78`, the debug, instrumentation and `devicetest` APKs built, the unit tests passed and `lintDebug` reported no errors. `ci/test_runner.py` passed 18 tests. `ci/android-tests.py list` finds 138 instrumentation methods. The Worker was not changed, and its tests and expiry tests still pass.

- `RecentTest` was written first and run on the JVM with a small `AtomicFile` stand-in. With `dropExpiredRecent` stubbed to do nothing, all three failed because week-old alarms stayed. All three pass with the change.
- On the GitHub-hosted API 36 emulator, all three `RecentAlarmsTest` methods failed before the screen existed, because there was no Recent section ([run 50221236703](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50221236703)). With the screen built, the collapsed section test passed and both reuse tests failed because they looked for the typed hour field while the editor showed the dial. After the tests switched to typing, as `CreateAndEditAlarmTest` does, all three passed ([run 50224107170](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50224107170)).

Not tested: an alarm withdrawn by an assistant, because cancellation (#16) is not integrated yet. It should never appear in Recent. Also not tested: a physical phone.

## Alarms missed without exact alarm access (#40)

Harsh decided on 18 December 2026 (decision A, [ADR 0009](../docs/adr/0009-missed-without-exact-alarm-access.md)) that an alarm that comes due while
exact alarm access is off never rings late. It moves to Recent as Missed and the missed-alarm
notification says Android was not allowing exact alarms, with an **Allow exact alarms** button.

- Withdrawing access drops the exact ring and stops the app, so every alarm also has two silent
  inexact checks at its time, which Android keeps without access. Both wake the phone. One has a
  ten-minute window, the shortest Android honours without exact access; Doze holds it back, so
  the other is allowed in Doze, where Android delivers it within an hour of its time (#100).
  Without access a check reports the alarm missed; with access it does nothing, because the ring
  itself is on its way. So without access the notice comes within about ten minutes of the
  alarm's time, or within about an hour while the phone is in Doze, and at once if the person
  opens the app first. Android sends no broadcast when access is withdrawn, so nothing sooner is
  possible.
- Opening the app, the grant broadcast and a restart report what came due meanwhile. With access,
  an alarm is reported only when it is over a minute overdue and not ringing, so a ring Android is
  delivering is left alone.
- A ring that Android repeats after restarting the app resumes only while access remains. Without
  access it is reported missed and the service stops before any foreground start, so nothing
  crashes. A ring delivered just as access is withdrawn is reported the same way.
- Android repeats a stopped service's request only after twice the time it has held it, so a
  ringing alarm renews its request every five seconds. The notice then comes within about a
  minute however long the alarm had rung.
- A phone restart keeps the #11 behaviour; its notices add the explanation when access is off.
  Direct Boot is a separate, undecided question.

| Behaviour | Test method |
| --- | --- |
| Miss, never ring late, an alarm that came due without access, and restore the rest | `alarm.MissedWithoutAccessTest#anAlarmThatComesDueWithoutAccessIsMissedAndNeverRingsLate` |
| Register a silent check for each future alarm while access is off | `alarm.MissedWithoutAccessTest#withoutAccessEachFutureAlarmGetsACheckAtItsTime` |
| Report as missed what came due before access returned | `alarm.MissedWithoutAccessTest#accessReturnedAfterAnAlarmCameDueReportsItMissedInsteadOfRingingIt` |
| Leave a ring that Android is about to deliver | `alarm.MissedWithoutAccessTest#aRingThatAndroidIsAboutToDeliverIsLeftToRing` |
| Keep ringing after a process restart while access remains | `alarm.MissedWithoutAccessTest#anAlarmStillRingingAfterTheAppRestartsKeepsRingingWhileAccessRemains` |
| Skip silently an alarm that was off | `alarm.MissedWithoutAccessTest#anAlarmThatWasOffWhenItCameDueWithoutAccessIsSkippedSilently` |
| Notice with the fix, app closed, Android's own schedule | `ExactAlarmAccessTest#anAlarmThatComesDueWithoutAccessIsReportedMissedWithTheFix` |
| Notice with the fix while the screen is off and the phone is in Doze | `ExactAlarmAccessTest#anAlarmThatComesDueWithoutAccessIsReportedMissedEvenWhileThePhoneDozes` |
| Access withdrawn while ringing: missed, no crash | `ExactAlarmAccessTest#withdrawingAccessWhileAnAlarmRingsReportsItMissedWithoutACrash` |
| Access withdrawn 40 s into a ring: notice within a minute | `ExactAlarmAccessTest#withdrawingAccessLongAfterAnAlarmStartedRingingStillReportsItMissedPromptly` |

### How many alarms Android holds (#145)

Every enabled alarm holds three Android registrations: its ring and the two silent checks above. A disabled future alarm holds one, its silent skip. An alarm that has just rung keeps its two checks until they fire. Android allows an app 500 registrations and refuses the next with an `IllegalStateException`; it counts before replacing an existing registration, so at the limit even editing a time or turning an alarm on is refused. That puts the ceiling at about 166 enabled alarms in all, or about 66 manual alarms beside the 100 assistant alarms that the v1 cap allows. The ring is registered before its checks, so reaching the limit never silences an alarm that is already set. Harsh decided on 20 December 2026 to keep the checks per alarm for v1. Sharing one pair across alarms, the alternative weighed in #145, would raise the ceiling to about 497 but make that pair a single point of failure for missed-alarm notices. Reporting the limit clearly is part of #128.

## Remote alarms

The local delivery check needs no Firebase project. For live FCM, register `com.harshtandon.alarmmcp` in the sender's project. Supply the [Firebase Android string resources](https://firebase.google.com/docs/projects/multiprojects) in the ignored `app/src/release/res/values/firebase.xml`. Copy the matching Android client values from the Firebase configuration. The build does not run the Google Services Gradle plugin.

| Android string name | Firebase configuration field |
| --- | --- |
| google_app_id | client_info.mobilesdk_app_id |
| google_api_key | api_key.current_key |
| gcm_defaultSenderId | project_info.project_number |
| project_id | project_info.project_id |

Use a release build with `-PworkerOrigin=https://…` pointing at the [configured Worker](../worker/README.md). Only the Worker uses service account credentials. Allow exact alarms in Android settings before requesting an alarm.

### Local delivery check

From `worker/`, run `npm ci` and `node test/android.js` instead of Wrangler. This loopback driver acts as Claude and intercepts Google OAuth and FCM. Build `assembleDebug assembleDebugAndroidTest` together. Install both APKs on a clean disposable emulator and reverse port 8787. With no other test running, use the following command for that emulator.

```sh
adb -s emulator-5554 shell am instrument -w -e localWorker true \
  -e class com.harshtandon.alarmmcp.DeliveryTest#aWakeUpSchedulesOneAlarmAndConfirmsItToClaude \
  com.harshtandon.alarmmcp.test/androidx.test.runner.AndroidJUnitRunner
```

The test approves a local OAuth flow, registers a synthetic token and delivers the intercepted wake-up twice through Android's Firebase broadcast receiver. It checks the MCP outcome, the exact system alarm instant and the visible list. Stop the driver when finished. No physical device or Google service is needed for this check.

On 16 December 2026, both debug APKs built with JDK 17 and the API 36 software emulator passed `DeliveryTest` in 7.778 seconds. The Worker returned confirmed and Android showed one labelled alarm at the expected system instant after two wake-ups. Live FCM token issuance, Google transport and the unattended locked-phone run remain unverified.

### Milestone 1 regression checks (#7)

Use the local driver above with one `DeliveryTest` method per invocation. Replace the method after `#` and keep the driver running across each pair. Clear the app's data before starting each independent check.

| Method | What to check |
| --- | --- |
| `cancellingAfterAllowNeverReachedTheWorkerClearsLocalApproval` | Drop Allow before it reaches the Worker. After a successful Cancel, reopen the client and check that the local approval is gone. |
| `lostAllowReplyPreservesOnlyTheOwnersDecision` | The driver drops the response after Allow reaches the Worker. A new phone client recognizes just the allowed request and can retry it. |
| `afterLostAllowAndRestartClaudeCanSetAnAlarm` | Force-stop the app immediately after the preceding method, preserving app data. Run this method within the five-minute pairing window and expect one confirmed alarm. |
| `aLostFirstReceiptDoesNotBlockTheSecondAlarm` | One wake schedules two alarms although the first acknowledgement fails. A later contact resends it without a second delivery. |

Run `com.harshtandon.alarmmcp.alarm.AlarmDeliveryTest` separately without the driver. It uses private temporary storage and a controlled clock and scheduler to check concurrent delivery, interruption around registration, refusal and the deadline. It simulates process death by reopening persisted state and covers no reboot behaviour.

The same suite checks that a failed retry leaves the registration pending and other alarms usable. A failed first attempt returns no successful receipt. A manual save shows an error and must not create an alarm on restart. Run `LocalAlarmTest#anAlarmStillRingsWhenAnotherRegistrationFailsOnRestart` on the disposable emulator to check the receiver and actual alarm player when Android rejects another registration.

Interrupted registrations can remain in `alarms.json` after their deadline. Only a matching Android broadcast can confirm an interrupted registration once due. Cleanup is tracked in #19.

#### Device checks on 17 December 2026

All 28 methods passed on the API 36 emulator. The three sessions that reached instrumentation ran at `db33968`, `75aa6a8` and `57b4494`. Only this README changed since the build at `9d55dc9`. The installed app and test APK hashes matched that build.

| Suite | Passed | Planned |
| --- | ---: | ---: |
| AlarmDeliveryTest | 8 | 8 |
| DeliveryTest | 9 | 9 |
| LocalAlarmTest | 8 | 8 |
| ApprovalTest | 2 | 2 |
| ConnectAssistantTest | 1 | 1 |
| **Total** | **28** | **28** |

Each method has a passing instrumentation result and a logcat record. No tests changed or failed. Only methods interrupted before a verdict were restarted.

**10:12:35.222 to 10:17:16.750 IST.** All 12 remaining methods passed. `DeliveryTest#aFailedRequestStaysFailedAfterThePersonAllowsExactAlarms` started with exact alarm access denied. Granting access later left the request failed and scheduled no alarm. All eight local checks passed, including ringing despite a failed registration on restart, ringing and dismissing while locked, and dismissing in the open app without notification access. Both approval checks and the connection screen check passed.

The emulator ran with host audio disabled and shut down normally. The charger stayed connected. Available memory fell to 7.51 GiB, memory PSI `some avg10` stayed at 0%, and swap use rose from 135.8 to 363.1 MiB. Package temperature briefly reached 97 °C. The only kernel message during the run and five-minute cooldown was a single KVM `Unhandled WRMSR` at boot.

**00:19:46.869 to 00:21:18.332 IST.** The AVD booted without another wipe using KVM and SwiftShader with host audio and Vulkan disabled. All eight alarm delivery checks passed. Five end-to-end checks passed for duplicate wake-ups, cancellation after an unsent Allow, loss of the Allow reply, confirmation after a force-stop and a batch whose first acknowledgement failed. The watchdog interrupted `DeliveryTest#anAlarmIsRemovedAfterItsConfirmationIsLost` when swap use rose by 304.2 MiB, exceeding the 256 MiB gain limit.

**00:28:39.928 to 00:29:50.376 IST.** The second overnight instrumentation session used the same emulator settings. The interrupted method passed from a clean app state. Its force-stop follow-up and resending a lost confirmation without redelivery also passed. While the exact-access failure check was running, swap use rose from 187,464 to 551,152 KiB. The same sample exceeded both the 450 MiB total and 256 MiB gain limits. The watchdog shut down the emulator before that method returned a result. No further tests ran overnight.

**Earlier attempt.** At `9d55dc9`, both debug APKs built and installed on the wiped API 36 emulator with KVM, SwiftShader, Vulkan disabled and host audio disabled. The emulator booted in 26 seconds. The watchdog shut it down during setup for the first method, `AlarmDeliveryTest#receiverSeesAnAlarmThatFiresDuringRegistration`, before instrumentation began.

The session ran from 00:11:51 to 00:12:26 IST. Swap use rose from 324 to 4,364 KiB. Three increases with no decrease over 30 seconds triggered the stop. The lowest available memory was 5,800,220 KiB. Package temperature peaked at 84 °C. The emulator exited on the console shutdown request. Swap stopped growing during the five-minute cooldown. The only kernel message during the run and cooldown was a KVM `Unhandled WRMSR` entry. No method produced a result or logcat, and the stop rule prevented a second launch. All 28 methods remained unverified after that attempt.

### Lost replies (#5)

The phone saves a receipt for each request it applies or refuses, separately from the alarm list. A repeated request gets the same receipt, even after the alarm is gone. Every contact sends receipts the Worker has not accepted before fetching new requests. Receipts hold request and alarm IDs, the outcome and the time it was applied, never labels. They are not deleted yet. Expiry is tracked in #19.

`DeliveryTest` covers this with the same driver. Run one method at a time, since the recovery check spans a force stop. Clear the app's data before every method except the one that follows the force stop.

| Method | Before it |
| --- | --- |
| `anAlarmIsRemovedAfterItsConfirmationIsLost` | `pm clear` |
| `afterRestartARetryRepeatsTheConfirmationWithoutANewAlarm` | `am force-stop`, directly after the method above |
| `aLostConfirmationIsSentAgainWithoutReceivingTheRequestAgain` | `pm clear` |
| `aFailedRequestStaysFailedAfterThePersonAllowsExactAlarms` | `pm clear`, then `appops reset` |

In each, the driver drops the phone's acknowledgement, restarts workerd and retries the original idempotency key. It requires the same request ID, an acknowledgement identical to the lost one, and the same outcome from `list_alarms`.

On 16 December 2026 all five `DeliveryTest` methods passed on the API 36 software emulator. Each recovery check failed before its part of the change. Local alarm, pairing screen and connection tests also passed, and `lintDebug` reported no errors. A physical phone, live FCM and a reboot were not tested.

### Unattended Claude runs (#6)

Run on 16 December 2026 with a physical AI+ Nova 2 Neo (Android 16), a signed release build, live FCM and the hosted Worker. Claude's one-time cloud tasks made every MCP call. The owner created task 1 in Claude. The coordinating agent created tasks 2a, 2b and 3 through the scheduled-task API at the owner's request. Times are IST.

| Check | Claude run | Confirmation | Ring and dismissal |
| --- | --- | --- | --- |
| Unattended run | 21:00:29 | `confirmed` at 21:00:37 | 21:18:00 to 21:18:20 |
| Lost acknowledgement | 2a at 21:23:32, 2b at 21:38:26 | Lost at 21:29:32, accepted at 21:32:22 | 21:41:00 to 21:41:12 |
| Token renewal | 21:44:35 | `confirmed` at 21:44:45 | 21:50:00 to 21:51:10 |

- The phone was locked and asleep at each fire time. Android reported the default alarm sound playing, the vibrator running and `RingingActivity` on top of the lock screen. The owner reported that all three rang and dismissed each one.
- Each request produced one exact system alarm and one ring. None remained after the last dismissal.
- The only token request during monitoring was a successful renewal at 21:44:37, after the first token expired at 21:42:35. There was no new sign-in.
- For the lost acknowledgement, [`worker/test/drop-ack.js`](../worker/test/drop-ack.js) answered one confirmation with 503 and recorded nothing. The normal Worker was restored before the phone resent its receipt. Run 2b reused the idempotency key and got the same request and alarm IDs, now `confirmed`.

Requests 1 and 3 were delivered by push between phone readings that showed it locked with the screen off (20:59:52 and 21:00:53; 21:44:28 and 21:45:29); no reading was taken at the exact second of delivery. Request 2 was collected at 21:29:32 with the phone awake and unlocked, because the owner had opened the app.

### Evidence gaps and proposed follow-up

- **Request 2 demonstrates recovery from a lost confirmation.** Its push missed the run. The owner opened the app at 21:29 to collect the request, and again at 21:32 to resend the confirmation. Claude correctly reported `queued` in the meantime. An alarm due within that gap would have been missed.
- The push arrived about ten minutes late. The Worker sends only during the ten-second wait, and the phone received that push at 21:33:17, so Google had accepted it from the Worker version with the temporary wrapper. Google Play services had held one connection since 19:43 and logged no traffic on it after 21:21:17. Its 21:33:16 heartbeat closed the connection with an error, and the push arrived one second after it reconnected. Why the connection stopped working is unknown. The Worker does not record FCM's response. The retries planned in #18 use the same Google connection, so they probably would not have prevented this delay.
- **Deep sleep on battery** remains unproven because the phone was on USB power throughout. #6 does not require this condition. We propose covering it in #26. The owner has yet to decide whether a battery run is required before milestone 1 closes.
- **Mobile data** remains unproven because the phone used Wi-Fi throughout. #6 does not require a mobile data run. We propose covering it in #26.
- **Phone reboot** was not tested. Recovery after reboot belongs to #11.
- **Pairing** was not recorded because the traffic recorder had stopped. The stored grant and token and the later calls establish that it succeeded. Use that evidence for #6.

### Wake-up log (#102)

When a wake-up arrives, `WakeService` logs one line under the `AgentAlarm` tag, such as `Wake-up received 2 s after sending, high priority`. It gives the seconds since the Worker sent the wake-up (FCM's `sentTime`, on the Worker's clock against the phone's) and the delivered priority. If FCM lowered it, the line adds the priority it was sent with, which [Firebase documents](https://firebase.google.com/docs/cloud-messaging/android-message-priority) as the way to spot a deprioritized message. The line names no alarm, request, label or person. In a phone check, a late wake-up shows as a large delay, and a wake-up that never reached the app shows no line at all; the app's own log cannot say why, so pair it with the system log (see #102).

### Unfinished contact (#18)

The phone contacts the Worker on a push, when the app opens or resumes, after pairing, when Firebase replaces the token and after a restart. It never polls. Before a deadline the [Worker repeats its wake-ups](../worker/README.md#delivery-retries-18). Afterwards nothing would ask the phone again, so a confirmation that failed to send could wait until someone opened the app.

A temporary failure leaves one follow-up for the phone. WorkManager waits at least 30 seconds and requires a network connection. Further attempts use exponential backoff starting at 30 seconds. The follow-up stops on success, after five tries, or when the last local approval is gone. A later natural contact can start another. The phone sends saved receipts before fetching. One failed confirmation leaves the others free to proceed.

Allow can succeed on the pairing service before the Worker installs the grant. The browser can repair that grant when it finishes pairing. A 401 while registering the push token therefore uses the same bounded follow-up. The phone checks pairing again after obtaining the token. A 401 during fetch or acknowledgement does not start a retry. HTTP 408 and 429 remain retryable.

| `DeliveryTest` method | Before it |
| --- | --- |
| `workManagerRegistersAfterAnInterruptedAllow` | `pm clear` |
| `aConfirmationThatCannotBeSentIsRetriedWithoutAnotherWakeUp` | `pm clear` |
| `aLostConfirmationDoesNotHoldUpOtherRequests` | `pm clear` |

Several delayed wake-ups can start overlapping fetches. Each goes through the same synchronized `Alarms.answer()`. It returns the saved receipt for a repeat, even after dismissal, and rejects a first application at or after the deadline.

On 17 December 2026, both debug APKs built with JDK 17. `testDebugUnitTest` passed both registration tests using a loopback HTTP server. They cover a temporary 401 followed by success and cancellation before a replacement token arrives. `lintDebug` reported 0 errors and 13 warnings.

#### Emulator checks after merging #10

All 27 methods passed on the first run at `e70fa9b` on the muted API 36 emulator. Each method produced an instrumentation result and logcat record.

The session ran from 11:03:02.657 to 11:07:10.098 IST on 17 December 2026. The runner finished normally and the five-minute cooldown ended cleanly at 11:12:10.389. Available memory stayed at or above 7.75 GiB. Package temperature briefly reached 98 °C. AC power stayed connected. The kernel journal showed one isolated KVM `Unhandled WRMSR(0xc2)` at boot and no further entries. No safety threshold triggered.

| Checks | Passed | Evidence |
| --- | ---: | --- |
| `AlarmDeliveryTest` | 8/8 | Interrupted registration, concurrent delivery, restart recovery, refusal and deadline enforcement |
| `SnoozeTest` | 3/3 | Restart, interrupted registration and a partial snooze failure |
| `DeliveryTest` | 12/12 | Duplicate pushes, Allow recovery, two-command batches, saved receipts, WorkManager retries and exact alarm refusal |
| `ApprovalTest` | 2/2 | Connection and scope prompts |
| `LocalAlarmTest` | 2/2 selected | `anAlarmRingsAtItsTimeOnALockedPhone` and `anAlarmStillRingsWhenAnotherRegistrationFailsOnRestart` |

`workManagerRegistersAfterAnInterruptedAllow` used a synthetic token and the real WorkManager. The driver dropped Allow before it reached the local Worker. Registration and fetch returned 401. After the phone repeated Allow, the delayed job registered the token without a new wake-up. The next push led to a confirmed alarm. The method took 31.802 seconds. A separate test recovered an unsent receipt without another push in 31.645 seconds.

This run covered the first retry. Later backoff intervals, fetching after a phone reboot and live Firebase delivery remain unverified on this build. The [live evidence](#unattended-claude-runs-6) predates the retries.

### Current alarms (#13)

Once an assistant is paired, the phone sends its whole current list to the Worker after every change, when the app starts and at the end of each contact for requests. A change made offline waits for a connection. If the Worker cannot be reached, the phone tries up to five more times with growing gaps, then sends the list at the next change or contact. Recent alarms are not part of the list.

When an assistant reads an old list, the [Worker wakes the phone](../worker/README.md#wake-ups-for-reads) with the same push as for a request. The phone sends saved receipts, collects waiting requests and then sends its list, even if nothing changed. Before taking any copy it gets the Worker's time and returns it with the copy as `as_of`. This proves that a late copy is late. At the end of a contact the time comes from that contact's `/phone/fetch`. After a change on the phone or when the app starts, it comes from `/phone/time`, which hands over no waiting requests, so an assistant can still withdraw a creation the phone has not fetched (#111).

Each alarm now records its revision, who last changed it and when, and who last chose its time. Alarms saved by earlier builds load with revision 1 and their creator as the author.

A snoozed alarm also carries `snoozed_until`, its next ring. Snoozing, and restoring alarms after a restart or an access change, leaves the revision and every author and modification field alone. An edit raises the revision and records the person as its author. They become the author of the time only if the time changed. The editor shows a snoozed alarm's next ring. Saving that time unchanged keeps the alarm's own time, its snooze and the author of the time.

A failure to send the list never delays or undoes an alarm. Until the Worker accepts the connection it answers 401, and the phone does not retry.

| Method | Checks |
| --- | --- |
| `DeliveryTest#claudeReadsThePhonesCurrentAlarmsAndTheirAuthors` | Claude reads the alarms and their authors |
| `DeliveryTest#claudeSeesAnEditASnoozeAndATimeoutButNeverRecent` | An edit, a snooze and a missed alarm leaving the list reach Claude, and Recent does not |
| `DeliveryTest#changesMadeWhileTheWorkerIsUnreachableReachClaudeLater` | Offline changes arrive through a real 30-second retry |
| `DeliveryTest#claudeReadingAnOldListGetsThePhonesAnswerInTheSameCall` | A read of a two-minute-old list wakes the phone and returns its answer, or the old list with a warning if nothing answers |
| `EditTest#editingRaisesTheRevisionAndRecordsWhoChangedWhat` | Revision and authors after an edit |
| `SnoozeTest#snoozingAndRestoringAreNotChangesToTheAlarm` | Snoozing and restoring change neither |
| `StoredAlarmsTest` | Alarms saved by earlier builds still load |

The `DeliveryTest` methods need the local driver and `pm clear` before each.

#### Emulator checks after merging #22

On 17 December 2026 the debug, instrumentation and release APKs built with JDK 17, the release APK unsigned. Both unit tests passed. `lintDebug` reported 0 errors and 14 warnings, none in Kotlin code.

Every selected method passed on the final app build on the muted API 36 emulator. The ten-minute timeout was left out because #10 covers it.

| Checks | Passed |
| --- | ---: |
| `DeliveryTest` | 15/15 |
| `AlarmDeliveryTest`, `SnoozeTest`, `EditTest`, `StoredAlarmsTest` | 22/22 |
| `ApprovalTest`, `PairingScreenTest`, `ConnectAssistantTest` | 11/11 |
| `AssistantAlarmAccessTest`, `ExactAlarmAccessTest`, `PermissionGuidanceTest` | 10/10 |
| `RingingTest` | 7/7 selected |
| `LocalAlarmTest` | 8/8 |
| `CreateAndEditAlarmTest` | 21/21 |

| Session (IST) | Result |
| --- | --- |
| 13:06:15 to 13:07:33 | Run before the edit change. The new `EditTest` and `claudeSees…` methods failed as intended, both on the revision. |
| 13:13:57 to 13:21:47 | 56 passed and 4 failed. The runner stopped early after the lock-screen failure. |
| 13:26:56 to 13:36:40 | 36 passed and 8 failed. |
| 13:41:50 to 13:42:49 | The 8 passed. |

No app code changed after the failures:

- Three `PairingScreenTest` methods failed because their stub Worker rejected `/phone/sync`. It now accepts it.
- `snoozingPostponesTheWholeGroupByTenMinutesAgainAndAgain` passed its checks but failed while unlocking. Android dropped the request for the PIN screen while the alarm screen was closing, and the test had left another alarm due three seconds later. The test no longer does that, and neither does the volume button test. Unlocking now asks again if the PIN screen does not appear.
- In the third session all 8 `PairingScreenTest` methods failed behind the lock screen. The runner had cleared the PIN left by the previous failure before Android accepted it. They passed on a normally unlocked emulator.

Available memory stayed at or above 7.5 GiB. Package temperature peaked at 98 °C. AC power stayed connected and no safety threshold triggered. The kernel journal showed one KVM `Unhandled WRMSR(0xc2)` at each boot.

#### Emulator checks of reading an old list

All 50 selected methods passed on the first run at `2718871` on 17 December 2026. That commit's debug, instrumentation and release APKs built with JDK 17, both unit tests passed, and `lintDebug` reported 0 errors and 14 warnings.

| Checks | Passed |
| --- | ---: |
| `DeliveryTest` | 16/16 |
| `AlarmDeliveryTest`, `SnoozeTest`, `EditTest`, `StoredAlarmsTest` | 22/22 |
| `ApprovalTest`, `PairingScreenTest`, `ConnectAssistantTest` | 11/11 |
| `AssistantAlarmAccessTest` | 1/1 |

The session ran from 14:43:22 to 14:49:28 IST and ended when the runner finished. The five-minute pause ended cleanly. The laptop was on battery from the start because of a power cut, at 90%. The charger returned at 14:46:07. Available memory stayed at or above 7.6 GiB and package temperature peaked at 84 °C. An earlier session, from 14:26:53 to 14:27:21, stopped before any test because the charger went offline.

The round trip moves the local Worker's clock forward instead of waiting two minutes. The test stands in for FCM by delivering the push itself.

These checks used the local Worker. The list has not been checked with live Claude, real pushes or a physical phone.

### Existing commitments (#14)

An assistant may tie a request to a commitment with an external source and ID, such as a calendar and an event in it. The phone keeps the reference, `reference_time`, `offset_minutes` and custom metadata with the alarm and sends them in the current list. Edits, toggles, deletion with Undo, snoozes and restarts keep them. Recent never holds them.

When a request arrives for a source and ID that a current alarm already has, the phone leaves that alarm exactly as it is, even if the person turned it off or another assistant created it. It saves a receipt for the request and sends `existing` with the alarm's ID and revision at that moment, so a repeat of the request gets the same answer. Nothing is scheduled. A deleted alarm is no longer current, so a fresh request creates a new one, while a repeat of the earlier request still gets its first receipt. If the person then taps Undo, the deleted alarm comes back without the source and ID, which stay with the newer alarm. It keeps its other details, its metadata and who created it. A match read after the requested time is answered `too_late`: nothing changes or is scheduled, and the receipt keeps that answer for a repeat. Since Harsh's decision of 18 December 2026 (#58) every other request read after its time is answered `too_late` the same way, so the assistant hears that nothing was set instead of that the alarm may still ring. An interrupted registration read after its time is the exception and gets no answer, because Android may already hold it and it may ring. Matching uses the pair of source and ID on this phone only, whoever created the alarm. Harsh settled these rules on 18 December 2026 ([ADR 0007](../docs/adr/0007-one-alarm-per-external-reference.md)).

Metadata is stored as the JSON object the Worker accepted and is never shown in the app.

| Method | Checks |
| --- | --- |
| `CommitmentTest#aMatchingRequestGetsTheCurrentAlarmUnchangedEvenWhenItIsOff` | Another assistant's request returns the disabled alarm unchanged, once, across a restart |
| `CommitmentTest#onlyTheSameSourceAndIdMatch` | A different source, a different ID or no reference creates an alarm |
| `CommitmentTest#afterDeletionAFreshRequestCreatesAnAlarmButAReplayDoesNot` | Deletion frees the reference, and a replay never recreates the alarm |
| `CommitmentTest#aMatchAfterTheRequestedTimeIsAnsweredTooLate` | A late match changes nothing and keeps a `too_late` receipt across a restart |
| `CommitmentTest#undoAfterTheReferenceWasTakenRestoresTheAlarmWithoutIt` | Undo brings back the deleted alarm without the reference a newer alarm took, keeping everything else |
| `CommitmentTest#theReferenceAndMetadataStayThroughChangesAndRestarts` | The reference and metadata survive changes and a restart |
| `DeliveryTest#aRequestForAKnownCommitmentGetsTheExistingAlarm` | End to end through the local Worker: Claude sees the reference and metadata, gets `existing` for the disabled alarm, creates a new one after deletion, and a replay returns the first result |

The new tests were written before the code they check, so the instrumentation APK first failed to compile against the old app. On 18 December 2026 the GitHub-hosted API 36 emulator ran `CommitmentTest` on the merge of `640f45a` into `6a049af`: 5/5 passed ([run 50198787261](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50198787261)). `DeliveryTest` then ran 17/18 on `eb87d7b` ([run 50200479243](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50200479243)). The new end-to-end test failed because the local driver could not make a second request in one test: it finished the pairing flow again. After the driver kept its token, 18/18 passed on `19ad99a` ([run 50202415353](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50202415353)). No app code changed between those runs. The full suite then ran on `3b7a3d1` ([run 50203936374](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50203936374)). The first attempt passed 107/133: during test 26 the emulator's own watchdog stopped `system_server`, and tests 26 to 51 failed until it recovered. The one re-run of that job passed 133/133, including the real ten-minute timeout. The first [evidence](../docs/evidence/14.tsv) listed that re-run. After Harsh's decisions, the too-late answer and Undo without a taken reference were added test-first: the two new methods first failed to compile against the old app, then `CommitmentTest` passed 6/6 on the merge of `d320e9b` into `6e8de78` ([run 50222426772](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50222426772)). The full suite then ran on `37aec2a` ([run 50223323863](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50223323863)). The first attempt passed 113/139: during test 26 the emulator's watchdog stopped `system_server` again, and the 26 tests run in the next seven seconds failed. The one re-run of that job passed 139/139, and [Evidence](../docs/evidence/14.tsv) now lists that re-run.

### Cancellations (#16)

The phone applies an assistant's `cancel_alarm` command before any creation in the same fetch. It keeps one answer per cancellation in `cancellations.json`, next to the creation receipts, and sends it until the Worker accepts it.

- An unchanged alarm is removed from the list and from Android. It does not go to Recent and Undo is not offered. The answer carries the next revision.
- If the person changed the alarm after the assistant read it, the alarm stays and the answer is a stale-revision conflict with the current revision.
- If the phone has no such alarm and never applied its creation, it answers `prevented` and from then on refuses a creation for that alarm ID. A creation the phone had fetched but not applied is therefore never set. The refusal comes before the commitment check (#14), so such a creation never reports an existing alarm either.
- If the phone applied the alarm once and it is gone, for example because the person deleted it, it answers `absent`. That does not claim the creation was prevented, and a repeated creation still gets its first receipt without setting the alarm again.
- At or after the deadline the phone applies nothing. The deadline is the alarm's next ring when the assistant asked, so a later snooze cannot extend it.
- A repeated cancellation gets the first answer. If the app stopped after committing a removal, startup finishes it before delivering answers or handling rings. The cancellation outcome keeps the original time, even when the deadline has since passed.

| Method | Checks |
| --- | --- |
| `CancelTest#aCancellationRemovesTheAlarmWithoutRingingOrRecent` | Removal, next revision, no Recent or Undo, the same answer after a restart |
| `CancelTest#aCancellationBeforeItsCreationKeepsTheAlarmFromEverBeingSet` | The answer is `prevented`, and a later creation is refused, also after a restart |
| `CancelTest#aCancellationThatOvertookACreationAlsoStopsItsCommitmentMatch` | A creation that a cancellation overtook gets no answer, even when it would have matched an existing commitment, and the existing alarm is untouched |
| `CancelTest#aCancellationAfterThePersonDeletedTheAlarmDoesNotClaimItWasPrevented` | An alarm that was set and deleted gets `absent`, and a repeated creation does not set it again |
| `CancelTest#aCancellationForAnOlderRevisionLeavesTheChangedAlarmAlone` | A person's edit defeats a stale cancellation |
| `CancelTest#aCancellationAtOrAfterItsDeadlineIsNotApplied` | Nothing is applied at the deadline |
| `CancelTest#aSnoozeAfterTheCancellationWasSentCannotExtendItsDeadline` | The deadline stays at the ring the assistant saw. A cancellation made during a snooze uses the next ring |
| `CancelTest#aDeliveredAnswerIsNotSentAgain` | An accepted answer is not sent again |
| `DeliveryTest#claudeCancelsACurrentAlarmAndThePhoneRemovesIt` | End to end with the local Worker: Claude cancels a confirmed alarm and gets confirmation only after the phone removed it |
| `DeliveryTest#aCancellationThatOvertakesItsCreationKeepsTheAlarmFromBeingSet` | End to end: the phone fetched the creation, but the cancellation reaches it first, so no alarm is set and the creation ends as withdrawn |

### Assistant updates (#15)

An assistant may rename an alarm, change its time, reference time, offset or metadata, or remove any of these, by naming the revision it read. The phone checks that revision itself, because the person may have changed the alarm after the Worker last saw it. Any other revision changes nothing and gets `conflict` with the current revision. A missing alarm gets `conflict` with `alarm_not_found`. The phone never applies a change at or after the request's deadline, never while the alarm is ringing, and a later snooze does not extend the deadline. A new time ends a snooze and makes the assistant the author of the time, while a rename leaves the time's author and any snooze alone. The person's choice to turn the alarm off stays: a disabled alarm moves silently and stays off. If Android refuses a new time without exact alarm access, nothing changes and the answer says so. A rename needs no new ring, so it still applies.

The phone saves each answer in `updates.json` before writing the changed alarm. If the app stops between writes, startup discards the answer when the saved alarm still has the earlier revision. The phone can then decide again if the request returns before its deadline.

For both manual and assistant edits, the phone saves the replacement ring with the same recovery marker as a snooze before handing it to Android. A refusal restores the previous alarm and discards any provisional success. On restart, the phone registers a future replacement again under the same ID. A replacement already due can ring directly from its broadcast. `alarm.InterruptedChangeTest` covers both directions of change and cancellation recovery before and after the deadline.

| Method | Checks |
| --- | --- |
| `UpdateTest#aStaleRenameAfterTheOwnerTurnedTheAlarmOffChangesNothing` | A stale rename changes nothing, a fresh one keeps the alarm off and its time's author, and both answers repeat after a restart |
| `UpdateTest#aMoveEndsTheSnoozeRecordsTheAssistantAndRegistersTheNewRing` | A rename keeps the snooze, a move ends it and registers the new ring |
| `UpdateTest#aDisabledAlarmMovesSilentlyAndStaysOff` | A move of a disabled alarm only moves its silent skip |
| `UpdateTest#nothingIsAppliedAtOrAfterTheDeadline` | Moves later and earlier expire at the earlier instant and keep no answer |
| `UpdateTest#aSnoozeAfterTheRequestDoesNotExtendItsDeadline` | A snooze after the request does not let it apply later |
| `UpdateTest#aDeletedAlarmIsNotFoundAndADeniedMoveChangesNothing` | A deleted alarm is not found, even after Undo, and a refused move changes nothing |
| `UpdateTest#nullRemovesAFieldAndMetadataIsReplacedWhole` | Null removes a field and metadata is replaced, while the reference stays |
| `UpdateTest#commandsFromTheWorkerBecomeRequests` | Well-formed commands are read and malformed ones ignored |
| `DeliveryTest#claudeChangesOnlyTheRevisionItRead` | End to end through the local Worker: a stale change is refused and a fresh one confirmed with revision 3, keeping the alarm off |

The new tests were written before the code they check, so the instrumentation APK first failed to compile against the old app. On 18 December 2026 the GitHub-hosted API 36 emulator ran `UpdateTest` on the merge of `f6640f4` into `dd59f35`: 8/8 passed on the first attempt ([run 50263753908](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50263753908)).

### Late confirmations (#19)

After a request's deadline the Worker's fetch reply can carry a `reconcile` list of requests it never got an answer for. The phone answers each one, for paired assistants only, after it has handled the commands in the same reply.

- If it kept an answer, it sends that answer again, so a lost confirmation of timely application still reaches the Worker.
- If it never had the request, it saves a `not_delivered` answer and sends it. A later copy of that request then gets the same answer and is never applied. A `not_delivered` cancellation does not stop a creation, because nothing was cancelled.
- If the creation's registration with Android was interrupted, it answers nothing, because Android may still ring the alarm.
- The first time it records that it never had a creation, it posts one "Alarm not set" notification with the requested date and time, on its own "Alarms that were not set" channel. Nothing is posted for a request that is only unconfirmed, for an update or a cancellation, or for a request the phone read after its time (`too_late`).

| Method | Checks |
| --- | --- |
| `ReconcileTest#aCreationThePhoneNeverHadIsReportedNotDeliveredAndCanNeverBeSetLater` | The answer is new only once, is resent until accepted and survives a restart, and a late copy of the creation sets nothing |
| `ReconcileTest#aCreationThePhoneSetGetsItsSavedReceiptAgain` | A creation the phone applied gets its saved receipt, even after the alarm rang |
| `ReconcileTest#aCreationWhoseRegistrationWasInterruptedStaysUncertain` | No answer while Android may still ring the alarm |
| `ReconcileTest#aChangeThePhoneNeverHadIsReportedNotDeliveredAndARepeatGetsItsFirstAnswer` | Updates and cancellations the phone never had are answered `not_delivered` once and leave the alarm unchanged |
| `ReconcileTest#aCancellationThePhoneNeverHadDoesNotStopACreation` | Only an applied cancellation stops a later creation |
| `ReconcileTest#aChangeThePhoneAnsweredGetsThatAnswerAgain` | Saved answers to an update and a cancellation are sent again |
| `DeliveryTest#anAlarmThatNeverReachedThePhoneIsReportedNotDeliveredAndNeverSet` | End to end with the local Worker: the phone is unreachable until after the alarm's time, Claude's lookup changes from `expired` to `not_delivered`, one notice is posted and no alarm is set |

## The ringing screen in tests (#61)

The Compose test rule draws the frames of every window in the app, the ringing screen included, and only while the test is calling the rule. The ringing tests used to wait with UiAutomator alone, so the ringing screen kept its first frame. When Android delivered two alarms due together a moment apart, the screen opened with one and never showed the other, and `RingingTest#alarmsDueTogetherShareOneSoundAndScreenAndAreDismissedTogether` timed out waiting for "Take passport". Ringing-screen waits now go through `composeRule.waitForText(phone, …)` in `ScreenWaits.kt`, which waits with `composeRule.waitUntil` around the same UiAutomator check and timeouts. No assertion changed.

| Check | Commit | Result |
| --- | --- | --- |
| `RingingScreenUpdateTest` before the change | `dd59f35` (#59), and with #51 (#52) | Failed at line 45 both times: the second alarm never appeared ([run 50273363514](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50273363514), [run 50273388049](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50273388049)) |
| `RingingScreenUpdateTest` with the change | `67a62f3` | 1/1 ([run 50282565720](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50282565720)) |

## Screens and background changes (#51)

The alarm list and the ringing screen collect app state through `collectOnMainThread`, which collects on the main thread. Delivery changes the alarms on a WorkManager thread. Before this, the screens collected in the composition's own context. Under the Compose test rule that context does not move to the main thread, so the worker's thread recomposed and applied the alarm list while the main thread was destroying it, and Compose stopped the app at `Preconditions.kt:26`. This was seen twice in `DeliveryTest`, on #11's and #14's merged runs. The shipped app's own context normally moves this work to the main thread, so the crash is not known to reach a phone.

### Checks

| Check | Commit | Result |
| --- | --- | --- |
| `ui.ScreenStateTest` before the fix | `aea49de` | Failed at its thread check, as intended |
| `DeliveryTest` with the fix | `d985b6c` | 17/17 |
| Full suite with the fix | `3558b0f` | 138/139. `ScreenStateTest` and all of `DeliveryTest` passed. `RingingTest#alarmsDueTogetherShareOneSoundAndScreenAndAreDismissedTogether` failed waiting for "Take passport" on the open alarm screen; see below |
| `RingingScreenUpdateTest` (#61) with and without the fix | `a42932f`, and `dd59f35` on #59 | Failed at the same line both times: the open alarm screen never showed the second alarm |

The `RingingTest` miss is not caused by this change. Under the test rule, the alarm screen only draws new frames while the test calls the Compose rule, and the ringing tests wait with UiAutomator. When Android delivers two alarms due together a moment apart, the screen opens with one and never shows the other. #61 tracks that test-only problem.

The debug, instrumentation and `devicetest` APKs built with JDK 17, the unit tests passed and `lintDebug` reported 0 errors. `PairingScreen` still finishes its requests after `withContext(Dispatchers.IO)`, which under the test rule can also resume off the main thread. It has not failed, and this change leaves it as it is.

## Disconnecting one assistant (#20)

The list opens from **Settings › Connected assistants** (#23). It shows each assistant with its name, the date it was allowed, its last request (see below), a **Disconnect** action and a way to connect another one.

Disconnect asks first and explains what survives: the assistant can no longer view or change alarms, its requests that have not reached the phone are discarded, alarms already on the phone stay, other assistants stay connected, a change it asked for may already have taken effect, and using it again needs a new code.

- The phone saves the disconnection in `revoking-<origin>` in no-backup storage and only then removes the approval, so the grant is blocked at once, even after a crash. Commands for it are ignored even if a fetch returns them.
- It then posts `/phone/revoke`. If the Worker cannot be reached, the assistant stays listed as **Disconnect pending** with a warning that the server may still allow access, and a network-constrained `RevocationWorker` keeps trying with growing gaps.
- Every fetch sends waiting disconnections first and fetches nothing if one cannot be sent. A refusal from the Worker is final and the grant stays blocked.
- Approvals now store the assistant's name. Older approvals have none and show as Claude, the only assistant the Worker has named so far.

| Check | Where |
| --- | --- |
| Name and connection date for each assistant | `DisconnectTest#listsEachAssistantWithItsNameAndConnectionDate` (JVM) |
| Only the chosen assistant is revoked and blocked | `DisconnectTest#disconnectingOnlineRevokesOnlyThatAssistant` |
| Offline: blocked at once, also after a restart, and shown as pending | `DisconnectTest#disconnectingOfflineBlocksAtOnceAndShowsItAsPending` |
| The revocation goes before the next fetch and is sent once | `DisconnectTest#reconnectingSendsTheRevocationBeforeFetchingWork` |
| No fetch while the revocation cannot be sent | `DisconnectTest#noWorkIsFetchedWhileTheRevocationCannotBeSent` |
| Disconnecting the last assistant offline still reaches the Worker | `DisconnectTest#disconnectingTheLastAssistantOfflineStillSendsTheRevocation` |
| A refused revocation is not retried and the grant stays blocked | `DisconnectTest#aRefusedRevocationIsNotRetriedAndTheAssistantStaysBlocked` |
| Pairing again never unblocks the old grant | `DisconnectTest#pairingAgainMakesANewGrantAndLeavesTheOldOneBlocked` |
| A disconnection cut short by a crash is finished later | `DisconnectTest#anInterruptedDisconnectionIsFinishedLater` |
| The list, its dates and Connect another assistant | `AssistantsTest#showsEachAssistantWithItsConnectionDateAndADisconnectAction` |
| The confirmation and what it says survives | `AssistantsTest#confirmsAndExplainsWhatSurvivesBeforeDisconnecting` |
| Disconnect pending and its warning | `AssistantsTest#aPendingDisconnectionWarnsThatTheServerMayStillAllowAccess` |
| No assistants | `AssistantsTest#withNoAssistantsOffersToConnectOne` |

Not tested: a physical phone, and the whole flow on an emulator against the local Worker.

## Outcomes for the assistant that created an alarm (#29)

The phone keeps a small record of how each alarm an assistant created ended, so that assistant can tell why the alarm left the list. Recent stays on the phone and is unchanged. Alarms the person created get no record.

- A record holds the alarm ID, the creating grant, when the alarm was due, the outcome, when it ended and the external reference if there was one. It has no label, metadata or other details. One alarm has one record, the latest way it ended. They live in `outcomes.json` in app-private storage, apart from `recent.json`.
- The outcomes are `deleted` (the person deleted it), `dismissed` (Completed in Recent), `missed`, `skipped` (at the alarm's time, as in Recent) and `cancelled` (an assistant cancelled it).
- A deletion is shared only once the person can no longer undo it: when the Undo notice ends, another deletion replaces it, the app restarts, or Undo comes after the alarm's time and the alarm stays deleted. Undo removes the record, so no false deletion is ever sent.
- A record goes seven days after its alarm was due, not seven days after it ended, so an alarm deleted a month early is reported until a week after its time. Records go when the app opens, while the list is on screen and when another alarm ends. For a snoozed alarm, count from the final snoozed ring time.
- Each list sent to the Worker carries the records of assistants still connected on this phone as `outcomes`. Disconnecting an assistant forgets its records on the phone at once. A list built later drops any record of an assistant that is no longer connected, in case a disconnection was cut short.

See [the Worker side](../worker/README.md#outcomes-of-an-assistants-alarms-29) for what the assistant reads.

| Check | Where |
| --- | --- |
| Each of the five endings is kept for the creating assistant, with its time, due time and reference, outlasting a restart, while deletions and cancellations stay out of Recent | `alarm.OutcomeTest#eachWayAnAssistantsAlarmEndsIsKeptForThatAssistant` |
| Alarms the person created are never recorded | `alarm.OutcomeTest#alarmsThePersonCreatedAreNeverShared` |
| Undo leaves no deletion behind | `alarm.OutcomeTest#undoingADeletionLeavesNoDeletionBehind` |
| A deletion is shared once it can no longer be undone | `alarm.OutcomeTest#aDeletionIsSharedOnceItCanNoLongerBeUndone` |
| Records go seven days after the alarm was due, also for an early deletion | `alarm.OutcomeTest#aRecordStaysUntilSevenDaysAfterItsAlarmWasDue` |
| Disconnecting forgets only that assistant's records | `alarm.OutcomeTest#disconnectingAnAssistantForgetsItsRecordsOnly` |
| End to end through the local Worker: no outcome after an undone deletion, then a cancellation and a deletion reach Claude with only the shared fields, never Recent or the label | `DeliveryTest#claudeLearnsHowItsAlarmsEndedButNotAnUndoneDeletion` |
| The approval prompt says what Claude learns about its ended alarms and for how long | `pairing.ApprovalTest#disclosesWhatClaudeLearnsAboutItsEndedAlarmsAndForHowLong` |

### Checks

On 18 December 2026 on a disposable cloud machine with JDK 17 and Android SDK 36, branched from `integration/agent-alarm` at `e898569`, the debug, instrumentation and `devicetest` APKs built, the unit tests (20) passed and `lintDebug` reported no errors. `ci/test_runner.py` and the other CI tests passed (32). `ci/android-tests.py list` finds 191 instrumentation methods. Worker `npm test` passed 119 with 4 skipped.

- `alarm.OutcomeTest` was run first against a version that recorded nothing: 5 of its 6 cases failed on their assertions ([run 50357389329](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50357389329)); the sixth, that the person's own alarms are never shared, cannot fail on such a version. With the change all 6 passed ([run 50359784145](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50359784145)).
- On the GitHub-hosted API 36 emulator: `DeliveryTest` 22 of 22 with the local Worker ([run 50361432906](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50361432906)), `pairing.ApprovalTest` 3 of 3 ([run 50364588700](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50364588700)), `alarm.ControlTest` 18 of 18 ([run 50366222473](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50366222473)) and `alarm.CancelTest` 8 of 8 ([run 50367975908](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50367975908)), each on the first attempt. The new `DeliveryTest` and `ApprovalTest` cases were not run red first.

The repeated snooze regression test failed one second before the expected expiry on [run 50491402744](https://github.com/harshtandon6062/alarm-mcp/actions/runs/50491402744). It also checks that the record expires exactly at the seven-day boundary. Physical phone testing remains pending. The full suite runs at integration.

## Appearance and Settings (#23)

The top bar always has a **Settings** button (a gear). **Connect assistant** stays next to it until an assistant is connected, and Settings keeps it either way. Settings offers:

- **Connected assistants**, the list above. Each row now also says when that assistant's last request reached this phone, or **No requests yet**. The phone notes a request the first time a fetch returns it from a connected assistant, in `activity-<origin>` in no-backup storage, and ignores the same request fetched again. Reads of the alarm list go to the Worker only, so they don't count. The note goes once the disconnection reaches the Worker.
- **Appearance**: System default, Light or Dark, kept in the app's own preferences and applied to every screen of the app, including the system bar icons. The ringing screen stays dark whatever is chosen.
- **Permissions**, which opens Android's settings page for Agent Alarm.
- **About**: the version, **How to connect an assistant** (the connection steps), and **Privacy policy**, **Terms of use**, **Help** and **Report a problem**. Their addresses come from `-PprivacyUrl`, `-PtermsUrl`, `-PhelpUrl` and `-PreportUrl` (https only). A build without an address leaves that row out, so debug builds show none of the four until the addresses exist.

Without a Worker origin, as in a release build without `-PworkerOrigin`, Settings leaves out the two connection rows.

| Check | Where |
| --- | --- |
| A fetched request becomes only its own assistant's last activity, kept across restarts | `AssistantActivityTest#aRequestThatReachesThePhoneBecomesOnlyItsOwnAssistantsLastActivity` (JVM) |
| No activity before the first request | `AssistantActivityTest#anAssistantHasNoActivityUntilItsFirstRequestArrives` |
| The same request fetched again does not move it; a new one does | `AssistantActivityTest#theSameWaitingRequestFetchedAgainDoesNotMoveTheLastActivity` |
| Disconnected or unknown assistants record nothing | `AssistantActivityTest#requestsFromADisconnectedOrUnknownAssistantRecordNothing` |
| Last request, or No requests yet, in the list | `AssistantsTest#showsWhenEachAssistantLastSentARequest` |
| The chosen appearance is selected and a new choice is reported | `SettingsScreenTest#theCurrentAppearanceIsSelectedAndChoosingAnotherReportsIt` |
| Connected assistants, Permissions, connection steps and Back | `SettingsScreenTest#connectedAssistantsPermissionsAndConnectionInstructionsEachOpen` |
| No connection rows without a Worker | `SettingsScreenTest#withoutAnAssistantServiceTheConnectionRowsAreLeftOut` |
| Version and each link's address | `SettingsScreenTest#aboutShowsTheVersionAndOpensEachLink` |
| A link without an address is left out | `SettingsScreenTest#aLinkThisBuildHasNoAddressForIsLeftOut` |
| Settings opens from the list; Back and the Back key return | `SettingsTest#settingsOpensFromTheAlarmListAndBackReturnsToIt` |
| Dark applies to the app and survives the screen being recreated | `SettingsTest#aChosenAppearanceAppliesToTheWholeAppAndIsKept` |
| System default follows a dark phone, and Light overrides it | `SettingsTest#systemDefaultFollowsThePhoneAndLightOverridesIt` |
| Permissions opens Android's settings, and Back returns | `SettingsTest#permissionsOpenAndroidsSettingsForTheApp` |
| Connected assistants opens the list, and Back returns to Settings | `SettingsTest#connectedAssistantsOpensTheirListAndBackReturnsToSettings` |

`SettingsTest` reads the list's colour from its pixels. The ringing screen's darkness in light appearance is `RingingTest`'s existing check. Not tested: a physical phone, TalkBack, and real addresses for the four links.

## After the last assistant goes (#21)

The phone changes nothing here. Disconnecting the last assistant leaves its alarms, Recent and their schedule alone, and Recent never leaves the phone. Once no assistant is approved, the phone sends no list and fetches nothing. When the person pairs again, the first contact after Allow registers the push token, fetches and sends the whole current list, which is the fresh list the Worker now waits for, because it deleted its copy when the last assistant went (see the [Worker notes](../worker/README.md#after-the-last-assistant-goes-21)).

| Check | Where |
| --- | --- |
| End to end with the local Worker: Claude sets an alarm and Recent holds a dismissed one; Claude asks for a second alarm and the person disconnects before it reaches the phone; the phone's alarms and Recent are unchanged; after pairing again Claude sees no list until the phone sends one, then sees only the phone's alarms; the second alarm is never set | `DeliveryTest#afterTheLastAssistantGoesLocalAlarmsStayAndPairingAgainSharesOnlyAFreshList` |

## Muted alarm volume (#104)

As Google Clock (AOSP DeskClock) does, the list shows "Alarm volume muted" with Unmute while
something could ring and Android's alarm volume is zero or muted. Unmute sets the alarm volume to
11/16 of its range and shows Android's volume slider, only when tapped. The banner re-checks when
the app resumes and on Android's volume-change broadcast. Android 9 and later keep the emulator's
alarm volume at 1 or above, so `access.AlarmVolumeWarningTest` swaps in a stand-in alarm stream;
Android's real volume-change broadcast and its real lowest volume are still used.

| Behaviour | Test method |
| --- | --- |
| Warn about a muted volume only once something could ring, and leave the volume alone | `AlarmVolumeWarningTest#aMutedAlarmVolumeIsShownOnceAnAlarmCouldRingAndOpeningTheAppLeavesItAlone` |
| Unmute raises the volume to 5 of 7 only when tapped, and the banner clears | `AlarmVolumeWarningTest#unmuteRaisesTheVolumeOnlyWhenTappedAndTheBannerClears` |
| Follow volume changes while open and on return | `AlarmVolumeWarningTest#theBannerFollowsVolumeChangesMadeWhileTheAppIsOpenAndWhenItReturns` |
| Readable warning and a 48 dp Unmute at the largest text | `AlarmVolumeWarningTest#atTheLargestTextTheWarningAndUnmuteStayReadable` |
| No warning at Android's lowest real alarm volume | `AlarmVolumeWarningTest#theLowestRealAlarmVolumeShowsNoWarningAndIsLeftAlone` |

Not covered on the emulator: a real zero alarm volume, and Unmute falling back to Sound settings
when Android refuses. Release-candidate phone check: with an alarm set, lower the alarm volume to
zero, open the app and see "Alarm volume muted"; tap Unmute and see Android's volume slider at about
two thirds with the banner gone; then let an alarm ring audibly.
