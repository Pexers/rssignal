# AGENTS.md

RSSignal uses a Kotlin Multiplatform core (`shared/`), Android app with Compose and Glance (`android/`), plain ES-module web app (`web/`), and Google Drive sync. See [CONTRIBUTING.md](CONTRIBUTING.md) for structure, stack, and Docker commands.

## Commands

- Test both apps: `sh check.sh`. Because web and Android share code and a synced file, both sides must pass.
- Render Compose previews headlessly: `android preview list/render :android`.
- Render Glance widget screenshots into `android/build/screenshots`: run `WidgetScreenshotTest` (the CLI cannot render Glance).

## Architecture

- Keep shared logic only in `shared/src/commonMain` (feed URLs, link parsing, configuration validation, `Hidden.kt`, sync merge). Web imports it via generated `web/core/rssignal.mjs` (`Web.kt`), and Android uses `:shared` directly. Renaming an `@JsExport` breaks the web app.
- Keep `web/` as plain ES modules with no framework, bundler, or new runtime dependencies. Add any new offline file to `SHELL` in `web/sw.js`.
- Run Android network and parsing on `Dispatchers.IO`, route all syncs through `Sync.run` (serialized), and keep `ActionCallback` no-arg constructors in `android/proguard-rules.pro` for R8 full mode.
- Android automatic updates (`update/` package: `AppUpdater.kt`, `UpdateManager.kt`, `UpdateUi.kt`) read GitHub Releases `/releases/latest` with `ETag` caching, compare SemVer with `isNewerVersion` (`0.0.0-dev` never prompts), make sure that the APK SHA-256 matches the release asset digest or `SHA256SUMS.txt`, and install through `PackageInstaller` sessions.
- Declare Gradle dependencies in `gradle/libs.versions.toml` and use JDK 25 (LTS) in `Dockerfile`, `android/Dockerfile`, and `.github/workflows/cicd.yml`.

## Sync and proxy

- Read and write `rssignal.json` only through `Config.kt` (`normalize` and `toMap`). For any new field, feed type, or meaning change, bump `CONFIG_VERSION` (so older phones stop syncing instead of dropping unknown fields) and keep `normalize` reading prior versions.
- Both apps fetch `FETCH_ITEMS` (100) headlines in feed order and filter or sort at display time via `Config.visible` (`visibleItems` on web), so hiding, unhiding, and sort changes happen without refetching. Headline `⋮` opens options (`HeadlineMenuActivity` on the widget), and read marks stay per device (`addRead` and `removeRead` in `Hidden.kt`).
- In `proxy/Code.gs`, keep the literal `var KEY = '__KEY__'` (filled in by the web app), and bump `VERSION` together with `PROXY_VERSION` in `web/lib/fetch.js` whenever the proxy changes.

## UI and assets

- Use identical wording across web and Android, and never mention Android, web, browser, or phone in UI text.
- Style the Glance widget glass card in shape drawables (`res/drawable{,-night}/widget_glass.xml`, `glass_chip.xml`, `glass_pill.xml`, `glass_source_pill.xml`), because widgets cannot blur the wallpaper and software rendering ignores Glance `cornerRadius`. Switch feeds with arrows because the launcher owns horizontal swipes. After widget styling changes, refresh `drawable{,-night}-nodpi/widget_preview.webp` and Play screenshots from test output.
- Store Play listing assets in `fastlane/metadata/android/en-US` (Play screenshots must have long side at most 2x short side) and README images in `.github/assets`.

## Testing

- Treat `fixtures/` as the contract across core (`shared/src/jvmTest`), web (`test/`), and Android parser tests. Update a fixture first when changing behavior.
- Keep all three XML parsers (`proxy/Code.gs`, `web/lib/fetch.js`, `android/.../FeedParser.kt`) returning identical items for the fixtures.
