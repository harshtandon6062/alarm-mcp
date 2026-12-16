# Agent Alarm for Android

Needs JDK 17 and the Android 36 SDK, with `ANDROID_HOME` set or `sdk.dir` in `local.properties`.

```sh
./gradlew assembleDebug
./gradlew connectedDebugAndroidTest
```

The instrumented tests use a Google Play API 36 emulator. They change exact alarm access, set and remove a screen lock PIN, move the clock, and clear the app's data, so do not run them on a phone in use. Uninstall the app first: one test needs exact alarm access to start denied. Remove any `adb reverse` for port 8787, which the pairing tests use.

Tests that withdraw exact alarm access live in `devicetest`, outside the app's process, because Android kills the app when access is withdrawn.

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
