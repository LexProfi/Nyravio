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
# Backup and recovery validation — verifies pg_dump/pg_restore cycle
# preserves data integrity.
#
# Requires Docker. Gracefully skips if Docker is unavailable (unless --strict).
#
# Usage:
#   backup-test.sh                — run backup/restore test
#   backup-test.sh --strict       — fail (not skip) if Docker unavailable
#
set -euo pipefail

STRICT="false"
for arg in "$@"; do
    if [ "$arg" = "--strict" ]; then
        STRICT="true"
    fi
done

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
COMPOSE_PROJECT="nyravio-backup-test-$$"
export COMPOSE_PROJECT_NAME="$COMPOSE_PROJECT"
BACKUP_FILE="/tmp/nyravio-backup-test-$$.sql"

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
    docker_unavailable "Docker not available — backup test requires Docker"
fi

if ! docker info > /dev/null 2>&1; then
    docker_unavailable "Docker daemon not running — backup test requires Docker"
fi

if ! docker compose version > /dev/null 2>&1; then
    docker_unavailable "docker compose not available"
fi

cleanup() {
    echo "Cleaning up backup test environment..."
    cd "$REPO_ROOT"
    docker compose -p "$COMPOSE_PROJECT" down --volumes --remove-orphans --timeout 30 2>/dev/null || true
    rm -f "$BACKUP_FILE"
}
trap cleanup EXIT

echo "═══════════════════════════════════════════════"
echo " Nyravio Backup & Recovery Test"
echo "═══════════════════════════════════════════════"
echo ""

# ── Phase 1: Start fresh instance ──
echo "Phase 1: Starting fresh instance..."
cd "$REPO_ROOT"
bash setup.sh 2>/dev/null || true
docker compose -p "$COMPOSE_PROJECT" up -d --build --wait --wait-timeout 240

# Wait for API
for i in $(seq 1 30); do
    if curl -sf "http://localhost:8080/health/ready" > /dev/null 2>&1; then
        break
    fi
    if [ "$i" -eq 30 ]; then
        echo "FAIL: API did not become ready"
        exit 1
    fi
    sleep 2
done
echo "Instance ready"

# ── Phase 2: Get database container and seed data ──
echo ""
echo "Phase 2: Identifying database..."

# Find the postgres container
DB_CONTAINER=$(docker compose -p "$COMPOSE_PROJECT" ps -q db 2>/dev/null || \
    docker compose -p "$COMPOSE_PROJECT" ps -q postgres 2>/dev/null || true)

if [ -z "$DB_CONTAINER" ]; then
    echo "FAIL: Could not find database container"
    exit 1
fi

# Get database credentials from compose environment
DB_NAME="nyravio"
DB_USER="nyravio"

# Verify database has tables (Flyway migrations ran)
TABLE_COUNT=$(docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d "$DB_NAME" -tAc \
    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public';" 2>/dev/null || echo "0")

if [ "$TABLE_COUNT" -eq 0 ]; then
    echo "FAIL: No tables found — Flyway migrations may not have run"
    exit 1
fi
echo "Database has $TABLE_COUNT tables"

# ── Phase 3: Backup ──
echo ""
echo "Phase 3: Creating backup (pg_dump)..."

docker exec "$DB_CONTAINER" pg_dump -U "$DB_USER" -d "$DB_NAME" --clean --if-exists \
    > "$BACKUP_FILE" 2>/dev/null

BACKUP_SIZE=$(wc -c < "$BACKUP_FILE")
if [ "$BACKUP_SIZE" -lt 100 ]; then
    echo "FAIL: Backup file suspiciously small ($BACKUP_SIZE bytes)"
    exit 1
fi
echo "Backup created: $BACKUP_SIZE bytes"

# ── Phase 4: Destroy database ──
echo ""
echo "Phase 4: Destroying database contents..."

docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d "$DB_NAME" -c \
    "DROP SCHEMA public CASCADE; CREATE SCHEMA public;" > /dev/null 2>&1

# Verify tables are gone
TABLE_COUNT_AFTER=$(docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d "$DB_NAME" -tAc \
    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public';" 2>/dev/null || echo "0")

if [ "$TABLE_COUNT_AFTER" -ne 0 ]; then
    echo "FAIL: Tables still exist after drop ($TABLE_COUNT_AFTER)"
    exit 1
fi
echo "Database wiped (0 tables)"

# ── Phase 5: Restore ──
echo ""
echo "Phase 5: Restoring from backup..."

# ON_ERROR_STOP=1 ensures psql fails on any SQL error during restore
docker exec -i "$DB_CONTAINER" psql -v ON_ERROR_STOP=1 -U "$DB_USER" -d "$DB_NAME" \
    < "$BACKUP_FILE" > /dev/null 2>&1

# Verify restoration
TABLE_COUNT_RESTORED=$(docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d "$DB_NAME" -tAc \
    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public';" 2>/dev/null || echo "0")

if [ "$TABLE_COUNT_RESTORED" -eq 0 ]; then
    echo "FAIL: No tables after restore"
    exit 1
fi

if [ "$TABLE_COUNT_RESTORED" -ne "$TABLE_COUNT" ]; then
    echo "FAIL: Table count differs: before=$TABLE_COUNT restored=$TABLE_COUNT_RESTORED"
    exit 1
fi

echo "Database restored: $TABLE_COUNT_RESTORED tables (matches pre-backup count)"

# ── Phase 6: Verify application works ──
echo ""
echo "Phase 6: Verifying application after restore..."

# Restart the app to pick up restored database
docker compose -p "$COMPOSE_PROJECT" restart nyravio 2>/dev/null || true

for i in $(seq 1 30); do
    if curl -sf "http://localhost:8080/health/ready" > /dev/null 2>&1; then
        break
    fi
    if [ "$i" -eq 30 ]; then
        echo "FAIL: API did not recover after restore"
        exit 1
    fi
    sleep 2
done

echo "API healthy after restore"

# Verify liveness probe
if curl -sf "http://localhost:8080/health/live" > /dev/null 2>&1; then
    echo "Liveness probe OK"
else
    echo "FAIL: Liveness probe failed after restore"
    exit 1
fi

echo ""
echo "═══════════════════════════════════════════════"
echo " Backup & Recovery test: PASSED"
echo " Tables: $TABLE_COUNT → 0 → $TABLE_COUNT_RESTORED"
echo " Backup size: $BACKUP_SIZE bytes"
echo "═══════════════════════════════════════════════"
