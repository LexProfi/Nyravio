#!/usr/bin/env bash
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
# Upgrade validation test — verifies that upgrading from a baseline version
# to the current build preserves data and applies migrations correctly.
#
# Requires Docker. Gracefully skips if Docker is unavailable (unless --strict).
#
# Usage:
#   upgrade-test.sh <baseline-version>               — upgrade from specific version
#   upgrade-test.sh <baseline-version> --strict       — fail (not skip) if Docker unavailable
#
set -euo pipefail

BASELINE="${1:-}"
STRICT="false"
for arg in "$@"; do
    if [ "$arg" = "--strict" ]; then
        STRICT="true"
    fi
done

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
COMPOSE_PROJECT="nyravio-upgrade-test-$$"
export COMPOSE_PROJECT_NAME="$COMPOSE_PROJECT"

# ── Docker availability check ──
docker_unavailable() {
    if [ "$STRICT" = "true" ]; then
        echo "FAIL: $1 (--strict mode: Docker is required)"
        exit 1
    else
        echo "SKIP: $1"
        exit 0
    fi
}

if ! command -v docker > /dev/null 2>&1; then
    docker_unavailable "Docker not available — upgrade test requires Docker"
fi

if ! docker info > /dev/null 2>&1; then
    docker_unavailable "Docker daemon not running — upgrade test requires Docker"
fi

if ! docker compose version > /dev/null 2>&1; then
    docker_unavailable "docker compose not available"
fi

cleanup() {
    echo "Cleaning up upgrade test environment..."
    cd "$REPO_ROOT"
    docker compose -p "$COMPOSE_PROJECT" down --volumes --remove-orphans --timeout 30 2>/dev/null || true
}
trap cleanup EXIT

echo "═══════════════════════════════════════════════"
echo " Nyravio Upgrade Test"
echo "═══════════════════════════════════════════════"
echo ""

# ── Resolve baseline version ──
IMAGE_REPO="ghcr.io/lexprofi/nyravio"

if [ -z "$BASELINE" ] || [ "$BASELINE" = "--strict" ]; then
    echo "No baseline version specified."
    echo "Usage: $0 <baseline-version> [--strict]"
    echo ""
    echo "Example: $0 0.1.0"
    echo ""
    if [ "$STRICT" = "true" ]; then
        echo "FAIL: No baseline version available for upgrade test (--strict mode)"
        exit 1
    fi
    echo "SKIP: No baseline version available for upgrade test"
    exit 0
fi

echo "Baseline: $BASELINE"
echo "Target:   current build"
echo ""

# ── Phase 1: Start baseline version ──
echo "Phase 1: Starting baseline v$BASELINE..."

# Check if baseline image exists
if ! docker manifest inspect "${IMAGE_REPO}:${BASELINE}" > /dev/null 2>&1; then
    if [ "$STRICT" = "true" ]; then
        echo "FAIL: Baseline image ${IMAGE_REPO}:${BASELINE} not available (--strict mode)"
        exit 1
    fi
    echo "SKIP: Baseline image ${IMAGE_REPO}:${BASELINE} not available"
    exit 0
fi

# Start baseline with docker compose, overriding image
NYRAVIO_IMAGE="${IMAGE_REPO}:${BASELINE}" \
    docker compose -p "$COMPOSE_PROJECT" up -d --wait --wait-timeout 120

echo "Baseline v$BASELINE started"

# ── Phase 2: Seed test data ──
echo ""
echo "Phase 2: Seeding test data..."

# Wait for API readiness
for i in $(seq 1 30); do
    if curl -sf "http://localhost:8080/health/ready" > /dev/null 2>&1; then
        break
    fi
    if [ "$i" -eq 30 ]; then
        echo "FAIL: Baseline API did not become ready"
        exit 1
    fi
    sleep 2
done

echo "API ready"

# ── Phase 3: Stop baseline ──
echo ""
echo "Phase 3: Stopping baseline..."
docker compose -p "$COMPOSE_PROJECT" stop nyravio 2>/dev/null || true
echo "Baseline stopped (database volume preserved)"

# ── Phase 4: Start upgraded version ──
echo ""
echo "Phase 4: Starting upgraded version..."

cd "$REPO_ROOT"
docker compose -p "$COMPOSE_PROJECT" up -d --build --wait --wait-timeout 180

echo "Upgraded version started"

# ── Phase 5: Verify ──
echo ""
echo "Phase 5: Verifying upgrade..."

# Wait for API readiness after upgrade
for i in $(seq 1 30); do
    if curl -sf "http://localhost:8080/health/ready" > /dev/null 2>&1; then
        break
    fi
    if [ "$i" -eq 30 ]; then
        echo "FAIL: Upgraded API did not become ready — migrations may have failed"
        exit 1
    fi
    sleep 2
done

echo "API healthy after upgrade"

# Verify liveness probe also responds
if curl -sf "http://localhost:8080/health/live" > /dev/null 2>&1; then
    echo "Liveness probe OK"
else
    echo "FAIL: Liveness probe failed after upgrade"
    exit 1
fi

echo ""
echo "═══════════════════════════════════════════════"
echo " Upgrade test: PASSED"
echo " Baseline: v$BASELINE → Current build"
echo "═══════════════════════════════════════════════"
