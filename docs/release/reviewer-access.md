# Reviewer access and pairing

Google Play comes first, then the Claude directory (#1). Agent Alarm has no user accounts, so neither review can use a user name and password. Reviewers get the app and, for assistant features, pair their own Claude with it.

## Pairing steps

These are the steps the app shows on Settings > Connect assistant, for a build made with a hosted Worker origin.

1. Install Agent Alarm on an Android 8.0 (API 26) or later phone or emulator with Google Play services. Open it and allow exact alarms and notifications when the app asks.
2. On the phone, tap Connect assistant. Copy the connector URL it shows (`https://<worker host>/mcp`).
3. In Claude, open the connectors page, choose Add, then Add custom connector, and paste the URL. Free plans allow one custom connector ([Claude help](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp)).
4. Choose Connect. Claude opens Agent Alarm's page, which asks for a code.
5. On the phone, tap Generate code. Enter the six digits on that page within five minutes. A new code replaces the old one.
6. On the phone, tap Check for request, read what Claude will be able to do, and tap Allow.
7. Back in Claude, choose Continue. Then ask, for example, "Set an alarm for 7 AM tomorrow" or "What alarms do I have?".

To disconnect, open Settings > Connected assistants on the phone and choose Disconnect. Alarms already set stay.

## Google Play reviewers

Play asks for sign-in details whenever part of an app is behind a sign-in, and lets the developer explain unusual sign-ins under "Any other instructions" ([sign-in details](https://support.google.com/googleplay/android-developer/answer/9859455)). Draft for App content > App access:

- **Access:** All functionality is available without an account on this app. Setting, editing, ringing, snoozing, dismissing and Recent work offline with no sign-in.
- **Any other instructions:** "Optional assistant features connect the user's own Claude account to this phone. There is no Agent Alarm account or password. To try them, sign in to any Claude account (the free plan allows one custom connector) and follow these steps: [the seven pairing steps above]. The six-digit code is generated on the phone each time and expires after five minutes, so we cannot supply a fixed one."

If Play insists on credentials, Harsh can create a separate Claude account used only for review and give its sign-in. Never give his personal Claude account. Its sign-in may need an emailed code, which Play reviewers cannot receive, so test it first.

## Closed test testers

Send testers this, with the opt-in link:

1. Open the opt-in link on your Android phone, join the test and install Agent Alarm from Google Play. Stay opted in for at least 14 days; leaving restarts the count.
2. Set a few alarms of your own for real use: a nap, a reminder, tomorrow's wake-up. Try snooze, dismiss, turning one off, deleting and Undo.
3. Optional: connect Claude using the pairing steps and ask it to set, move, list and cancel alarms.
4. Report bugs through Settings > About > Report a problem, which opens GitHub Issues, or by the support email once Harsh confirms it. Issues are public: leave out alarm labels and screenshots of alarms you want kept private, and send privacy or security problems by email instead.

Google's production application asks how testers were recruited and used the app and what feedback came in ([testing requirements](https://support.google.com/googleplay/android-developer/answer/14151465)), so keep a dated record of each report.

## Claude directory reviewers

### Target: a Community listing first

Harsh's decision (20 December): submit for a Community listing first. Anthropic scans each submission automatically and lists it as a Community connector by default; some listings are escalated to Verified review, where reviewers run each tool by hand ([connector verification](https://claude.com/docs/connectors/verification), [review criteria](https://claude.com/docs/connectors/building/review-criteria)).

One point to recheck at submission time: Harsh read that Community listings need no test account. The copies of the [submission guide](https://claude.com/docs/connectors/building/submission), [review criteria](https://claude.com/docs/connectors/building/review-criteria) and [testing guide](https://claude.com/docs/connectors/building/testing) available here (fetched 20 December, stored copies dated September and October 2026) still say "Directory submission requires test credentials" and that the portal's Test & launch step asks for access instructions. Either way, the portal gets the reviewer instructions below: they are the access instructions, since Agent Alarm has no accounts.

What the directory checks, and where Agent Alarm stands:

| Requirement | Status |
| --- | --- |
| Remote server over HTTPS | The production Worker, once created ([workers](workers.md)) |
| OAuth 2.0 for an authenticated service | Done: Claude's callback only, S256 PKCE, approval on the phone |
| `title` and `readOnlyHint` or `destructiveHint` on every tool | Done in #27: `list_alarms` read-only; `set_alarm` additive; `update_alarm` and `cancel_alarm` destructive, so Claude asks before each. `worker/test/annotations.test.js` checks it |
| Narrow, accurate descriptions with no instructions to Claude about other tools | Met by the current descriptions |
| Documentation URL, privacy policy URL, support contact, icon | The site's help and privacy pages and the support email, once published and confirmed; the app icon |
| Tested as a custom connector in Claude | Do on the testing Worker, then again on production |
| No reviewer mode, no authentication bypass | Kept: reviewers pair like any user |

### Reviewer pairing instructions (for the portal)

To paste into the portal's access instructions, with the Play link and production address filled in:

> Agent Alarm sets alarms on an Android phone, so it needs an Android device and has no account or password. To test it:
>
> 1. On any Android 8.0 or later phone or emulator with Google Play, install Agent Alarm: `<PLAY LINK>`. Open it and allow exact alarms and notifications when asked.
> 2. Set two or three alarms in the app with labels (for example "Gym" tomorrow 7:00), so `list_alarms` has data to show.
> 3. In the app tap Connect assistant and copy the connector URL. In Claude, add it under Customize > Connectors > Add custom connector, or connect the directory listing, and choose Connect.
> 4. On the page Claude opens, enter the six-digit code from Generate code in the app (it expires after five minutes). In the app tap Check for request, then Allow. Back in Claude choose Continue.
> 5. Try: "What alarms do I have?" (`list_alarms`), "Set an alarm for 6:30 tomorrow called Airport" (`set_alarm`), "Move my Airport alarm to 6:00" (`update_alarm`), "Cancel the Airport alarm" (`cancel_alarm`). Each change appears in the app within seconds; Claude asks before `update_alarm` and `cancel_alarm`.
> 6. To finish, Settings > Connected assistants > Disconnect.
>
> Questions: `<SUPPORT EMAIL>`. A short video of these steps is at `<VIDEO LINK>`.

### Demonstration video script (about 2 minutes)

Record on the isolated test device below, with screen recording on the phone and the Claude window side by side. Show no personal account, notification or alarm.

1. **0:00 Opening (10 s).** Title card: "Agent Alarm: alarms Claude can set on Android". One sentence: an alarm clock app that Claude connects to.
2. **0:10 Local alarm (15 s).** Open the app on the test phone. Add "Gym, tomorrow 7:00" with the dial. Show the list and the countdown.
3. **0:25 Connect (35 s).** Tap Connect assistant, copy the URL. In Claude, add the custom connector and choose Connect. Generate the code on the phone, type it on the Agent Alarm page, tap Check for request, read the approval screen aloud briefly, tap Allow, choose Continue in Claude.
4. **1:00 Read (10 s).** Ask Claude "What alarms do I have?". Show the reply listing Gym.
5. **1:10 Create (15 s).** Ask "Set an alarm for 6:30 tomorrow called Airport". Show Claude's confirmation and the alarm appearing in the app.
6. **1:25 Change and cancel (20 s).** Ask to move Airport to 6:00, approve Claude's prompt, show the app update. Ask to cancel it, approve, show it gone.
7. **1:45 Ringing (10 s).** Cut to a pre-recorded clip of an alarm ringing on the locked test phone and being dismissed.
8. **1:55 Disconnect (5 s).** Settings > Connected assistants > Disconnect; the Gym alarm stays.

### Isolated test device for a Verified review

Only if Anthropic asks for hands-on access. Harsh's own phone is never used, lent or paired for a review.

- **Device.** A spare Android phone (Android 8.0 or later, Google Play), or an Android emulator image with Google Play if reviewers can run one. Factory reset before use. No SIM is needed; Wi-Fi only.
- **Accounts.** A new Google account made only for this device, used just for Play. No personal email, contacts, photos or other apps. The reviewer uses their own Claude account, so no Claude credentials are shared.
- **App.** Installed from the Play listing (closed test or production), pointed at the production Worker like any user's.
- **Data.** Only demonstration alarms with neutral labels.
- **Access for reviewers.** Preferred: reviewers follow the pairing instructions on their own device or emulator. If they cannot, Harsh can join a scheduled call and run the phone side (generate the code, tap Allow) while the reviewer drives Claude; the approval still happens on the phone, so nothing is bypassed. Shipping a device is a last resort, after which it is factory reset.
- **Afterwards.** Disconnect the reviewer's assistant in Settings, factory reset the device, and keep a dated note of what was shared.

Escalations about a submission go to `mcp-review@anthropic.com`, per the submission guide.

### Suggested listing text, for Harsh to edit

- **Name:** Agent Alarm
- **One-liner:** Let Claude set real, audible alarms on your Android phone.
- **Use cases:** wake-up and leave-by alarms for calendar commitments; checking and moving alarms; cancelling alarms that are no longer needed.
- **Before connecting:** an Android phone with Agent Alarm from Google Play.
- **Reads and writes:** both.
