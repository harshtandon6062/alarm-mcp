# Reusing the 16 December Worker for production

Harsh's preference (20 December): reuse the hosted Worker from the 16 December live test as the production Worker, if it passes a configuration and security review, and create a separate staging Worker later. This page is that review, done from the repository only. Its hosted address and live configuration are not in the repository, and this task deployed nothing, read no live data and sent no request to it.

## What the repository says about the 16 December deployment

- It ran the code of 16 December, around `dcdc8e7`, before #13 to #23 and #29. It is far behind `integration/agent-alarm`. An Agent Alarm connector in Harsh's Claude currently offers only `set_alarm` and `list_alarms`, which fits that age: `update_alarm` and `cancel_alarm` came later.
- For the lost-acknowledgement check it temporarily ran [`worker/test/drop-ack.js`](../../worker/test/drop-ack.js) as its entry point, with a `DROP_ACK_UNTIL` variable. The [record](../../android/README.md#unattended-claude-runs-6) says the normal Worker was restored straight after. The wrapper only added a single dropped confirmation before that instant and left one `dropped-ack` marker in that phone's storage; the current code never reads it.
- Its live configuration is the ignored `worker/wrangler.live.jsonc`, a copy of `wrangler.jsonc` with the public origin, `workers_dev: true`, `preview_urls: false` and the hosted KV namespace. Its FCM service account is the Worker secret `FCM_SERVICE_ACCOUNT`.

## Review

| Area | Finding | Action |
| --- | --- | --- |
| Entry point | The release must run `src/index.js`. `test/drop-ack.js`, `test/worker.js`, `test/storage-fault.js` and `test/approval-fault.js` are test entry points only. `src/` has no test routes or switches: its only bindings are `ORIGIN`, `COMMANDS`, `PAIRING`, `OAUTH_KV` (through the OAuth provider) and the `FCM_SERVICE_ACCOUNT` secret | Deploy from a clean checkout of the approved release commit with `main: "src/index.js"`. Remove `DROP_ACK_UNTIL` from the live config and the dashboard if it is still there |
| Durable Object migrations | Unchanged since 16 December: `v1` adds the `Pairing` SQLite class, `v2` the `Commands` class. No new class, rename or deletion since | Keep both tags exactly as they are in the live config. No new migration is needed |
| Stored data | The one table that existed on 16 December, `requests`, has the same columns today; every later table is created on first use (`CREATE TABLE IF NOT EXISTS`). Pairing tables are unchanged. Old requests are long past their deadlines, so housekeeping turns them into seven-day history and then deletes them, but only when that phone's storage is next contacted | Compatible as far as the code shows. Not proven against the live data: see the staging step below |
| OAuth grants | The 16 December grant predates the `grant_id` metadata added in #20, so disconnecting it from the phone works but its stored OAuth record is cleaned up only at its next renewal or expiry. Its refresh token lapses 90 days after last use | After the deploy, Harsh disconnects the old connection on the phone, removes the old connector in Claude, and pairs afresh with the release build |
| Test data | The 16 December installation's storage still holds the test requests (three alarms and their history), the `dropped-ack` marker and an FCM token. A new install of the release build makes a new installation, which leaves the old one untouched | Either update the old test app in place before disconnecting, so its storage is contacted and cleaned, or ask before deleting that Durable Object's data. Deleting data needs Harsh's approval |
| Origin and hostnames | The Worker answers 404 to any host other than `ORIGIN`, so preview and alternate hostnames cannot serve it | Set `ORIGIN` to the exact public `https://` origin, keep `preview_urls: false` |
| Transport | The Worker accepts only Claude's OAuth callback with S256 PKCE. Pairing codes travel in POST bodies, never URLs. Requests over 64 KB are refused. Code generation, authorization and entry are limited to 25 a minute per hashed IP | None |
| Logging | The Worker logs only an FCM HTTP status, and on an internal error the tool name, error kind and code locations. Cloudflare's own request logs (Workers Logs or Logpush) record URLs and IP addresses if turned on | Keep observability off, or on with short retention; the privacy policy assumes no request logs beyond Cloudflare's own operation |
| FCM credentials | The sender reads `project_id`, `client_email` and `private_key` from the secret and never sends them to the phone | The service account should hold only the Firebase Cloud Messaging sending role. It must be in the same Firebase project as the release build's `firebase.xml` |
| Release build | The app reads the origin from `-PworkerOrigin`. #27 now makes a release build fail unless that value is an `https://` origin with no path or trailing slash | Build with `-PworkerOrigin=https://<production origin>` (see [signing and upload](signing-and-upload.md)). The origin is not a secret, but it stays out of Git so staging and production builds differ only by a build value |
| Address | A `workers.dev` address shows the Cloudflare account's subdomain in the connector URL. The Claude directory expects the server's domain to match the service | Optional: a custom domain later. That costs money, so it is Harsh's call |

## Before deploying: what Harsh provides or approves

Please send these, with secrets removed. Nothing here is a password or key.

1. **The hosted origin**, for example `https://agent-alarm.<subdomain>.workers.dev`. With it I can make read-only checks without credentials: the OAuth metadata, that `/mcp` refuses unauthenticated calls, and that other paths answer 404.
2. **`worker/wrangler.live.jsonc`** with the `account_id` line removed. I check `main`, `ORIGIN`, `workers_dev`, `preview_urls`, migrations, bindings, variables (especially `DROP_ACK_UNTIL`) and observability.
3. **Output of `npx wrangler deployments list --config wrangler.live.jsonc`** and **`npx wrangler secret list --config wrangler.live.jsonc`** (names only). This shows which version is live and whether anything besides `FCM_SERVICE_ACCOUNT` is set.
4. **The Firebase project ID** used by the 16 December release build and the service account's role names (not its key).
5. **Whether Workers Logs or Logpush is turned on** for this Worker, and its retention.

Then approve, each separately:

- **A staging check first (recommended).** Deploy the release candidate to a new staging Worker with its own KV namespace and pair a spare phone or emulator there. That needs new infrastructure, so it waits for your yes. Without it, the first run of current code against the 16 December data is in production.
- **The production deploy** from the approved release commit, with `npx wrangler deploy --config wrangler.live.jsonc`.
- **Cleaning the old test data**: update the 16 December test app in place and disconnect it, or delete that installation's storage.
- **Keeping the existing FCM service account key.** It is not rotated unless you ask; if it was ever saved outside a password manager, rotating it before release is the safer choice.

## After the deploy, before the closed test

1. Pair the release build afresh and run the phone checklist from the release candidate, including the gaps the 16 December run left: battery, mobile data and a reboot.
2. Check that the connector in Claude lists all four tools with their titles.
3. Disconnect and remove the 16 December connection.
