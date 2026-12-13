#!/bin/sh
# Everything CI checks, in Docker. Run it after any change: shared/ affects both apps.
#   1. core tests, the compiled JavaScript core and the web tests
#   2. Android unit tests and a debug build (in the warm android container)
#   3. the local web app on http://localhost:8080 rebuilt, and web/core refreshed for the dev server
set -e
cd "$(dirname "$0")"
docker compose run --rm --build test
docker compose --profile android up -d --build android
docker compose exec -T android ./gradlew :shared:jvmTest :android:testDebugUnitTest :android:assembleDebug --console=plain
docker compose up -d --build rssignal
docker build -q --target core-out -o web/core .
echo "All checks passed."
