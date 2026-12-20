# Signing and manual Play upload

Harsh owns every key and every upload. Agents never create, hold or commit a keystore, a key password, a Firebase service account or a live Worker configuration. The root `.gitignore` ignores the usual signing files so one cannot be committed by accident.

## Keys

Google Play uses two keys ([Sign your app](https://developer.android.com/studio/publish/app-signing), [Use Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756)):

- **App signing key.** Google creates and keeps it when the app is created in Play Console, and signs what users install with it. Keep the default, Google-generated key.
- **Upload key.** Harsh creates and keeps it, and signs each bundle he uploads with it. If it is lost or leaked, Play Console can reset it (Play app signing page > Request upload key reset) without affecting installed apps.

Create the upload key once, on Harsh's own computer, outside this repository:

```sh
keytool -genkeypair -v -keystore ~/keys/agent-alarm-upload.jks \
  -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

Android's guidance is a key valid for at least 25 years (10,000 days is about 27). Store the keystore and its passwords in a password manager and an offline backup. Never copy it into the repository, a GitHub secret, an issue or a chat.

## Release build

The app ID is fixed as `com.harshtandon.alarmmcp`. Before each upload:

1. Raise `versionCode` in `android/app/build.gradle.kts` (Play refuses a repeated code) and set `versionName`. That is a normal reviewed change on the integration branch.
2. Put the Firebase Android values for the live sender's project in the ignored `android/app/src/release/res/values/firebase.xml`, as [Remote alarms](../../android/README.md#remote-alarms) describes. Without it the app never registers for push, and assistant alarms arrive only when the app is opened.
3. Build from a clean checkout of the approved release commit with JDK 17 and the Android 36 SDK. Pass the hosted Worker origin and the published page addresses. Each must be `https://`.

```sh
cd android
./gradlew :app:bundleRelease \
  -PworkerOrigin=https://<worker host> \
  -PprivacyUrl=https://<privacy page> \
  -PtermsUrl=https://<terms page> \
  -PhelpUrl=https://<help page> \
  -PreportUrl=https://<problem report page>
```

The page addresses Harsh chose are listed under [Decisions](README.md#decisions); the Worker origin is the production Worker's ([workers](workers.md)).

The bundle is `android/app/build/outputs/bundle/release/app-release.aab`, unsigned.

Before compiling, the release build checks its live values (#118). It stops, and lists each problem, when any of the five addresses above is missing or not `https://`, when `firebase.xml` is missing, or when `firebase.xml` has no value for `google_app_id`, `google_api_key`, `gcm_defaultSenderId` or `project_id`. Without them the release would hide Connect assistant, never register for push, or leave out the Settings links. For a local test build only, `-PallowMissingReleaseValues=true` turns the stop into a warning that lists the same problems; never upload such a build. Debug builds need none of these values.

The hosted `release` check on pull requests (#114) builds and lints the release variant with clearly fake `.invalid` addresses and placeholder Firebase values, unsigned. It catches release-only compile and lint errors; it says nothing about the live values Harsh passes at upload time, which the check above covers.

4. Sign the built bundle with the upload key, using the JDK's `jarsigner`:

```sh
jarsigner -keystore ~/keys/agent-alarm-upload.jks \
  app/build/outputs/bundle/release/app-release.aab upload
```

`jarsigner` asks for the passwords; do not put them on the command line or in `gradle.properties`.

5. Check it: `jarsigner -verify app/build/outputs/bundle/release/app-release.aab`.

The app targets API 36, which is what Google Play requires of new apps and updates from 31 August 2026 ([target API requirement](https://developer.android.com/google/play/requirements/target-sdk)). Code shrinking (R8) is off on purpose, so no mapping file needs uploading and the bundle is larger than it could be. Turning it on would first need an emulator run on a release build showing that alarms, WorkManager workers and Firebase pushes still work (#114).

## Upload to a closed test

Personal developer accounts created after 13 November 2023 must run a closed test with at least 12 testers, each opted in for 14 days in a row, before Production unlocks ([testing requirements](https://support.google.com/googleplay/android-developer/answer/14151465)). Testers who opt out and back in start their 14 days again.

1. Play Console > Create app: name Agent Alarm, app, free. Accept the declarations only as Harsh.
2. Complete **App content** using [Play listing, permissions and Data safety](play-data-safety.md): privacy policy, app access (sign-in details), ads (none), content rating, target audience, Data safety, full-screen intent, exact alarm and foreground service declarations.
3. Complete the store listing: short and full description, icon, phone screenshots. Take screenshots on a test device, not on a phone with private alarms.
4. Testing > Closed testing > create a track, add testers by email list or Google Group, upload the signed `.aab`, add release notes, and send the release for review.
5. Share the opt-in link with testers along with the [tester instructions](reviewer-access.md#closed-test-testers). Keep a record of their feedback; the production application asks for it.
6. After 14 days with at least 12 testers, Dashboard > Apply for production. The form asks how testers were recruited, how they used the app, what feedback came in, what changed, and why the app is ready. Google usually answers within seven days.
7. Production releases follow the same build, sign and upload steps.

## What agents may and may not do

Agents may prepare release commits, documentation and hosted checks on the integration branch. They do not build a signed release, upload to Play Console, change Play Console settings, deploy the Worker or Firebase, publish pages or submit to the Claude directory.
