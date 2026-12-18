# Contributing to RSSignal

Issues and pull requests are welcome. Read [AGENTS.md](AGENTS.md) before changing shared code or the synced config format.

## Project structure

```
shared/     Kotlin Multiplatform core (model, config, Google News URLs, sync merge) → JVM + web/core/rssignal.mjs
android/    Jetpack Compose editor + Jetpack Glance home-screen widget
web/        Static web app (plain HTML, CSS, ES modules, service worker)
proxy/      Google Apps Script CORS proxy users deploy in their own Google account
fixtures/   Shared test fixtures read by core, Android, and web test suites
test/       Node.js tests for the compiled core, proxy, and web wiring
fastlane/   Google Play store metadata and screenshots
```

## Stack

| Part | Built with |
| --- | --- |
| Shared core | Kotlin Multiplatform (JVM + JS) |
| Android | Jetpack Compose (Material 3), Jetpack Glance, WorkManager, OkHttp, Google Identity; JUnit + Robolectric |
| Web | Plain HTML, CSS, ES modules, Service Worker, Google Identity Services; esbuild; Node test runner |
| Sync & proxy | Google Drive API (`drive.appdata`), Google Apps Script |
| Tooling | Gradle, JDK 25, Docker Compose, GitHub Actions |

Versions are managed in [`gradle/libs.versions.toml`](gradle/libs.versions.toml) and the Dockerfiles.

## Development

Everything builds and runs in Docker (on Windows, run through WSL: `wsl -d Ubuntu --cd /mnt/c/<path> -- docker …`).

**Run `sh check.sh` after any change.** It runs the full CI check (shared core, web, and Android tests + debug APK), refreshes `web/core/`, and rebuilds the local web app at http://localhost:8080.

| Task | Command |
| --- | --- |
| Full check + local web app (http://localhost:8080) | `sh check.sh` |
| Live web dev server (http://localhost:8081) | `docker compose --profile dev up -d dev` |
| Web tests only | `docker compose run --rm --build test` |
| Android tests & debug APK | `docker compose --profile android up -d --build android` then `docker compose exec android ./gradlew :shared:jvmTest :android:testDebugUnitTest :android:assembleDebug` |
| Widget previews & screenshots | `docker compose exec android ./gradlew :android:testDebugUnitTest --tests '*WidgetScreenshotTest*'` (`android/build/screenshots/`) |
| Stop Android container | `docker compose --profile android stop android` |

- Edits in `web/` and `proxy/` appear on reload on the dev server; re-run `sh check.sh` when changing `shared/`.
- Debug APKs are written to `android/build/outputs/apk/debug/`.

## Architecture notes

- **Single source of truth:** Feed models, config serialization, hidden-source filtering, and sync merge logic live in `shared/src/commonMain` and are compiled for both Android and Web.
- **Sync:** Only config (`rssignal.json` — feeds, settings, proxy URL, hidden sources) syncs via Google Drive `drive.appdata` (newest edit wins; first sync merges both sides). Headlines and read state stay local on each device.
- **Contract tests:** `fixtures/` is shared across all test suites so Android and Web stay in lockstep.

## Pull requests

- Keep cross-platform logic in `shared/src/commonMain`.
- Update `fixtures/` first when changing parsing or config behavior, then make all suites pass.
- Bump `CONFIG_VERSION` for any breaking or additive change to the synced config format.
- Run `sh check.sh` before pushing (optional commit hook: `git config core.hooksPath .githooks`).

## Self-hosting & releases

If you fork RSSignal and want Drive sync, GitHub Pages, or automated signed releases:

- **Google Cloud:** Enable the Google Drive API with scope `https://www.googleapis.com/auth/drive.appdata`. Create a **Web** OAuth client (set its ID in [`web/config.js`](web/config.js)) and **Android** OAuth clients for package `com.pexers.rssignal` matching both your Play App Signing SHA-1 certificate (for Google Play installs) and your release/upload keystore SHA-1 (for sideloaded GitHub Releases APKs), plus `com.pexers.rssignal.debug` with your local debug keystore SHA-1 for phone testing.
- **GitHub Pages:** Set Pages source to **GitHub Actions** ([cicd.yml](.github/workflows/cicd.yml)).
- **Automated CI/CD ([cicd.yml](.github/workflows/cicd.yml)):** Runs `web` and `android` checks on every push and pull request. On `main` (and manual runs), once checks pass:
  - `deploy-web` deploys the tested static site to GitHub Pages.
  - `release-android` computes the next SemVer version from Conventional Commits since the last `v*` tag (`feat!:` / `BREAKING CHANGE:` → major, `feat:` → minor, otherwise patch; `versionCode = major * 1_000_000 + minor * 1_000 + patch`), decodes the repo secrets (`KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`), builds a signed universal APK (`rssignal.apk`) and Play bundle (`rssignal.aab`), verifies the APK signature with `apksigner`, publishes a GitHub Release with `rssignal.apk` and `SHA256SUMS.txt`, and uploads `rssignal.aab` + R8 `mapping.txt` as a 90-day workflow artifact for manual Google Play uploads.
