# Contributing to RSSignal

Issues and pull requests are welcome. This guide covers how the project is
laid out, how to build and test it, and the one-time setup for releases.
[AGENTS.md](AGENTS.md) has the rules that keep both apps working together; read
it before changing shared code or the config format.

- [Project structure](#project-structure)
- [Stack](#stack)
- [Development](#development)
- [How sync works](#how-sync-works)
- [Setup](#setup)
- [Pull requests](#pull-requests)

## Project structure

```
shared/     Kotlin Multiplatform core: feed model, Google News URLs, config parsing, hidden sources, sync merge.
            One source, compiled for the JVM (Android) and to JavaScript (web/core/rssignal.mjs).
android/    The widget (Jetpack Glance) and the feed editor (Compose).
web/        The web app: static files, no framework, no build step besides the core.
proxy/      Apps Script code each web user deploys once in their own Google account.
fixtures/   Sample feeds and config that every test suite reads: the contract between the apps.
test/       Web tests: the compiled core, the proxy and the web app's wiring.
fastlane/   Google Play listing: text, icon, feature graphic and screenshots.
```

## Stack

| Part | Built with |
| --- | --- |
| Shared core | Kotlin Multiplatform, compiled for the JVM and to JavaScript |
| Android | Jetpack Compose with Material 3 (editor), Jetpack Glance (widget), Reorderable (drag to reorder), WorkManager, OkHttp, Google Identity; tests with JUnit and Robolectric |
| Web | Plain HTML, CSS and ES modules with a service worker (offline), Google Identity Services; core minified with esbuild; tests with Node's built-in runner |
| Sync and proxy | Google Drive API (app data folder), Google Apps Script |
| Build and hosting | Gradle, JDK 25 (LTS), Docker Compose with BuildKit, nginx (local), GitHub Actions and GitHub Pages |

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

## How sync works

The config (feeds, settings, proxy, hidden sources) is `rssignal.json` in the app data folder of the user's Google Drive (scope `drive.appdata`). Both apps run the same merge from the shared core:

- Every edit stamps the config with the time; when the local and Drive copies differ, the newest wins as a whole.
- The first sync on a device merges both lists (feeds and hidden sources), so connecting a new device never drops anything.
- **Android** pushes local edits after a 5-second debounce (retrying automatically when back online), pulls on app open if the last sync is older than 30 minutes, and checks Drive once a day in the background while widgets are active.
- **Web** pushes local edits after a 5-second debounce, pulls on load or returning to the tab if the last sync is older than 30 minutes (no background polling), and keeps its 1-hour Google sign-in token in `localStorage` across tabs; after it expires, **Sign in** in the Drive dialog resumes syncing.
- **Sync now** in either app's Drive dialog always syncs immediately.

Two devices editing while offline at the same time: the later edit wins as a whole.

Headlines are never synced. Each app fetches up to 100 per feed and filters hidden sources when showing them, so hiding and unhiding take effect at once.

The web proxy's URL is part of the synced config, so every browser picks it up once one has set it up. Its **Proxy** dialog opens from the **⋮** menu, from a feed that needs it, or from "via proxy" next to a feed.

## Setup

### Google Cloud (Drive sync)

1. Create a project in the [Google Cloud console](https://console.cloud.google.com/) and enable the **Google Drive API**.
2. **Google Auth Platform → Branding:** app name RSSignal, the logo, support email, the privacy policy `https://pexers.github.io/rssignal/privacy.html`, and `pexers.github.io` as an authorized domain.
3. **Data access:** add the scope `https://www.googleapis.com/auth/drive.appdata`.
4. **Audience:** publish the app. In "Testing", only listed test users can sign in and their access expires after 7 days.
5. **Clients:**
   - **Web application**, authorized JavaScript origins `https://pexers.github.io`, `http://localhost:8080` and `http://localhost:8081`. Put its client ID in [`web/config.js`](web/config.js).
   - **Android**, package `com.pexers.rssignal`, for **each** Play App Signing certificate SHA-1 shown in Play Console → Test and release → App integrity → **App signing key certificate**. With quantum-ready hybrid signing, Google Play generates **three** distinct App Signing keys — register separate Android OAuth clients (all with package `com.pexers.rssignal`) for each SHA-1:
     1. **Classical key** used for Android 16 and lower
     2. **Hybrid classical key** used for Android 17+
     3. **Post-quantum (PQC) key** used for Android 17+
     (Google Cloud allows multiple Android clients with the same package name and different SHA-1s.)
   - **Android (local physical-phone testing without an emulator)**, package `com.pexers.rssignal.debug`, with the SHA-1 of the debug key:
     `docker compose exec android keytool -list -v -keystore /root/.android/debug.keystore -storepass android`
     Then install directly onto a phone with `docker compose exec android ./gradlew :android:installDebug` over USB or Wireless debugging (`adb`). Automated unit tests for Drive HTTP sync, error handling and widget selection also run offline in `sh check.sh`.

### GitHub

- **Pages:** Settings → Pages → Source: **GitHub Actions**. Pushing to `main` deploys the web app ([pages.yml](.github/workflows/pages.yml)).
- **Android release:** add the secrets `KEYSTORE_BASE64` (`base64 -w0 keystore.jks`), `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`, then run [Android release bundle](.github/workflows/android-release.yml) to get a signed `.aab` (`versionCode` increments automatically from `github.run_number`, while local builds default to `2` and accept `VERSION_CODE`).
- **Social preview:** Settings → General → Social preview, upload [`.github/assets/social-preview.png`](.github/assets/social-preview.png).

## Pull requests

- Shared logic lives in `shared/src/commonMain` and nowhere else.
- `fixtures/` is the contract every test suite reads: change a fixture first, then make all suites pass.
- Once released, any change to the synced config bumps `CONFIG_VERSION`.
- Run `sh check.sh` before you push, and enable the commit hook with `git config core.hooksPath .githooks`.
