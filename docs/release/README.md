# Release preparation (#27)

These documents prepare Agent Alarm for a Google Play release and, after it, a Claude directory submission. Preparing is not releasing. Nothing here deploys the Worker, uploads a build, publishes a page or submits a listing. Harsh does each of those steps himself, after approving it.

| Document | What it covers |
| --- | --- |
| [Testing and production Workers](workers.md) | Review of the 16 December Worker, now the testing Worker, and how to set up a fresh production Worker |
| [Signing and manual Play upload](signing-and-upload.md) | Upload key, Play App Signing, release build, closed test, production access |
| [Play listing, permissions and Data safety](play-data-safety.md) | Data safety answers, permission declarations, account deletion answer, content questions |
| [Reviewer access and pairing](reviewer-access.md) | Steps for Google Play reviewers and Claude directory reviewers, testers' instructions |
| [Public pages](../../pages/) | Privacy policy, terms of use, help and problem reporting, ready to publish once Harsh chooses where |

## Release order

1. Integrate and verify the feature-complete release candidate (#25, #26 and the #28 reviews).
2. Physical-phone checks and a live connection check with Harsh on the candidate. These stay mandatory before any release.
3. Harsh creates a fresh production Worker from the release commit, after his approval ([production setup](workers.md#setting-up-the-production-worker)). The 16 December Worker stays as the testing Worker.
4. Harsh publishes the public pages and sets their addresses in the release build.
5. Harsh signs and uploads the release to a Play closed test, runs it for 14 days with at least 12 testers, then applies for production access.
6. After Google Play approval, Harsh submits the connector to the Claude directory.

## Decisions for Harsh

- **Where the in-app links point.** Settings > About shows Privacy policy, Terms of use, Help and Report a problem only when their address is set at build time (`-PprivacyUrl`, `-PtermsUrl`, `-PhelpUrl`, `-PreportUrl`). The suggested default is GitHub Pages on this public repository for the first three ([pages](../../pages/)) and GitHub Issues for problem reports. Pages is not enabled and no address is wired in. GitHub Pages publishes a branch's root or `/docs` folder, or whatever a Pages workflow uploads, so publishing only `pages/` needs a small workflow or a copy into a publishing branch; publishing `/docs` would also publish the internal docs. The pages contain placeholders in angle brackets to fill first. Problem reports on GitHub Issues are public and need a GitHub account, so a contact email may suit people without one.
- **Contact address.** The privacy policy and the Claude directory listing need a contact. The drafts say `<CONTACT EMAIL>` until Harsh picks one.
- **Production Worker address and FCM key.** See [Testing and production Workers](workers.md#decisions-for-harsh-before-release).
- **Hosting region and provider names.** The privacy policy names Cloudflare and Google Firebase as service providers. Check them against the live setup before publishing.

## External blockers

| Blocker | Who can clear it | Effect |
| --- | --- | --- |
| No Play Console developer account yet, or one created after 13 November 2023 | Harsh (one-time fee) | Production stays locked until a closed test with 12 testers opted in for 14 days in a row, then Google approves production access |
| No production Worker yet | Harsh: the [decisions](workers.md#decisions-for-harsh-before-release) on its address and FCM key, then approval to create it | A release build cannot pair without `-PworkerOrigin` pointing at it |
| Public pages not published | Harsh | Play and the Claude directory both need a privacy policy address; the in-app links stay hidden |
| Claude directory reviewers need an Android phone with the app | Harsh, then Anthropic | The directory asks for test credentials for a fully populated account. Agent Alarm has no accounts: a reviewer pairs a phone. See [reviewer access](reviewer-access.md#claude-directory-reviewers) |
| Server data has no deletion path after the phone is lost | #95, then Harsh decides the limit | See [Data safety](play-data-safety.md#deleting-data) |
| Physical-phone verification | Harsh | Mandatory before release, deferred to the feature-complete candidate |

## Checked against #1

Recorded on the #27 issue with the hosted check results. The documents describe data handling as the code on `integration/agent-alarm` at cdf5818 behaves, plus #26's change on PR #91 that logs only the kind of a sound failure. The [Worker review](workers.md) adds the live Cloudflare and Firebase settings as of 20 December.
