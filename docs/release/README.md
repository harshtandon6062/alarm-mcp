# Release preparation (#27)

These documents prepare Agent Alarm for a Google Play release and, after it, a Claude directory submission. Preparing is not releasing. Nothing here deploys the Worker, uploads a build, publishes a page or submits a listing. Harsh does each of those steps himself, after approving it.

| Document | What it covers |
| --- | --- |
| [Testing and production Workers](workers.md) | Review of the 16 December Worker, now the testing Worker, and how to set up a fresh production Worker |
| [Signing and manual Play upload](signing-and-upload.md) | Upload key, Play App Signing, release build, closed test, production access |
| [Play listing, permissions and Data safety](play-data-safety.md) | Data safety answers, permission declarations, account deletion answer, content questions |
| [Reviewer access and pairing](reviewer-access.md) | Steps for Google Play reviewers and Claude directory reviewers, testers' instructions |
| [Release candidate 1 phone checklist](rc1-phone-checklist.md) | Physical checks on e5765ad and the steps before them that need Harsh's yes |
| [Public site](../../site/) | Homepage, privacy policy, terms, help and a private reporting page for GitHub Pages, as source only |

## Release order

1. Integrate and verify the feature-complete release candidate (#25, #26 and the #28 reviews).
2. Physical-phone checks and a live connection check with Harsh on the candidate. These stay mandatory before any release.
3. Harsh creates a fresh production Worker from the release commit, after his approval ([production setup](workers.md#setting-up-the-production-worker)). The 16 December Worker stays as the testing Worker.
4. Harsh confirms the support email, publishes the site with the manual "Publish site" workflow, and sets the page addresses in the release build.
5. Harsh signs and uploads the release to a Play closed test, runs it for 14 days with at least 12 testers, then applies for production access.
6. After Google Play approval, Harsh submits the connector to the Claude directory.

## Decisions

Decided by Harsh on 20 December:

- **Site and links.** GitHub Pages hosts the homepage, privacy policy, terms and help ([site source](../../site/)). Public bug reports go to GitHub Issues; security and privacy reports go to a private email. In the release build: `-PprivacyUrl=https://harshtandon6062.github.io/alarm-mcp/privacy/`, `-PtermsUrl=…/terms/`, `-PhelpUrl=…/help/`, `-PreportUrl=https://github.com/harshtandon6062/alarm-mcp/issues/new`. These addresses work only once the site is published.
- **Contact email.** A dedicated support Gmail account that Harsh will create. Until he confirms the address, `contact_email` in `site/_config.yml` stays empty: the pages say an address is coming, and the publish workflow refuses to run. No unconfirmed address appears anywhere.
- **Claude directory.** Aim for a Community listing first, and prepare for a Verified review in case Anthropic asks for one ([reviewer access](reviewer-access.md#claude-directory-reviewers)). No reviewer mode or authentication bypass.

Still open:

- **Production Worker address and FCM key.** See [Testing and production Workers](workers.md#decisions-for-harsh-before-release).
- **Lost-phone retention limit** (#95): 90 days after the phone's last authenticated contact (Harsh, 20 December, ADR 0011), built and integrated in release candidate 1 (e5765ad). The privacy policy draft states it.
- **Hosting providers named in the privacy policy** (Cloudflare and Google Firebase). Check them against the production setup before publishing.

## External blockers

| Blocker | Who can clear it | Effect |
| --- | --- | --- |
| No Play Console developer account yet, or one created after 13 November 2023 | Harsh (one-time fee) | Production stays locked until a closed test with 12 testers opted in for 14 days in a row, then Google approves production access |
| No production Worker yet | Harsh: the [decisions](workers.md#decisions-for-harsh-before-release) on its address and FCM key, then approval to create it | A release build cannot pair without `-PworkerOrigin` pointing at it |
| Site not published; support email not created | Harsh | Play and the Claude directory both need a privacy policy address; the in-app links stay hidden until set at build time |
| A Verified review, if Anthropic asks for one, needs an Android device | Harsh | Community listing first. If hands-on access is requested, use the [isolated test device plan](reviewer-access.md#isolated-test-device-for-a-verified-review); no reviewer mode |
| Server data has no deletion path after the phone is lost | #95: built for the current candidate (90 days, ADR 0011), waiting for integration | See [Data safety](play-data-safety.md#deleting-data) |
| Physical-phone verification | Harsh | Mandatory before release, deferred to the feature-complete candidate |

## Checked against #1

Recorded on the #27 issue with the hosted check results. The documents describe data handling as the code on `integration/agent-alarm` at cdf5818 behaves, plus #26's change on PR #91 that logs only the kind of a sound failure. The [Worker review](workers.md) adds the live Cloudflare and Firebase settings as of 20 December.
