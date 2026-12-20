# Release candidate 1: physical phone checklist

Candidate: `integration/agent-alarm` at e5765ad, assembled on 20 December 2026. The emulator suite passed 250 of 250 on seven emulators, and the hosted checks passed (see [STATUS](../../STATUS.md)). Emulator passes don't count as hardware passes. These checks are mandatory before any release.

## Before the phone test (each step needs Harsh's yes)

1. **Redeploy the testing Worker** "agent-alarm" from e5765ad. It still runs ec9557c, but the app now needs the Worker's `POST /phone/time` (#111). Deploying is Harsh's step ([testing Worker](workers.md)).
2. **Build a testing APK from e5765ad** with `-PworkerOrigin=` the testing Worker's origin, the four page addresses (or `-PallowMissingReleaseValues=true` for a build that is never uploaded) and the testing `firebase.xml`. Origins and keys stay out of Git ([release build](signing-and-upload.md#release-build)).
3. On the phone, disconnect the old connection, remove the old connector in Claude, install the new build and pair afresh.

## On the phone

Use the AI+ Nova 2 Neo (Android 16), and a second phone (Pixel or Samsung) if possible.

1. **Live pairing and Claude.** Pair with the six-digit code and approve on the phone. Claude lists all four tools with their titles, and MCP version negotiation works after #112.
2. **Unattended delivery on battery.** Unplug the phone, lock it, let it sleep, then have Claude set an alarm a few minutes ahead over mobile data. It arrives and rings on the locked phone. Note the wake-up delay that the app logs (#102).
3. **Battery settings A/B (#102, #106).** Repeat step 2 with the phone's default battery settings and with Agent Alarm unrestricted, and note the delay each time. Harsh decides #106 after this.
4. **Independent cancel and update.** Claude moves one alarm and cancels another. The phone follows both, and nothing cancelled rings or shows in Recent.
5. **Reboot.** Set an alarm, restart the phone and unlock it. The alarm still rings.
6. **Locked ringing and #25.** Snooze and dismiss on the locked screen. Turn full-screen access off, and the ringing screen still opens over the lock screen from its notification without the PIN.
7. **TalkBack.** Read the list, the editor and the ringing screen, and dismiss an alarm with TalkBack.
8. **Zero alarm volume (#104).** With an alarm set, lower the alarm volume to zero, open the app and see "Alarm volume muted". Tap Unmute and see Android's slider at about two thirds with the banner gone, then let an alarm ring audibly.
9. **Missed notice without exact alarm access (#100).** Turn exact alarms off, let an alarm come due and don't open the app. The missed-alarm notice comes within about ten minutes, or within about an hour in Doze.
10. **Capacity messages (#146).** Optional: confirm the wording of a refused assistant alarm only if it comes up. The emulator covers the 100-alarm limit.
11. **Disconnect (#126).** Disconnect Claude on the phone. Claude's next call is refused, and the phone shows no connected assistant.

Record each result with the date, phone, build SHA and any delay, as in the 20 December staging phone report.
