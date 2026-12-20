# Testing and production Workers

Harsh's plan (20 December): the hosted Worker from the 16 December live test, `agent-alarm`, becomes the **testing Worker**, and current integration code is deployed to it for testing. A **fresh production Worker**, with its own address and empty storage, is created at release. This page reviews the existing Worker, done from the repository and from read-only Cloudflare settings, and lists what the production setup needs. This task deployed nothing, changed no setting and read no stored data.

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

## Review of the existing Worker

The findings that concern the Worker's code (entry point, transport, logging, migrations) hold for both Workers. The stored-data rows apply only to the testing Worker, since production starts empty.


| Area | Finding | Action |
| --- | --- | --- |
| Entry point | The release must run `src/index.js`. `test/drop-ack.js`, `test/worker.js`, `test/storage-fault.js` and `test/approval-fault.js` are test entry points only. `src/` has no test routes or switches: its only bindings are `ORIGIN`, `COMMANDS`, `PAIRING`, `OAUTH_KV` (through the OAuth provider) and the `FCM_SERVICE_ACCOUNT` secret | Deploy from a clean checkout of the approved release commit with `main: "src/index.js"`. Cloudflare shows no `DROP_ACK_UNTIL` and no drop-ack code in the live bundle. Keep it that way |
| Durable Object migrations | Unchanged since 16 December: `v1` adds the `Pairing` SQLite class, `v2` the `Commands` class. No new class, rename or deletion since | Keep both tags exactly as they are in the live config. No new migration is needed |
| Stored data | The one table that existed on 16 December, `requests`, has the same columns today; every later table is created on first use (`CREATE TABLE IF NOT EXISTS`). Pairing tables are unchanged. Old requests are long past their deadlines, so housekeeping turns them into seven-day history and then deletes them, but only when that phone's storage is next contacted | Compatible as far as the code shows. The deploy to the testing Worker is the check |
| OAuth grants | The 16 December grant predates the `grant_id` metadata added in #20, so disconnecting it from the phone works but its stored OAuth record is cleaned up only at its next renewal or expiry. Its refresh token lapses 90 days after last use | On the testing Worker, disconnect the old connection on the phone, remove the old connector in Claude, and pair afresh with a build of current code. Production has no old grants |
| Test data | The 16 December installation's storage still holds the test requests (three alarms and their history), the `dropped-ack` marker and an FCM token. A new install of the release build makes a new installation, which leaves the old one untouched | Testing Worker only; harmless there. Updating the old test app in place before disconnecting lets housekeeping clean it. Deleting it needs Harsh's approval. Production starts empty |
| Origin and hostnames | The Worker answers 404 to any host other than `ORIGIN`, so preview and alternate hostnames cannot serve it | Set `ORIGIN` to the exact public `https://` origin, keep `preview_urls: false` |
| Transport | The Worker accepts only Claude's OAuth callback with S256 PKCE. Pairing codes travel in POST bodies, never URLs. Requests over 64 KB are refused, except a paired phone's alarm list on `/phone/sync`, which may reach 1 MB once its credential is checked (#128). Code generation, authorization and entry are limited to 25 a minute per hashed IP | None |
| Logging | The Worker logs only an FCM HTTP status, and on an internal error the tool name, error kind and code locations. Workers Logs and Logpush are off on the live Worker | Keep them off, or on with short retention; the privacy policy assumes no request logs beyond Cloudflare's own operation |
| FCM credentials | The sender reads `project_id`, `client_email` and `private_key` from the secret and never sends them to the phone. The account holds `roles/firebasecloudmessaging.admin`, which Firebase recommends for a dedicated sending service account: it can send messages and manage topic subscriptions, and cannot manage campaigns, credentials or installations ([FCM access control](https://firebase.google.com/docs/cloud-messaging/control-access)). No narrower predefined role can send | Keep the role. A custom role with only the send permission would be narrower, but the topic access it removes is unused, so it is optional. Whether production reuses this key is a [decision](#decisions-for-harsh-before-release). Delete any local copy of the key file left in the old worktree once it is safely in a password manager |
| Release build | The app reads the origin from `-PworkerOrigin`. #27 now makes a release build fail unless that value is an `https://` origin with no path or trailing slash | Testing builds use `-PworkerOrigin=` the testing Worker's origin; release builds use the production origin (see [signing and upload](signing-and-upload.md)). Since #118 a release build also stops without the four page addresses and `firebase.xml`, so a testing build passes them too, or `-PallowMissingReleaseValues=true` if it is never uploaded. The origins stay out of Git, so the two builds differ only by that value. Both builds share the app ID, so one phone holds one of them at a time |
| Address | A `workers.dev` address shows the Cloudflare account's subdomain in the connector URL. The Claude directory expects the server's domain to match the service | Choose the production address before release: see the decisions below |

## Setting up the production Worker

Nothing below exists yet, and nothing is created without Harsh's approval. At release, from a clean checkout of the approved release commit:

1. **A new Worker name** in the same Cloudflare account, for example `agent-alarm-prod`, so testing deploys can never replace production. Its own ignored config file (for example `worker/wrangler.production.jsonc`), copied from `wrangler.jsonc` with `main: "src/index.js"`, `workers_dev` set for the chosen address, `preview_urls: false`, compatibility date unchanged, and `ORIGIN` set to the production origin.
2. **A new KV namespace** for `OAUTH_KV`. Never share the testing namespace: it holds the testing Worker's OAuth grants and client registrations.
3. **The same migrations**, `v1` (`Pairing`) and `v2` (`Commands`) as SQLite classes. On a new Worker they create empty storage; no data is copied.
4. **The `FCM_SERVICE_ACCOUNT` secret**, put with `npx wrangler secret put` from stdin, per the decision below.
5. **Logs** left off, or on with short retention, as on the testing Worker.
6. **Read-only checks** after the deploy: the OAuth metadata names the production origin, `/mcp` refuses an unauthenticated call, other hosts and paths answer 404, and Claude lists all four tools with their titles.
7. **The release build** with `-PworkerOrigin=` the production origin, and the production `firebase.xml` (same Firebase project unless decided otherwise).

The Worker's code needs no change for a second deployment: it serves only its own `ORIGIN` and takes everything else from bindings.

## Decisions for Harsh before release

- **Production address.** A `workers.dev` address on the existing subdomain (free, ready at once, but the connector URL shows the account's subdomain, and the Claude directory expects the server's domain to match the service), or a custom domain (costs money, and the address can then stay the same if the hosting changes). Testers and Claude store this address, so changing it after release means everyone pairs again.
- **FCM key for production.** Reuse the existing user-managed key (simplest; one key to protect) or create a separate key on the same service account for production (testing and production can then be revoked apart). A separate key is the suggested choice, since the current one has been used on a laptop and in testing. Creating a key is a change to his Google Cloud account, so it waits for his yes.
- **Same or separate Firebase project.** The same project is simplest and lets one app ID receive pushes from both Workers. A separate project would also need a separate app ID or build flavour, which is more work than v1 needs.

## Testing Worker: before and after the deploy of current code

Harsh approved deploying current integration code to the existing Worker for testing (20 December); T3 runs it on his laptop.

- Deploy with the existing ignored `wrangler.live.jsonc` unchanged: `main: "src/index.js"`, migrations `v1` and `v2`, no new migration.
- Then disconnect the 16 December connection on the phone, remove the old connector in Claude, install a build of current code made with `-PworkerOrigin=` the testing origin, and pair afresh.
- Run the phone checks the 16 December run left open: battery power, mobile data and a reboot. Check that Claude lists all four tools with their titles once #27 is integrated.
