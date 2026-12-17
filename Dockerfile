#
# Nyravio — Open-Source AI Workspace
#
# Copyright (c) 2026 Aleksandr Listopad.
# Developed by EvaCortex Lab.
#
# Licensed under the Apache License, Version 2.0 (the "License");
# You may not use this file except in compliance with the License.
# You may obtain a copy of the License at:
#
#     https://www.apache.org/licenses/LICENSE-2.0
#
# SPDX-License-Identifier: Apache-2.0
#

# ---------------------------------------------------------------------------
# Stage 1: Build frontend (SvelteKit static adapter)
# ---------------------------------------------------------------------------
FROM node:22-alpine@sha256:1314fb30ec37592d5845e5a160d522c0e680972aa534549940b8d73bde88481a AS frontend-build

WORKDIR /build/frontend

COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --ignore-scripts

COPY frontend/ ./
RUN npm run build

# ---------------------------------------------------------------------------
# Stage 2: Build backend (Spring Boot fat JAR)
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jdk-alpine@sha256:c07bb82e004a166b5d3d63b84ad70e2e822f228505e2e0c0b8dfdc2890d22f13 AS backend-build

WORKDIR /build/backend

COPY backend/gradlew backend/gradlew.bat ./
COPY backend/gradle/ gradle/
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew && ./gradlew --version

# Resolve dependencies in a separate layer so they are cached across builds.
# This avoids re-downloading ~200 MB of artifacts when only source changes.
# Retry once on transient TLS failures (e.g. Shibboleth Maven repository).
COPY backend/build.gradle.kts backend/settings.gradle.kts ./
RUN ./gradlew dependencies --no-daemon 2>&1 || \
    (echo "--- Retrying dependency resolution after transient failure ---" && \
     sleep 5 && ./gradlew dependencies --no-daemon)

COPY backend/src/ src/

# Pass release version to Gradle when building a versioned release image.
# In dev mode (NYRAVIO_VERSION=dev), Gradle uses build.gradle.kts default (0.0.1-SNAPSHOT).
# -PreleaseVersion is read by build.gradle.kts via findProperty("releaseVersion").
ARG NYRAVIO_VERSION=dev
RUN if [ "$NYRAVIO_VERSION" != "dev" ]; then \
      ./gradlew bootJar --no-daemon -x test -PreleaseVersion="$NYRAVIO_VERSION"; \
    else \
      ./gradlew bootJar --no-daemon -x test; \
    fi

# ---------------------------------------------------------------------------
# Stage 3: Production runtime
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70 AS runtime

ARG NYRAVIO_VERSION=dev
LABEL org.opencontainers.image.version="${NYRAVIO_VERSION}"

# Preserve ownership of upload volumes created by earlier images.
RUN addgroup -S -g 101 nyravio && adduser -S -u 100 nyravio -G nyravio

RUN set -eu; \
    for package in busybox busybox-binsh ssl_client; do \
      wget -q -O "/tmp/${package}.apk" "https://dl-cdn.alpinelinux.org/alpine/v3.24/main/x86_64/${package}-1.37.0-r34.apk"; \
    done; \
    echo '2e1cdc1b658f482e97ce8d58edea938e3673f6a2bea9055d12db7166948181ef  /tmp/busybox.apk' | sha256sum -c -; \
    echo '75f91880569d1342c8a88fb053892e9b549eca0343dd87b9f121a40e7d8c0a88  /tmp/busybox-binsh.apk' | sha256sum -c -; \
    echo 'c597b511431c129f2e3b942560e345da52a7bfcb800dd89082b6a9b75224e66e  /tmp/ssl_client.apk' | sha256sum -c -; \
    apk add --no-cache /tmp/busybox.apk /tmp/busybox-binsh.apk /tmp/ssl_client.apk \
    'openssl=3.5.10-r0' \
    'libcrypto3=3.5.10-r0' \
    'libssl3=3.5.10-r0' \
    'zlib=1.4-r0'; \
    rm /tmp/busybox.apk /tmp/busybox-binsh.apk /tmp/ssl_client.apk; \
    apk del gnupg; \
    ! apk info -e sqlite-libs

RUN mkdir -p /app/data/uploads /app/frontend/static \
    && chown -R nyravio:nyravio /app

WORKDIR /app

COPY --from=backend-build /build/backend/build/libs/*.jar app.jar
COPY --from=frontend-build /build/frontend/build/ frontend/static/

COPY LICENSE NOTICE THIRD_PARTY_NOTICES.md /app/
COPY licenses/third-party/ /app/licenses/third-party/

USER nyravio

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
    CMD wget -qO- http://localhost:8080/health/live || exit 1

ENTRYPOINT ["java", \
    "-XX:+UseContainerSupport", \
    "-XX:MaxRAMPercentage=75.0", \
    "-Djava.security.egd=file:/dev/urandom", \
    "-Dnyravio.spa.enabled=true", \
    "-jar", "app.jar"]
