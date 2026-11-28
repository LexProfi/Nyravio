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
FROM node:22-alpine AS frontend-build

WORKDIR /build/frontend

COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --ignore-scripts

COPY frontend/ ./
RUN npm run build

# ---------------------------------------------------------------------------
# Stage 2: Build backend (Spring Boot fat JAR)
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jdk-alpine AS backend-build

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
# CLI -Pversion overrides the project version natively — no build.gradle.kts change needed.
ARG NYRAVIO_VERSION=dev
RUN if [ "$NYRAVIO_VERSION" != "dev" ]; then \
      ./gradlew bootJar --no-daemon -x test -Pversion="$NYRAVIO_VERSION"; \
    else \
      ./gradlew bootJar --no-daemon -x test; \
    fi

# ---------------------------------------------------------------------------
# Stage 3: Production runtime
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine AS runtime

ARG NYRAVIO_VERSION=dev
LABEL org.opencontainers.image.version="${NYRAVIO_VERSION}"

RUN addgroup -S nyravio && adduser -S nyravio -G nyravio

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
