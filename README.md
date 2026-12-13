# RSSignal

A small, fast news reader: follow **topics** (Google News searches) and **RSS/Atom feeds**. It comes as an **Android home-screen widget** and a **web app**, and keeps your feed list in sync between them through your own Google Drive.

- **Topics from a search.** Type a topic, or paste a Google search link such as `google.com/search?q=climate&tbm=nws&tbs=sbd:1`; it becomes a live feed with its language, edition and time window.
- **Any feed.** Paste an RSS or Atom URL, or share a link to the Android app.
- **Two-way sync.** Edit on your phone and the browser shows it, and the other way around.
- **No servers.** Nothing runs on our side: the app talks to Google Drive and to the news sites directly.

## How it fits together

```
shared/     Kotlin Multiplatform core: feed model, Google News URLs, config parsing, sync merge.
            One source, compiled for the JVM (Android) and to JavaScript (web/core/rssignal.mjs).
android/    The widget (Jetpack Glance) and the feed editor (Compose).
web/        The web app: static files, no framework, no build step besides the core.
proxy/      Apps Script code each web user deploys once in their own Google account (see below).
fixtures/   Sample feeds and config that every test suite reads: the contract between the apps.
```

### Sync

The feed list is a single file, `rssignal.json`, in the app's hidden folder of your Google Drive (scope `drive.appdata`: RSSignal can't see any other file). Both apps run the same merge from the shared core:

- Every edit stamps the config with the time; when the local and Drive copies differ, the newest wins.
- The first sync on a device merges both lists, so connecting a new device never drops feeds.
- **Android** pulls when the app opens, when the widget refreshes and on its refresh schedule, and pushes right after each edit.
- **Web** pulls on load, every 2 minutes while the tab is visible and when you come back to it, and pushes a moment after each edit. Its Google sign-in lasts an hour; after that, **Sync now** in the Drive dialog (cloud button) resumes syncing.

Two devices editing while offline at the same time: the later edit wins as a whole.

### The browser proxy (web only)

Browsers only let a page read sites that allow it, and Google News never does. So each web user who wants topics deploys their own free **Apps Script proxy** in their Google account: the app hands out the code with a secret key already inside and walks through three steps in the **Proxy** dialog (opened from a feed that needs it, then from "via proxy" next to each feed). It runs under the user's account and quota, costs nothing and only answers requests carrying their key. Its URL is saved in the synced config, so every browser picks it up. The Android app fetches feeds directly and doesn't need it.

## Development

Everything runs in Docker (on Windows, through WSL: `wsl -d Ubuntu --cd /mnt/c/<path> -- docker …`).

**After any change, run `sh check.sh`.** It runs what CI runs (core, web and Android tests, plus a debug APK) and rebuilds the local web app on http://localhost:8080. A change that passes it is safe for both apps.

| Task | Command |
| --- | --- |
| Web app as deployed, on http://localhost:8080 | `docker compose up -d --build` |
| Live web development on http://localhost:8081 | `docker build --target core-out -o web/core .` then `docker compose --profile dev up -d dev` |
| Web tests only (compiled core, proxy) | `docker compose run --rm --build test` |
| Android tests and debug APK only | `docker compose --profile android up -d --build android` then `docker compose exec android ./gradlew :shared:jvmTest :android:testDebugUnitTest :android:assembleDebug` |
| Stop the Android toolchain (frees memory) | `docker compose --profile android stop android` |

- On the dev server, edits to `web/` and `proxy/` show on reload. Rebuild the core (the `core-out` command) only after changing `shared/`.
- The debug APK lands in `android/build/outputs/apk/debug/`. To install it on a phone, turn on **Wireless debugging**, then `docker compose exec android adb pair <ip>:<pairing port>`, `adb connect <ip>:<port>` and `./gradlew :android:installDebug`.

## Setup

### Google Cloud (Drive sync)

1. Create a project in the [Google Cloud console](https://console.cloud.google.com/) and enable the **Google Drive API**.
2. **Google Auth Platform → Branding:** app name RSSignal, the logo, support email, the privacy policy `https://pexers.github.io/rssignal/privacy.html`, and `pexers.github.io` as an authorized domain.
3. **Data access:** add the scope `https://www.googleapis.com/auth/drive.appdata`.
4. **Audience:** publish the app. In "Testing", only listed test users can sign in and their access expires after 7 days.
5. **Clients:**
   - **Web application**, authorized JavaScript origins `https://pexers.github.io`, `http://localhost:8080` and `http://localhost:8081`. Put its client ID in [`web/config.js`](web/config.js).
   - **Android**, package `com.pexers.rssignal`, with the SHA-1 of the release key (with Play App Signing: Play Console → App integrity → App signing key).
   - **Android**, package `com.pexers.rssignal.debug`, with the SHA-1 of the debug key:
     `docker compose exec android keytool -list -v -keystore /root/.android/debug.keystore -storepass android`

### GitHub

- **Pages:** Settings → Pages → Source: **GitHub Actions**. Pushing to `main` deploys the web app ([pages.yml](.github/workflows/pages.yml)).
- **Android release:** add the secrets `KEYSTORE_BASE64` (`base64 -w0 keystore.jks`), `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`, then run [Android release bundle](.github/workflows/android-release.yml) to get a signed `.aab`.
- Commits get the Copilot co-author trailer from `.githooks`: `git config core.hooksPath .githooks`.
