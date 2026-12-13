# The shared Kotlin core (shared/): JVM tests, then compiled to JavaScript for the web app.
# Same JDK as the Android build and CI.
FROM eclipse-temurin:24-jdk AS core
WORKDIR /src
COPY --chmod=755 gradlew ./
COPY gradle ./gradle
COPY settings.gradle build.gradle gradle.properties ./
COPY shared ./shared
COPY fixtures ./fixtures
RUN --mount=type=cache,target=/root/.gradle \
    --mount=type=cache,target=/src/.gradle,sharing=locked \
    --mount=type=cache,target=/src/shared/build,sharing=locked \
    ./gradlew --no-daemon -q :shared:jvmTest :shared:compileProductionExecutableKotlinJs \
 && cp /src/shared/build/compileSync/js/main/productionExecutable/kotlin/rssignal-shared.mjs /rssignal-shared.mjs

FROM node:26-alpine AS core-js
WORKDIR /build
RUN npm install --no-save --no-audit --no-fund esbuild@0.28.2
COPY --from=core /rssignal-shared.mjs ./
RUN npx esbuild rssignal-shared.mjs --minify --format=esm --target=es2020 --legal-comments=none --outfile=/out/rssignal.mjs

# For the dev server: docker build --target core-out -o web/core .
FROM scratch AS core-out
COPY --from=core-js /out/rssignal.mjs /

# The static site (what GitHub Pages serves): web/, the compiled core, and the proxy code the setup guide hands out.
# Export it with: docker build --target site -o _site .
FROM scratch AS site
COPY web /
COPY --from=core-js /out/rssignal.mjs /core/rssignal.mjs
COPY proxy/Code.gs /proxy.gs

# Web tests: the compiled core against the shared fixtures, the proxy, and the web app's wiring.
FROM node:26-alpine AS test
WORKDIR /app
COPY package.json ./
COPY --from=site / ./web
COPY proxy ./proxy
COPY fixtures ./fixtures
COPY test ./test
USER node
CMD ["node", "--test", "test/*.test.js"]

# Serves the site the same way GitHub Pages does: static files only.
FROM nginx:1.31-alpine AS app
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=site / /srv/web
COPY proxy/Code.gs /srv/proxy/
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=5s \
  CMD wget -qO- http://127.0.0.1:8080/ >/dev/null || exit 1
