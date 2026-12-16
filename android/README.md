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

## Ringing, snooze and missed alarms (#10)

Alarms that ring together share one sound, dark screen and notification. `RingingTest` creates them as assistant requests, which is the only way to add a label until #8. It moves the emulator's clock to reach each snooze. The timeout test waits ten real minutes.

| Behaviour | Result |
| --- | --- |
| Show every label on one screen with one sound, and dismiss all without unlocking | Pass |
| Postpone the whole group by ten minutes, three times in a row, and ring again together | Pass |
| Keep snoozed alarms in the list, marked Snoozed with their next ring | Pass |
| Snooze a locked phone with either volume button | Pass |
| Keep ringing with the controls available after Back | Pass |
| Snooze all and Dismiss all from the notification over another app | Pass |
| Keep the ringing screen dark in light appearance | Pass |
| Stop after ten unattended minutes and post a missed-alarm notification for each | Pass on the build before the label order fix, rerun pending |
| Leave request receipts unchanged after a snooze, dismissal or miss | Pass |

Run on 16 December 2026 on the API 36 software emulator. All but the timeout passed on the build that keeps labels in list order. The host crashed before the timeout test was repeated on it. The tests for group labels, snoozing, volume buttons and notification snoozing failed before their part of the change. The Back, dark screen and receipt checks never failed, and the timeout test was not run without the timeout.

A snooze lasts ten minutes from the moment it is chosen. Volume buttons snooze only while the ringing screen is showing. If exact alarm access is withdrawn, Snooze leaves the alarm ringing because it could not ring again on time.

Completed and missed alarms are saved on the phone with only their ID, time, label and outcome. Entries older than seven days are removed when the next alarm ends. Nothing shows them until #12. Restoring snoozes after a reboot is tracked in #11. A physical phone has not been tested.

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
