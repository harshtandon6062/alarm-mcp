# Reusing the 16 December Worker for production

Harsh's preference (20 December): reuse the hosted Worker from the 16 December live test as the production Worker, if it passes a configuration and security review, and create a separate staging Worker later. This page is that review, done from the repository and from read-only Cloudflare settings. This task deployed nothing, changed no setting and read no stored data.

## What the repository says about the 16 December deployment

- It ran the code of 16 December, around `dcdc8e7`, before #13 to #23 and #29. It is far behind `integration/agent-alarm`. An Agent Alarm connector in Harsh's Claude currently offers only `set_alarm` and `list_alarms`, which fits that age: `update_alarm` and `cancel_alarm` came later.
- For the lost-acknowledgement check it temporarily ran [`worker/test/drop-ack.js`](../../worker/test/drop-ack.js) as its entry point, with a `DROP_ACK_UNTIL` variable. The [record](../../android/README.md#unattended-claude-runs-6) says the normal Worker was restored straight after. The wrapper only added a single dropped confirmation before that instant and left one `dropped-ack` marker in that phone's storage; the current code never reads it.
- Its live configuration is the ignored `worker/wrangler.live.jsonc`, a copy of `wrangler.jsonc` with the public origin, `workers_dev: true`, `preview_urls: false` and the hosted KV namespace. Its FCM service account is the Worker secret `FCM_SERVICE_ACCOUNT`.

## What Cloudflare shows (20 December, read-only)

Read through Harsh's Cloudflare connector with read requests only, by the coordinating session:

- One Worker, `agent-alarm`, the only script in the account, on the account's workers.dev subdomain. Its exact origin, KV namespace ID and account details are live configuration, so they stay out of Git.
- Five versions, all uploaded with Wrangler on 16 December between 14:39 and 15:59 UTC. The last is live at 100%. Nothing deployed since.
- Compatibility date `2026-06-01`, no compatibility flags, standard usage model. Logpush off, no tail consumers, no observability settings, so Workers Logs appear off.
- Bindings: `COMMANDS` (Durable Object class `Commands`, SQLite), `PAIRING` (Durable Object class `Pairing`, SQLite), `OAUTH_KV` (the hosted KV namespace), `ORIGIN` (text) and the secret `FCM_SERVICE_ACCOUNT`. No other variable or secret: `DROP_ACK_UNTIL` is gone.
- The live bundle is one `index.js` of about 520 KB containing no `drop-ack` or `DROP_ACK` text, so the lost-confirmation wrapper is not running.

These match `worker/wrangler.jsonc` on `integration/agent-alarm` binding for binding: same two SQLite Durable Object classes, same KV binding name, same compatibility date. Both classes already exist as SQLite classes, so the deployed migrations are `v1` and `v2`, and **a production deploy of current code needs no new migration**. The live config must keep those two tags unchanged.

### Live config and Firebase (Harsh, 20 December, read-only)

- The live config is the `worker/wrangler.live.jsonc` kept in the 16 December local worktree, not in Git. It has `main: "src/index.js"`, `workers_dev: true`, `preview_urls: false`, compatibility date `2026-06-01`, the same two bindings and the `v1`/`v2` migration tags, the public `ORIGIN` and the hosted `OAUTH_KV` ID, and no `account_id` line. It matches what Cloudflare shows. Nobody compared the bundle Cloudflare holds with a build of that worktree, so "the live version is exactly 16 December's `src/index.js`" rests on the matching settings and the missing drop-ack text, not on a byte comparison. The deploy replaces it anyway.
- One Firebase project for both sides: its ID matches the release `firebase.xml` and the sender's service account, so push and sender match. The ID stays out of Git with the rest of the live configuration.
- The sender's service account belongs to that project and holds one project role, `roles/firebasecloudmessaging.admin`. It has one user-managed key, created 16 December 13:09 UTC, which matches the key in the stored sender configuration, plus the Google-managed key every service account has.

Still not checked: routes or custom domains, and what the KV namespace and Durable Objects hold. This sandbox's network does not allow the Worker's host, so the read-only HTTP checks (OAuth metadata, `/mcp` refusing an unauthenticated call, other paths answering 404) happen after the deploy instead.

## Review

| Area | Finding | Action |
| --- | --- | --- |
| Entry point | The release must run `src/index.js`. `test/drop-ack.js`, `test/worker.js`, `test/storage-fault.js` and `test/approval-fault.js` are test entry points only. `src/` has no test routes or switches: its only bindings are `ORIGIN`, `COMMANDS`, `PAIRING`, `OAUTH_KV` (through the OAuth provider) and the `FCM_SERVICE_ACCOUNT` secret | Deploy from a clean checkout of the approved release commit with `main: "src/index.js"`. Cloudflare shows no `DROP_ACK_UNTIL` and no drop-ack code in the live bundle. Keep it that way |
| Durable Object migrations | Unchanged since 16 December: `v1` adds the `Pairing` SQLite class, `v2` the `Commands` class. No new class, rename or deletion since | Keep both tags exactly as they are in the live config. No new migration is needed |
| Stored data | The one table that existed on 16 December, `requests`, has the same columns today; every later table is created on first use (`CREATE TABLE IF NOT EXISTS`). Pairing tables are unchanged. Old requests are long past their deadlines, so housekeeping turns them into seven-day history and then deletes them, but only when that phone's storage is next contacted | Compatible as far as the code shows. Not proven against the live data: see the staging step below |
| OAuth grants | The 16 December grant predates the `grant_id` metadata added in #20, so disconnecting it from the phone works but its stored OAuth record is cleaned up only at its next renewal or expiry. Its refresh token lapses 90 days after last use | After the deploy, Harsh disconnects the old connection on the phone, removes the old connector in Claude, and pairs afresh with the release build |
| Test data | The 16 December installation's storage still holds the test requests (three alarms and their history), the `dropped-ack` marker and an FCM token. A new install of the release build makes a new installation, which leaves the old one untouched | Either update the old test app in place before disconnecting, so its storage is contacted and cleaned, or ask before deleting that Durable Object's data. Deleting data needs Harsh's approval |
| Origin and hostnames | The Worker answers 404 to any host other than `ORIGIN`, so preview and alternate hostnames cannot serve it | Set `ORIGIN` to the exact public `https://` origin, keep `preview_urls: false` |
| Transport | The Worker accepts only Claude's OAuth callback with S256 PKCE. Pairing codes travel in POST bodies, never URLs. Requests over 64 KB are refused. Code generation, authorization and entry are limited to 25 a minute per hashed IP | None |
| Logging | The Worker logs only an FCM HTTP status, and on an internal error the tool name, error kind and code locations. Workers Logs and Logpush are off on the live Worker | Keep them off, or on with short retention; the privacy policy assumes no request logs beyond Cloudflare's own operation |
| FCM credentials | The sender reads `project_id`, `client_email` and `private_key` from the secret and never sends them to the phone. The account holds `roles/firebasecloudmessaging.admin`, which Firebase recommends for a dedicated sending service account: it can send messages and manage topic subscriptions, and cannot manage campaigns, credentials or installations ([FCM access control](https://firebase.google.com/docs/cloud-messaging/control-access)). No narrower predefined role can send | Keep the role. A custom role with only the send permission would be narrower, but the topic access it removes is unused, so it is optional. Keep the one user-managed key; it is not rotated unless Harsh asks. Delete the local copy of the key file if it still sits in the old worktree, once it is safely in a password manager |
| Release build | The app reads the origin from `-PworkerOrigin`. #27 now makes a release build fail unless that value is an `https://` origin with no path or trailing slash | Build with `-PworkerOrigin=https://<production origin>` (see [signing and upload](signing-and-upload.md)). The origin is not a secret, but it stays out of Git so staging and production builds differ only by a build value |
| Address | A `workers.dev` address shows the Cloudflare account's subdomain in the connector URL. The Claude directory expects the server's domain to match the service | Optional: a custom domain later. That costs money, so it is Harsh's call |

## Before deploying: what Harsh provides or approves

Everything asked for has been answered: Cloudflare's settings, the live config and the Firebase details. Nothing else is needed before the deploy apart from the approvals below and the release candidate itself.

Then approve, each separately:

- **A staging check first.** Harsh approved a staging Worker on 20 December: the release candidate on a separate Worker with its own KV namespace, paired with a spare phone or emulator. Without it, the first run of current code against the 16 December data would be in production.
- **The production deploy** from the approved release commit, with `npx wrangler deploy --config wrangler.live.jsonc`.
- **Cleaning the old test data**: update the 16 December test app in place and disconnect it, or delete that installation's storage.
- **Keeping the existing FCM service account key.** It is not rotated unless you ask. If it was ever saved outside a password manager, such as in the old worktree or a chat, rotating it before release is the safer choice.

## After the deploy, before the closed test

1. Pair the release build afresh and run the phone checklist from the release candidate, including the gaps the 16 December run left: battery, mobile data and a reboot.
2. Check that the connector in Claude lists all four tools with their titles.
3. Disconnect and remove the 16 December connection.
