# Agent Alarm for Android

Needs JDK 17 and the Android 36 SDK, with `ANDROID_HOME` set or `sdk.dir` in `local.properties`.

```sh
./gradlew assembleDebug
./gradlew connectedDebugAndroidTest
```

The instrumented tests use a Google Play API 36 emulator. They change exact alarm access, set and remove a screen lock PIN, and clear the app's data, so do not run them on a phone in use. Uninstall the app first: one test needs exact alarm access to start denied.

Debug builds pair with the [local Worker](../worker/README.md) at `http://127.0.0.1:8787` after `adb reverse tcp:8787 tcp:8787`. Release builds take `-PworkerOrigin=https://…` and hide Connect assistant without it.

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

On 16 December 2026 both debug APKs built and `lintDebug` reported no errors. These device tests have not run yet. The other device tests have not been repeated since the editor changed.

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
  -e class com.harshtandon.alarmmcp.DeliveryTest \
  com.harshtandon.alarmmcp.test/androidx.test.runner.AndroidJUnitRunner
```

The test approves a local OAuth flow, registers a synthetic token and delivers the intercepted wake-up twice through Android's Firebase broadcast receiver. It checks the MCP outcome, the exact system alarm instant and the visible list. Stop the driver when finished. No physical device or Google service is needed for this check.

On 16 December 2026, both debug APKs built with JDK 17 and the API 36 software emulator passed `DeliveryTest` in 7.778 seconds. The Worker returned confirmed and Android showed one labelled alarm at the expected system instant after two wake-ups. Live FCM token issuance, Google transport and the unattended locked-phone run remain unverified.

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

Limits of this evidence:

- **Request 2 proves recovery from a lost confirmation, not push delivery.** Its push missed the run. The owner opened the app at 21:29 to collect the request, and again at 21:32 to resend the confirmation. Claude correctly reported `queued` in the meantime. An alarm due within that gap would have been missed.
- The push was late, not lost. The Worker sends only during the ten-second wait, and the phone received that push at 21:33:17, so Google had accepted it from the Worker version with the temporary wrapper. Google Play services had held one connection since 19:43 and logged no traffic on it after 21:21:17. Its 21:33:16 heartbeat closed the connection with an error, and the push arrived one second after it reconnected. Why the connection stopped working is unknown. The Worker does not record FCM's response. Delivery retries are tracked in #18.
- The phone was on USB power and Wi-Fi throughout. Doze on battery, mobile data and a reboot were not tested.
- Pairing itself was not recorded, because the traffic recorder had stopped. The stored grant and token, and the later calls, show that it succeeded.
