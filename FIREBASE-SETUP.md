# WiStream cloud setup (one time)

Login + cloud backup need your own free Firebase project, the
same way HisabNest was set up. Until this is done the app shows
"Cloud not set up yet" and works offline. After setup, the app
opens on the login screen, and after login everything (servers,
library, history, watch later) restores automatically.

## Steps

1. Build once from the pushed source (push to `main`).
   Open the `build-log` artifact and copy the line:
   `WiStream DEBUG SHA-1 (for Firebase): AA:BB:...`
2. Go to https://console.firebase.google.com and create a
   project named **WiStream** (free Spark plan; Analytics off
   is fine).
3. In the project, **Add app → Android**:
   - Package name: `com.wistream.app`
   - App nickname: `WiStream`
   - SHA-1: paste the fingerprint from step 1.
4. Download **google-services.json**.
5. Left menu **Build → Authentication → Get started**:
   - Enable **Email/Password**.
   - Enable **Google** (pick your support email, Save).
6. Left menu **Build → Firestore Database → Create database**:
   - Production mode.
   - Location: **asia-southeast1** (Singapore; cannot be
     changed later).
7. Firestore **Rules** tab: delete what is there, paste the
   whole `firestore.rules` file from this project, **Publish**.
8. Put `google-services.json` at the **GitHub repository root**
   (exact name, no `(1)` suffix).
9. Run the build again. The build log must say
   `Firebase enabled`.
10. Install the new APK. Note: this build has the new fixed
    signing key, so the FIRST install needs one last uninstall
    of the old app. Every build after that installs over the
    old one and keeps all data.
11. Open the app → login screen → Continue with Google or
    email + password. After login your library restores by
    itself; on a fresh install with no backup yet, your
    current library uploads as the first backup.

## What is backed up

Servers (address/folder/username — **never passwords**),
scanned library, continue-watching history, watch later /
watched marks, saved network streams (credential-free links),
and settings. Downloaded video files stay on the phone only.

## Notes

- The fixed `debug.p12` signing key is for test builds only.
  Before Play Store release, create a private upload keystore
  and GitHub secrets and switch release signing to it.
- If Google sign-in says "not ready", the SHA-1 (step 3) or
  Google provider (step 5) is missing; email login still works.
