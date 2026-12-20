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
4. Send feedback through Settings > About > Report a problem, or the form or email Harsh gives you. Say what you did, what you expected and what happened. Never include screenshots of alarms you want kept private.

Google's production application asks how testers were recruited and used the app and what feedback came in ([testing requirements](https://support.google.com/googleplay/android-developer/answer/14151465)), so keep a dated record of each report.

## Claude directory reviewers

The directory asks for a remote HTTPS server, OAuth for authenticated services, a `title` and the right `readOnlyHint` or `destructiveHint` on every tool, documentation and privacy policy URLs, a support contact, an icon, and "test account credentials for reviewers" for "a fully populated account" ([submission guide](https://claude.com/docs/connectors/building/submission), [review criteria](https://claude.com/docs/connectors/building/review-criteria)). New listings are scanned automatically and listed as Community connectors; some are escalated to Verified review, where reviewers run each tool.

What is ready:

- The Worker accepts only Claude's OAuth callback with S256 PKCE, over HTTPS once hosted.
- Every tool now has a title and hints (#27): `list_alarms` is read-only; `set_alarm` only adds an alarm and is not destructive; `update_alarm` and `cancel_alarm` change or remove alarms and are destructive, so Claude asks before each call. Each tool is idempotent with the same key. `worker/test/annotations.test.js` checks this.
- The descriptions say what each tool does and give no instructions about other tools.

What is not:

- **Reviewer credentials.** There is no account to hand over. A reviewer needs an Android phone or emulator with the app from Google Play, then follows the pairing steps; the code comes from their own phone. Fill the portal's Test & launch step with the Play link and the pairing steps. If Anthropic's reviewers cannot install an Android app, the options are a call with Harsh during review, or a reviewer mode, which #1 defers "unless required". That choice is Harsh's at submission time, after asking `mcp-review@anthropic.com`.
- **Hosted Worker, published pages and Play listing.** All three must exist before submission.
- **Read-only first use.** `list_alarms` returns no alarms until the phone has some. A populated review needs a few alarms set on the reviewer's phone first; the steps above ask for that.

Suggested listing text, for Harsh to edit:

- **Name:** Agent Alarm
- **One-liner:** Let Claude set real, audible alarms on your Android phone.
- **Use cases:** wake-up and leave-by alarms for calendar commitments; checking and moving alarms; cancelling alarms that are no longer needed.
- **Before connecting:** an Android phone with Agent Alarm from Google Play.
- **Reads and writes:** both.
