<div align="center">

<h1><img src=".github/assets/logo.svg" alt="RSSignal" width="239" height="64"></h1>

**Your news topics, live on your home screen.**

[![CI](https://github.com/Pexers/rssignal/actions/workflows/ci.yml/badge.svg)](https://github.com/Pexers/rssignal/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white)](#android)
[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?logo=kotlin&logoColor=white)](shared)

<a href="https://play.google.com/store/apps/details?id=com.pexers.rssignal"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="80"></a>

[**Open the web app**](https://pexers.github.io/rssignal/) ·
[Report a bug](https://github.com/Pexers/rssignal/issues) ·
[Request a feature](https://github.com/Pexers/rssignal/issues)

</div>

---

RSSignal is a small, fast news reader for **Android** and the **web**. Follow
topics as live Google News searches, or any RSS or Atom feed, and read the
latest headlines in a frosted-glass home-screen widget.

- **Glanceable.** The headlines sit on your home screen. Step between feeds
  with the arrows and tap a headline to read it.
- **Private by design.** No sign-up, no ads, no tracking and no servers of
  ours. The app talks to the news sites and your own Google Drive directly.
- **In sync.** Connect Google Drive and the same feed list follows you
  between your phone and the browser.

| Android widget | Web app |
| :---: | :---: |
| <img src=".github/assets/widget.png" alt="The home-screen widget in light and dark mode" width="400"> | <img src=".github/assets/web.png" alt="The web app showing the same feeds in a browser" width="455"> |
| *A glass card for any wallpaper, light or dark.* | *The same feeds in the browser, synced through Google Drive.* |

## Table of contents

- [Features](#features)
- [Getting started](#getting-started)
- [How it works](#how-it-works)
- [Stack](#stack)
- [Development](#development)
- [Setup](#setup)
- [Contributing](#contributing)
- [License](#license)

## Features

- **Topics from a search.** Type a topic, or paste a Google search link such
  as `google.com/search?q=climate&tbm=nws&tbs=sbd:1`. It becomes a live feed
  with its language, edition and time window.
- **Any feed.** Paste an RSS or Atom URL, or share a link to the Android app.
- **Home-screen widget.** A resizable glass widget with a headline list, feed
  switcher and refresh button, in light and dark.
- **Two-way sync.** Edit on your phone and the browser shows it, and the other
  way around.
- **Works offline.** The web app is an installable PWA, and both apps keep the
  last headlines they fetched.

## Getting started

### Android

Get RSSignal on [Google Play](https://play.google.com/store/apps/details?id=com.pexers.rssignal)
(Android 8.0 or newer), open it to add your feeds, then long-press the home
screen → **Widgets** → **RSSignal**.

### Web

Open [pexers.github.io/rssignal](https://pexers.github.io/rssignal/) in any
modern browser. Install it from the address bar to use it like an app. To
follow Google News topics in the browser you deploy a free proxy once, see
[below](#the-browser-proxy-web-only).

## How it works

```
shared/     Kotlin Multiplatform core: feed model, Google News URLs, config parsing, sync merge.
            One source, compiled for the JVM (Android) and to JavaScript (web/core/rssignal.mjs).
android/    The widget (Jetpack Glance) and the feed editor (Compose).
web/        The web app: static files, no framework, no build step besides the core.
proxy/      Apps Script code each web user deploys once in their own Google account (see below).
fixtures/   Sample feeds and config that every test suite reads: the contract between the apps.
fastlane/   Google Play listing: text, icon, feature graphic and screenshots.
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

## Stack

| Part | Built with |
| --- | --- |
| Shared core | Kotlin Multiplatform, compiled for the JVM and to JavaScript |
| Android | Jetpack Compose with Material 3 (editor), Jetpack Glance (widget), WorkManager, OkHttp, Google Identity; tests with JUnit and Robolectric |
| Web | Plain HTML, CSS and ES modules with a service worker (offline), Google Identity Services; core minified with esbuild; tests with Node's built-in runner |
| Sync and proxy | Google Drive API (app data folder), Google Apps Script |
| Build and hosting | Gradle, JDK 21, Docker Compose with BuildKit, nginx (local), GitHub Actions and GitHub Pages |

Versions live in [`gradle/libs.versions.toml`](gradle/libs.versions.toml) and the Dockerfiles.

## Development

Everything runs in Docker. On macOS (Apple Silicon included) use Docker Desktop or OrbStack as is; on Windows, go through WSL: `wsl -d Ubuntu --cd /mnt/c/<path> -- docker …`.

**After any change, run `sh check.sh`.** It runs what CI runs (core, web and Android tests, plus a debug APK), rebuilds the local web app on http://localhost:8080 and refreshes the compiled core in `web/core`. A change that passes it is safe for both apps.

| Task | Command |
| --- | --- |
| Web app as deployed, on http://localhost:8080 | `docker compose up -d --build` |
| Live web development on http://localhost:8081 | `sh check.sh` once, then `docker compose --profile dev up -d dev` |
| Web tests only (compiled core, proxy) | `docker compose run --rm --build test` |
| Android tests and debug APK only | `docker compose --profile android up -d --build android` then `docker compose exec android ./gradlew :shared:jvmTest :android:testDebugUnitTest :android:assembleDebug` |
| Android UI previews (PNG, no emulator) | `docker compose exec android android preview list :android` then `docker compose exec android android preview render :android --fqn <fqn> -o android/build/previews` |
| Widget screenshots (PNG, no emulator) | `docker compose exec android ./gradlew :android:testDebugUnitTest --tests '*WidgetScreenshotTest*'`, output in `android/build/screenshots` |
| Stop the Android toolchain (frees memory) | `docker compose --profile android stop android` (the Gradle daemon also exits automatically after 1 hour idle) |

- On the dev server, edits to `web/` and `proxy/` show on reload. Run `sh check.sh` again only after changing `shared/`.
- After changing the widget design, copy `widget-preview-{light,dark}.png` to `android/src/main/res/drawable{,-night}-nodpi/widget_preview.png` (the widget picker preview) and `widget-{light,dark}.png` to the Play screenshots in `fastlane/`.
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
- **Social preview:** Settings → General → Social preview, upload [`.github/assets/social-preview.png`](.github/assets/social-preview.png).

## Contributing

Issues and pull requests are welcome. Before you start, read
[AGENTS.md](AGENTS.md). It explains the rules that keep both apps working
together, such as:

- shared logic lives in `shared/src/commonMain` and nowhere else;
- `fixtures/` is the contract every test suite reads;
- any change to the synced config bumps `CONFIG_VERSION`.

Run `sh check.sh` before you push, and enable the commit hook with
`git config core.hooksPath .githooks`.

## License

Released under the [Apache License 2.0](LICENSE).

Made by [Pexers](https://github.com/Pexers). If RSSignal keeps you in the
loop, consider giving it a ⭐.
