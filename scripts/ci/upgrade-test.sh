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
# Creates real data via the application API, upgrades the image, and verifies
# that all created objects survive the upgrade with correct content.
#
# Requires Docker and jq. Gracefully skips if unavailable (unless --strict).
#
# Usage:
#   upgrade-test.sh <baseline-image>                            — upgrade from specific image
#   upgrade-test.sh <baseline-image> --strict                   — fail if prerequisites missing
#   upgrade-test.sh <baseline-image> --strict --expected-id ID  — verify target image identity
#
set -euo pipefail

STRICT="false"
EXPECTED_IMAGE_ID=""
BASELINE=""
while [ $# -gt 0 ]; do
    case "$1" in
        --strict)       STRICT="true"; shift ;;
        --expected-id)  EXPECTED_IMAGE_ID="${2:-}"; shift 2 ;;
        -*)             echo "Unknown flag: $1"; exit 1 ;;
        *)              # First non-flag argument is the baseline image
                        if [ -z "$BASELINE" ]; then
                            BASELINE="$1"
                        fi
                        shift ;;
    esac
done

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

# shellcheck source=lib-test-helpers.sh
source "$SCRIPT_DIR/lib-test-helpers.sh"

# Isolate from caller's environment before creating any resources.
isolate_test_environment "$REPO_ROOT"

# Isolated environment: unique project, unique port, dedicated .env
COMPOSE_PROJECT="nyravio-upgrade-$$"
HOST_PORT=$((19000 + ($$ % 1000)))
TEST_ENV_DIR=$(mktemp -d)
export COMPOSE_PROJECT_NAME="$COMPOSE_PROJECT"

TEST_EMAIL="upgrade-admin@nyravio.test"
TEST_PASSWORD="UpgradeTest!42x"
TEST_DISPLAY="Upgrade Admin"
THREAD_TITLE="Upgrade-Persistence-$(date +%s)"

# ── Prerequisite checks ──
docker_unavailable() {
    if [ "$STRICT" = "true" ]; then
        echo "FAIL: $1 (--strict mode)"
        exit 1
    fi
    echo "SKIP: $1"
    exit 0
}

if ! command -v docker > /dev/null 2>&1; then
    docker_unavailable "Docker not available"
fi
if ! docker info > /dev/null 2>&1; then
    docker_unavailable "Docker daemon not running"
fi
if ! docker compose version > /dev/null 2>&1; then
    docker_unavailable "docker compose not available"
fi
if ! command -v jq > /dev/null 2>&1; then
    docker_unavailable "jq not available"
fi

cleanup() {
    echo "Cleaning up upgrade test environment..."
    cd "$REPO_ROOT"
    if [ -f "$TEST_ENV_DIR/.env" ]; then
        docker compose -p "$COMPOSE_PROJECT" --env-file "$TEST_ENV_DIR/.env" \
            down --volumes --remove-orphans --timeout 30 2>/dev/null || true
    else
        docker compose -p "$COMPOSE_PROJECT" down --volumes --remove-orphans --timeout 30 2>/dev/null || true
    fi
    rm -rf "$TEST_ENV_DIR"
}
trap cleanup EXIT

echo "═══════════════════════════════════════════════"
echo " Nyravio Upgrade Test"
echo "═══════════════════════════════════════════════"
echo ""

# ── Resolve baseline ──
if [ -z "$BASELINE" ] || [ "$BASELINE" = "--strict" ]; then
    echo "No baseline image specified."
    echo "Usage: $0 <baseline-image> [--strict]"
    echo ""
    echo "Example: $0 ghcr.io/lexprofi/nyravio:0.1.0"
    echo "Example: $0 nyravio:baseline  (locally built)"
    if [ "$STRICT" = "true" ]; then
        echo "FAIL: No baseline image (--strict mode)"
        exit 1
    fi
    echo "SKIP: No baseline image available"
    exit 0
fi

echo "Baseline image: $BASELINE"
echo "Target image:   nyravio:verify (current build)"
echo "Host port:      $HOST_PORT"
echo ""

# ── Generate isolated .env ──
SETUP_TOKEN=$(openssl rand -base64 24 2>/dev/null || head -c 32 /dev/urandom | base64)
SIGNING_SECRET=$(openssl rand -base64 48 2>/dev/null || head -c 48 /dev/urandom | base64)
ENCRYPTION_KEY=$(openssl rand -base64 32 2>/dev/null || head -c 32 /dev/urandom | base64)
DB_PASSWORD=$(openssl rand -base64 24 2>/dev/null || head -c 24 /dev/urandom | base64)

cat > "$TEST_ENV_DIR/.env" <<ENVEOF
NYRAVIO_SIGNING_SECRET=$SIGNING_SECRET
NYRAVIO_ADMIN_ENCRYPTION_KEY=$ENCRYPTION_KEY
POSTGRES_PASSWORD=$DB_PASSWORD
NYRAVIO_SETUP_TOKEN=$SETUP_TOKEN
NYRAVIO_PORT=$HOST_PORT
ENVEOF

BASE_URL="http://127.0.0.1:${HOST_PORT}"

# ── Phase 1: Start baseline ──
echo "Phase 1: Starting baseline..."
cd "$REPO_ROOT"
NYRAVIO_IMAGE="$BASELINE" docker compose -p "$COMPOSE_PROJECT" \
    --env-file "$TEST_ENV_DIR/.env" \
    up -d --no-build --wait --wait-timeout 180

wait_for_ready "$BASE_URL" 120

# Verify baseline container identity
BASELINE_IMAGE_ID=$(docker inspect --format='{{.Id}}' "$BASELINE")
verify_container_image "$BASELINE_IMAGE_ID" "$COMPOSE_PROJECT" "$TEST_ENV_DIR/.env" "nyravio"
echo "Baseline started (image verified: ${BASELINE_IMAGE_ID:0:24}...)"
BASELINE_UID=$(docker compose -p "$COMPOSE_PROJECT" --env-file "$TEST_ENV_DIR/.env" exec -T nyravio id -u)
echo "Baseline runtime UID: $BASELINE_UID"

# ── Phase 2: Create data on baseline ──
echo ""
echo "Phase 2: Creating data on baseline..."

run_setup "$BASE_URL" "$SETUP_TOKEN" "$TEST_EMAIL" "$TEST_PASSWORD" "$TEST_DISPLAY"
api_login "$BASE_URL" "$TEST_EMAIL" "$TEST_PASSWORD"
create_thread "$BASE_URL" "$ACCESS_TOKEN" "$CSRF_TOKEN" "$THREAD_TITLE"

SAVED_THREAD_ID="$CREATED_THREAD_ID"
echo "Created thread: $SAVED_THREAD_ID (title: $THREAD_TITLE)"

# Verify data exists on baseline
verify_thread "$BASE_URL" "$ACCESS_TOKEN" "$SAVED_THREAD_ID" "$THREAD_TITLE"
echo "Data verified on baseline"

# Upload test file for file-level upgrade verification
TEST_FILE="$TEST_ENV_DIR/test-upload.txt"
echo "upgrade-test-content-$(date +%s)" > "$TEST_FILE"
TEST_FILE_SHA=$(sha256sum "$TEST_FILE" | awk '{print $1}')
upload_file "$BASE_URL" "$ACCESS_TOKEN" "$CSRF_TOKEN" "$TEST_FILE"
SAVED_FILE_ID="$UPLOADED_FILE_ID"
echo "Uploaded file: $SAVED_FILE_ID (sha256: ${TEST_FILE_SHA:0:16}...)"

# Verify file content on baseline (pre-upgrade reference)
verify_file_content "$BASE_URL" "$ACCESS_TOKEN" "$SAVED_FILE_ID" "$TEST_FILE_SHA"
echo "File verified on baseline: $SAVED_FILE_ID content intact"

# Record pre-upgrade migration count
DB_CONTAINER=$(docker compose -p "$COMPOSE_PROJECT" --env-file "$TEST_ENV_DIR/.env" \
    ps -q db 2>/dev/null || true)
if [ -z "$DB_CONTAINER" ]; then
    echo "FAIL: Could not find database container"
    exit 1
fi
check_migration_count "$DB_CONTAINER" "nyravio" "nyravio"
PRE_UPGRADE_MIGRATIONS="$MIGRATION_COUNT"
echo "Pre-upgrade migrations: $PRE_UPGRADE_MIGRATIONS"

check_migration_state "$DB_CONTAINER" "nyravio" "nyravio"
PRE_UPGRADE_STATE="$MIGRATION_STATE"

# ── Phase 3: Stop baseline application ──
echo ""
echo "Phase 3: Stopping baseline application..."
docker compose -p "$COMPOSE_PROJECT" --env-file "$TEST_ENV_DIR/.env" \
    stop nyravio
echo "Baseline stopped (database volume preserved)"

# ── Phase 4: Start upgraded version ──
echo ""
echo "Phase 4: Starting upgraded version..."
NYRAVIO_IMAGE="nyravio:verify" docker compose -p "$COMPOSE_PROJECT" \
    --env-file "$TEST_ENV_DIR/.env" \
    up -d --no-build --wait --wait-timeout 180

wait_for_ready "$BASE_URL" 120

# Verify image identity matches expected target (fail-closed)
# --expected-id is mandatory in strict mode — no fallback to mutable tag
if [ -z "$EXPECTED_IMAGE_ID" ]; then
    if [ "$STRICT" = "true" ]; then
        echo "FAIL: --expected-id is required in --strict mode (no mutable tag fallback)"
        exit 1
    fi
    EXPECTED_IMAGE_ID=$(docker inspect --format='{{.Id}}' nyravio:verify)
    echo "WARN: Using mutable tag nyravio:verify for identity — pass --expected-id for deterministic verification"
fi

verify_container_image "$EXPECTED_IMAGE_ID" "$COMPOSE_PROJECT" "$TEST_ENV_DIR/.env" "nyravio"
echo "Image identity verified: ${EXPECTED_IMAGE_ID:0:24}..."
TARGET_UID=$(docker compose -p "$COMPOSE_PROJECT" --env-file "$TEST_ENV_DIR/.env" exec -T nyravio id -u)
echo "Target runtime UID: $TARGET_UID"
if [ "$BASELINE_UID" != "$TARGET_UID" ]; then
    echo "FAIL: Runtime UID changed across upgrade: $BASELINE_UID -> $TARGET_UID"
    exit 1
fi

# Guard: upgrade test is meaningless if baseline and target are the same image.
if [ "$BASELINE_IMAGE_ID" = "$EXPECTED_IMAGE_ID" ]; then
    echo "FAIL: Baseline and target are the same image ($BASELINE_IMAGE_ID) — upgrade test requires different images"
    exit 1
fi

echo "Upgraded version started"

# ── Phase 5: Verify data persistence ──
echo ""
echo "Phase 5: Verifying data persistence after upgrade..."

# Re-authenticate on upgraded instance
api_login "$BASE_URL" "$TEST_EMAIL" "$TEST_PASSWORD"

# Verify thread content survived upgrade
verify_thread "$BASE_URL" "$ACCESS_TOKEN" "$SAVED_THREAD_ID" "$THREAD_TITLE"
echo "Data persistence verified: thread $SAVED_THREAD_ID intact"

# Verify uploaded file content survived upgrade
if ! verify_file_content "$BASE_URL" "$ACCESS_TOKEN" "$SAVED_FILE_ID" "$TEST_FILE_SHA"; then
    echo "Upgrade file diagnostics:"
    docker compose -p "$COMPOSE_PROJECT" --env-file "$TEST_ENV_DIR/.env" \
        exec -T nyravio sh -c 'id; stat -c "%u:%g %a %n" /app/data/uploads; ls -lR /app/data/uploads' || true
    docker compose -p "$COMPOSE_PROJECT" --env-file "$TEST_ENV_DIR/.env" \
        logs --tail=80 nyravio || true
    exit 1
fi
echo "File verified after upgrade: $SAVED_FILE_ID content intact"

# Verify post-upgrade migration count (fail-closed: database container must be accessible)
DB_CONTAINER=$(docker compose -p "$COMPOSE_PROJECT" --env-file "$TEST_ENV_DIR/.env" \
    ps -q db)
if [ -z "$DB_CONTAINER" ]; then
    echo "FAIL: No database container found after upgrade"
    exit 1
fi
check_migration_count "$DB_CONTAINER" "nyravio" "nyravio"
POST_UPGRADE_MIGRATIONS="$MIGRATION_COUNT"
if [ "$POST_UPGRADE_MIGRATIONS" -lt "$PRE_UPGRADE_MIGRATIONS" ]; then
    echo "FAIL: Migration count decreased: pre=$PRE_UPGRADE_MIGRATIONS post=$POST_UPGRADE_MIGRATIONS"
    exit 1
fi
echo "Post-upgrade migrations: $POST_UPGRADE_MIGRATIONS (pre: $PRE_UPGRADE_MIGRATIONS)"

# Verify pre-upgrade migration versions are preserved (not rewritten or dropped)
check_migration_state "$DB_CONTAINER" "nyravio" "nyravio"
POST_UPGRADE_STATE="$MIGRATION_STATE"

PRE_VERSIONS=$(echo "$PRE_UPGRADE_STATE" | jq -S '[.[] | {version, checksum}]')
POST_PRESERVED=$(echo "$POST_UPGRADE_STATE" | jq -S --argjson count "$(echo "$PRE_UPGRADE_STATE" | jq 'length')" '[.[:$count] | .[] | {version, checksum}]')
if [ "$PRE_VERSIONS" != "$POST_PRESERVED" ]; then
    echo "FAIL: Pre-upgrade migration state not preserved after upgrade"
    echo "  Pre:  $PRE_VERSIONS"
    echo "  Post: $POST_PRESERVED"
    exit 1
fi
echo "Migration state preserved: pre-upgrade versions and checksums intact"

# Verify liveness
if ! curl -sf "${BASE_URL}/health/live" > /dev/null 2>&1; then
    echo "FAIL: Liveness probe failed after upgrade"
    exit 1
fi

echo ""
echo "═══════════════════════════════════════════════"
echo " Upgrade test: PASSED"
echo " Baseline: $BASELINE → nyravio:verify"
echo " Data: thread $SAVED_THREAD_ID preserved"
echo " File: $SAVED_FILE_ID content verified"
echo " Migrations: ${PRE_UPGRADE_MIGRATIONS:-?} → ${POST_UPGRADE_MIGRATIONS:-?}"
echo "═══════════════════════════════════════════════"
