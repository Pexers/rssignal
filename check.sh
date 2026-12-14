#!/bin/sh
# Everything CI checks, in Docker. Run it after any change: shared/ affects both apps.
#   1. core JVM tests, JS compilation, and Android unit tests + debug APK (in the warm android container)
#   2. web tests and the local web app image (reusing the compiled JS core without building shared/ twice)
#   3. the local web app on http://localhost:8080 restarted if changed, and web/core refreshed for the dev server
set -e
cd "$(dirname "$0")"
docker compose --profile android up -d --build android
docker compose exec -T android ./gradlew \
  :shared:jvmTest \
  :shared:compileProductionExecutableKotlinJs \
  :android:testDebugUnitTest \
  :android:assembleDebug \
  --console=plain
docker buildx bake -f compose.yaml --load \
  --set '*.contexts.core=shared/build/compileSync/js/main/productionExecutable/kotlin' \
  test rssignal
docker compose run --rm test
docker compose up -d --no-build rssignal
mkdir -p web/core
docker cp rssignal:/srv/web/core/rssignal.mjs web/core/rssignal.mjs
echo "All checks passed."
