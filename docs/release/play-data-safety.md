# Play listing, permissions and Data safety

Answers for Play Console > App content, matched to what the code on `integration/agent-alarm` (cdf5818) does. Check them again against the release commit, and change the answers if the code has changed. Google's definitions: collecting means sending data off the phone, including through an SDK; sharing means passing it to a third party, and a service provider acting on the developer's behalf is not a third party ([Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469)).

## What leaves the phone

Nothing leaves the phone until the person pairs an assistant. Local alarms, ringing, snooze and Recent work offline with no sign-in. The Firebase Messaging SDK's automatic start is off in the manifest; the app asks Firebase for a push token only when it contacts the Worker after pairing.

| Data | Sent by | Sent to | Why | Kept |
| --- | --- | --- | --- | --- |
| Current alarm list: alarm IDs, revisions, times, snooze time, on/off state, labels, who created and last changed each alarm, and the assistant-supplied fields `external_source`, `external_id`, `reference_time`, `offset_minutes` and custom `metadata` | Phone, while an assistant is paired | Agent Alarm Worker on Cloudflare | Lets paired assistants read and manage alarms | Replaced by each new list. Deleted when the last assistant is disconnected |
| How an assistant's own alarms ended: alarm ID, the assistant's reference, outcome and time, no label or metadata | Phone | Worker | Lets the creating assistant see what happened (#29) | Seven days after the alarm's final ring time, or until that assistant is disconnected |
| Alarm requests from assistants: requested time, zone, label, references, metadata, idempotency key | The assistant | Worker, then the phone | Delivering the change | Details removed once delivered or expired; IDs and outcome kept seven days; a minimal replay guard until the request could no longer apply |
| Installation ID: a SHA-256 hash of a random 256-bit key created on the phone | Phone | Worker | Tells one installation from another | While any assistant is paired, plus minimal security records after |
| Push token from Firebase Cloud Messaging, and the Firebase installation ID inside the SDK | Phone | Google Firebase, and the token to the Worker | Waking the phone for new requests. The push message carries only a constant sync flag | Token deleted on final disconnect or when Google rejects it |
| Pairing code, approval and OAuth records | Phone and assistant | Worker | Pairing and authorizing each assistant | Codes expire in five minutes. Refresh tokens last 90 days from last use |
| Hashed IP address | Every pairing request | Worker | Rate limiting code guesses | About one minute |

Never sent: Recent alarms, anything from the phone's calendar, contacts or location, analytics, crash reports or advertising IDs. The app has no ads and no analytics SDK. Android logs stay on the phone, and the app's log lines contain no labels, metadata, sound file names or personal details (#26, PR #91). The Worker logs only an FCM HTTP status and, on an internal error, the tool name, error kind and code locations.

Firebase itself documents that the Messaging SDK collects the app version and a per-installation Firebase ID for delivering messages, encrypted in transit ([Firebase Play disclosure](https://firebase.google.com/docs/android/play-data-disclosure)).

## Data safety form

- **Does your app collect or share any of the required user data types?** Yes.
- **Is all of the user data collected by your app encrypted in transit?** Yes. A release build accepts only an `https://` Worker origin, and Firebase uses HTTPS.
- **Do you provide a way for users to request that their data is deleted?** Yes: Settings > Connected assistants > Disconnect for each assistant deletes the server copy of the alarm list when the last one goes, and uninstalling removes everything on the phone. See the gap below before answering.

| Data type | Collected | Shared | Ephemeral | Required or optional | Purpose |
| --- | --- | --- | --- | --- | --- |
| App activity > Other user-generated content (alarm times, labels, assistant references and metadata) | Yes | No | No | Optional (only when an assistant is paired) | App functionality |
| Device or other IDs (installation ID, FCM token, Firebase installation ID) | Yes | No | No | Optional | App functionality |

Everything else: not collected. Cloudflare and Google Firebase act as service providers, so nothing counts as shared.

One judgement call for Harsh: an assistant may fill `external_source`, `external_id` and `reference_time` from a calendar event. The app never reads a calendar, so the draft does not declare Calendar events. Declaring it as well is the more cautious answer and costs nothing but a longer listing.

## Deleting data

- **On the phone.** Uninstalling deletes all app data. Backups are off (`allowBackup="false"`).
- **On the server.** Disconnecting the last assistant deletes the alarm list, the push token and request details, and keeps only minimal records that stop old requests being replayed. Those records end with the normal seven-day retention.
- **Lost phone.** If the phone is lost, reset or uninstalled while an assistant is still paired, nothing tells the Worker, and nobody can ask for deletion by person: the Worker knows installations only by a hashed random key. So the Worker deletes an installation's data automatically 90 days after the phone's last authenticated contact, within a day after the 90 days end. Assistant activity alone does not extend it. Only the IDs of its assistant grants stay, for 90 more days, so their tokens are refused until they can no longer renew; then nothing remains (#95, [ADR 0011](../adr/0011-server-capacity-and-retention.md)). Built for the current candidate. The privacy policy draft states the limit.

### Account deletion requirement

Google requires an in-app and web deletion path for apps that let people create an account ([account deletion requirements](https://support.google.com/googleplay/android-developer/answer/13327111)). Agent Alarm has no accounts: no sign-up, user name, email or password. Pairing gives one assistant revocable access to one installation. The draft answer is that the app does not let users create accounts. If Google treats pairing as an account, the web resource is the published privacy policy's deletion section and the in-app path is Settings > Connected assistants.

## Permissions and declarations

| Permission | Why | Play Console |
| --- | --- | --- |
| `SCHEDULE_EXACT_ALARM` | Rings at the exact minute. The person allows it in Android settings, and the app explains why first | Answer the exact-alarm question as an alarm clock app. The app does not request `USE_EXACT_ALARM` ([permissions policy](https://support.google.com/googleplay/android-developer/answer/16558241)) |
| `USE_FULL_SCREEN_INTENT` | Shows the ringing screen over the lock screen | Full-screen intent declaration: core functionality is alarms ([requirements](https://support.google.com/googleplay/android-developer/answer/13392821)) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` | Keeps a ringing alarm playing. Android allows the `systemExempted` type for apps holding exact-alarm access ([service types](https://developer.android.com/develop/background-work/services/fgs/service-types)) | Foreground service declaration for `systemExempted`: a ringing alarm the person must hear; deferring it means a missed alarm. Play may ask for a short demonstration video of an alarm ringing |
| `POST_NOTIFICATIONS` | Ringing controls and missed-alarm notices | None |
| `RECEIVE_BOOT_COMPLETED` | Restores alarms after a restart | None |
| `INTERNET`, `WAKE_LOCK`, `VIBRATE` | Assistant delivery, ringing, vibration | None |

## Other App content answers

- **Ads:** no ads.
- **App access:** see [reviewer access](reviewer-access.md#google-play-reviewers).
- **Content rating:** a utility. No violence, sexual content, gambling or user-to-user communication. Assistants are the user's own.
- **Target audience:** not designed for children. Choosing only ages 13 and over keeps the app outside the Families policy. Harsh's choice.
- **Government, financial, health, news features:** none.
- **Privacy policy URL:** `https://harshtandon6062.github.io/alarm-mcp/privacy/`, from [site/privacy.md](../../site/privacy.md), once Harsh publishes it.
