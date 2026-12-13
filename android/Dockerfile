# Android build environment (JDK + SDK). The repo is mounted at /src, see the android service in compose.yaml.
FROM eclipse-temurin:21-jdk
ENV ANDROID_HOME=/opt/android-sdk
ENV PATH=$PATH:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools
# Google's Android CLI (the android command, which replaces sdkmanager) downloads itself into ~/.android
# (about 280 MB) to do the work; it isn't needed after. ~/.androidrc turns off its usage metrics.
# On arm64 hosts, keep JDK 21 native arm64 and add minimal amd64 runtime libs for Google's x86_64 SDK tools.
RUN if [ "$(dpkg --print-architecture)" = "arm64" ]; then \
      dpkg --add-architecture amd64 \
      && sed -i 's|^Types: deb$|Types: deb\nArchitectures: arm64|' /etc/apt/sources.list.d/ubuntu.sources \
      && sed 's|Architectures: arm64|Architectures: amd64|; s|http://ports.ubuntu.com/ubuntu-ports/|http://archive.ubuntu.com/ubuntu/|' \
         /etc/apt/sources.list.d/ubuntu.sources > /etc/apt/sources.list.d/ubuntu-amd64.sources \
      && EXTRA_PKGS="libc6:amd64 libstdc++6:amd64 zlib1g:amd64"; \
    fi \
 && apt-get update && apt-get install -y --no-install-recommends curl unzip $EXTRA_PKGS && rm -rf /var/lib/apt/lists/* \
 && curl -fsSL -o /tmp/tools.zip https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip \
 && unzip -q /tmp/tools.zip -d /tmp/tools && mkdir -p $ANDROID_HOME/cmdline-tools \
 && mv /tmp/tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest && rm -rf /tmp/tools /tmp/tools.zip \
 && echo --no-metrics > /root/.androidrc \
 && android --sdk=$ANDROID_HOME sdk install platforms/android-37.2 build-tools/36.0.0 platform-tools > /dev/null \
 && rm -rf /root/.android
WORKDIR /src
