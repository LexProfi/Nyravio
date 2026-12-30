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
# Backup and recovery validation — verifies that pg_dump/pg_restore cycle
# preserves data integrity. Creates real data via API, backs up, restores
# to a SEPARATE environment, and verifies content matches.
#
# Requires Docker and jq. Gracefully skips if unavailable (unless --strict).
#
# Usage:
#   backup-test.sh                                    — run backup/restore test
#   backup-test.sh --strict                           — fail if prerequisites missing
#   backup-test.sh --strict --expected-id ID          — verify target image identity
#
set -euo pipefail

STRICT="false"
EXPECTED_IMAGE_ID=""
while [ $# -gt 0 ]; do
    case "$1" in
        --strict)       STRICT="true"; shift ;;
        --expected-id)  EXPECTED_IMAGE_ID="${2:-}"; shift 2 ;;
        -*)             echo "Unknown flag: $1"; exit 1 ;;
        *)              echo "Unknown argument: $1"; exit 1 ;;
    esac
done

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

# shellcheck source=lib-test-helpers.sh
source "$SCRIPT_DIR/lib-test-helpers.sh"

# Isolate from caller's environment before creating any resources.
isolate_test_environment "$REPO_ROOT"

# Resolve candidate image identity once and export it. All Compose operations —
# including 'docker compose run' helpers — inherit this value, preventing any
# auxiliary container from silently using the compose.yaml default (nyravio:local).
CANDIDATE_IMAGE="${NYRAVIO_IMAGE:-nyravio:verify}"
export NYRAVIO_IMAGE="$CANDIDATE_IMAGE"

# Isolated environments: source and restore are separate compose projects
SOURCE_PROJECT="nyravio-backup-src-$$"
RESTORE_PROJECT="nyravio-backup-dst-$$"
SOURCE_PORT=$((19000 + ($$ % 1000)))
RESTORE_PORT=$((20000 + ($$ % 1000)))
TEST_ENV_DIR=$(mktemp -d)
BACKUP_FILE="$TEST_ENV_DIR/backup.sql"

TEST_EMAIL="backup-admin@nyravio.test"
TEST_PASSWORD="BackupTest!42x"
TEST_DISPLAY="Backup Admin"
THREAD_TITLE="Backup-Recovery-$(date +%s)"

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
for tool in jq python3 openssl; do
    if ! command -v "$tool" > /dev/null 2>&1; then
        docker_unavailable "$tool not available"
    fi
done

cleanup() {
    echo "Cleaning up backup test environments..."
    cd "$REPO_ROOT"
    if [ -f "$TEST_ENV_DIR/source.env" ]; then
        docker compose -p "$SOURCE_PROJECT" --env-file "$TEST_ENV_DIR/source.env" \
            down --volumes --remove-orphans --timeout 30 2>/dev/null || true
    else
        docker compose -p "$SOURCE_PROJECT" down --volumes --remove-orphans --timeout 30 2>/dev/null || true
    fi
    if [ -f "$TEST_ENV_DIR/restore.env" ]; then
        docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
            down --volumes --remove-orphans --timeout 30 2>/dev/null || true
    else
        docker compose -p "$RESTORE_PROJECT" down --volumes --remove-orphans --timeout 30 2>/dev/null || true
    fi
    rm -rf "$TEST_ENV_DIR"
}
trap cleanup EXIT

echo "═══════════════════════════════════════════════"
echo " Nyravio Backup & Recovery Test"
echo "═══════════════════════════════════════════════"
echo ""

# ── Generate isolated .env for source ──
SETUP_TOKEN=$(openssl rand -base64 24 2>/dev/null || head -c 32 /dev/urandom | base64)
SIGNING_SECRET=$(openssl rand -base64 48 2>/dev/null || head -c 48 /dev/urandom | base64)
ENCRYPTION_KEY=$(openssl rand -base64 32 2>/dev/null || head -c 32 /dev/urandom | base64)
DB_PASSWORD=$(openssl rand -base64 24 2>/dev/null || head -c 24 /dev/urandom | base64)

cat > "$TEST_ENV_DIR/source.env" <<ENVEOF
NYRAVIO_SIGNING_SECRET=$SIGNING_SECRET
NYRAVIO_ADMIN_ENCRYPTION_KEY=$ENCRYPTION_KEY
POSTGRES_PASSWORD=$DB_PASSWORD
NYRAVIO_SETUP_TOKEN=$SETUP_TOKEN
NYRAVIO_PORT=$SOURCE_PORT
ENVEOF

# Restore env uses same secrets (required for token/encryption compatibility)
cat > "$TEST_ENV_DIR/restore.env" <<ENVEOF
NYRAVIO_SIGNING_SECRET=$SIGNING_SECRET
NYRAVIO_ADMIN_ENCRYPTION_KEY=$ENCRYPTION_KEY
POSTGRES_PASSWORD=$DB_PASSWORD
NYRAVIO_SETUP_TOKEN=$SETUP_TOKEN
NYRAVIO_PORT=$RESTORE_PORT
ENVEOF

SOURCE_URL="http://127.0.0.1:${SOURCE_PORT}"
RESTORE_URL="http://127.0.0.1:${RESTORE_PORT}"

# ── Prerequisite: verify all required images exist locally ──
# --pull never requires images to be pre-pulled or built. Resolve image names
# from compose config (not hardcoded) and verify each is available.
REQUIRED_IMAGES=$(docker compose -p "$SOURCE_PROJECT" --env-file "$TEST_ENV_DIR/source.env" \
    config --images 2>/dev/null) || {
    echo "FAIL: Could not resolve compose image list"
    exit 1
}
MISSING_IMAGES=""
while IFS= read -r img; do
    [ -z "$img" ] && continue
    if ! docker image inspect "$img" > /dev/null 2>&1; then
        MISSING_IMAGES="${MISSING_IMAGES}  - $img"$'\n'
    fi
done <<< "$REQUIRED_IMAGES"
if [ -n "$MISSING_IMAGES" ]; then
    echo "FAIL: Required images not found locally (--pull never requires pre-pulled images):"
    echo "$MISSING_IMAGES"
    exit 1
fi
echo "All compose images verified locally: $(echo "$REQUIRED_IMAGES" | tr '\n' ' ')"

# ── Phase 1: Start source instance ──
echo "Phase 1: Starting source instance (port $SOURCE_PORT)..."
cd "$REPO_ROOT"
NYRAVIO_IMAGE="$CANDIDATE_IMAGE" docker compose -p "$SOURCE_PROJECT" \
    --env-file "$TEST_ENV_DIR/source.env" \
    up -d --no-build --pull never --wait --wait-timeout 240

wait_for_ready "$SOURCE_URL" 120

# --expected-id is mandatory in strict mode — no fallback to mutable tag
if [ -z "$EXPECTED_IMAGE_ID" ]; then
    if [ "$STRICT" = "true" ]; then
        echo "FAIL: --expected-id is required in --strict mode (no mutable tag fallback)"
        exit 1
    fi
    EXPECTED_IMAGE_ID=$(docker inspect --format='{{.Id}}' "$CANDIDATE_IMAGE")
    echo "WARN: Using mutable tag for identity — pass --expected-id for deterministic verification"
fi
verify_container_image "$EXPECTED_IMAGE_ID" "$SOURCE_PROJECT" "$TEST_ENV_DIR/source.env" "nyravio"
echo "Source instance ready (image verified)"

# ── Phase 2: Create data via API ──
echo ""
echo "Phase 2: Creating data via API..."

run_setup "$SOURCE_URL" "$SETUP_TOKEN" "$TEST_EMAIL" "$TEST_PASSWORD" "$TEST_DISPLAY"
api_login "$SOURCE_URL" "$TEST_EMAIL" "$TEST_PASSWORD"
create_thread "$SOURCE_URL" "$ACCESS_TOKEN" "$CSRF_TOKEN" "$THREAD_TITLE"

SAVED_THREAD_ID="$CREATED_THREAD_ID"
echo "Created thread: $SAVED_THREAD_ID (title: $THREAD_TITLE)"

verify_thread "$SOURCE_URL" "$ACCESS_TOKEN" "$SAVED_THREAD_ID" "$THREAD_TITLE"
echo "Data verified on source"

# Upload test file for file-level backup verification
TEST_FILE="$TEST_ENV_DIR/test-upload.txt"
echo "backup-test-content-$(date +%s)" > "$TEST_FILE"
TEST_FILE_SHA=$(sha256sum "$TEST_FILE" | awk '{print $1}')
upload_file "$SOURCE_URL" "$ACCESS_TOKEN" "$CSRF_TOKEN" "$TEST_FILE"
SAVED_FILE_ID="$UPLOADED_FILE_ID"
echo "Uploaded file: $SAVED_FILE_ID (sha256: ${TEST_FILE_SHA:0:16}...)"

# Create encrypted admin config entry for backup/recovery verification
echo "Creating encrypted admin config entry..."
CONFIG_RESP_CODE=$(curl -sS -w '%{http_code}' -o /dev/null \
    -X PUT "${SOURCE_URL}/api/admin/config/web_search" \
    -H "Authorization: Bearer $ACCESS_TOKEN" \
    -H "X-CSRF-Token: $CSRF_TOKEN" \
    -H "Content-Type: application/json" \
    -d '{"expectedVersion":"absent","value":{"credential":"test-backup-api-key-12345","provider":"tavily"}}')
if [ "$CONFIG_RESP_CODE" != "200" ]; then
    echo "FAIL: Admin config write returned HTTP $CONFIG_RESP_CODE"
    exit 1
fi

# Verify the credential is stored (GET returns masked sentinel for encrypted fields)
VERIFY_CONFIG=$(curl -sS -H "Authorization: Bearer $ACCESS_TOKEN" \
    "${SOURCE_URL}/api/admin/config/web_search")
HAS_SECRET=$(echo "$VERIFY_CONFIG" | jq -r '.value.credential // empty')
if [ -z "$HAS_SECRET" ]; then
    echo "FAIL: Encrypted credential not stored in admin config"
    exit 1
fi
echo "Encrypted admin config entry created and verified"

# Use the existing LOCAL provider contract; no outbound request is required.
DECRYPT_VERIFY_CRED=$(openssl rand -hex 24)
DECRYPT_VERIFY_SUFFIX="${DECRYPT_VERIFY_CRED: -4}"
PROVIDER_RESP_CODE=$(curl -sS -w '%{http_code}' -o "$TEST_ENV_DIR/provider.json" \
    -X POST "${SOURCE_URL}/api/admin/llm-providers" \
    -H "Authorization: Bearer $ACCESS_TOKEN" \
    -H "X-CSRF-Token: $CSRF_TOKEN" \
    -H "Content-Type: application/json" \
    -d "{\"providerType\":\"LOCAL\",\"baseUrl\":\"http://127.0.0.1:1/unused\",\"credential\":\"$DECRYPT_VERIFY_CRED\",\"authStrategy\":\"BEARER_TOKEN\",\"enabled\":false}")
if [ "$PROVIDER_RESP_CODE" != "201" ]; then
    echo "FAIL: LLM provider creation returned HTTP $PROVIDER_RESP_CODE"
    exit 1
fi
PROVIDER_INDEX=$(jq -er '.connectionIndex | select(type == "number" and . >= 0 and floor == .)' \
    "$TEST_ENV_DIR/provider.json")

verify_decrypted_provider() {
    local url="$1" response
    response=$(curl -fsS -H "Authorization: Bearer $ACCESS_TOKEN" \
        "$url/api/admin/llm-providers/$PROVIDER_INDEX") || return 1
    if ! jq -e --argjson index "$PROVIDER_INDEX" --arg hint "****$DECRYPT_VERIFY_SUFFIX" \
        '.connectionIndex == $index and .providerType == "LOCAL" and .credentialHint == $hint' \
        <<< "$response" >/dev/null; then
        echo "FAIL: Provider identity or decrypted credential hint mismatch"
        return 1
    fi
}
verify_decrypted_provider "$SOURCE_URL"
echo "LLM provider created and credential hint verified"

# ── Phase 3: Backup (application stopped for consistent snapshot) ──
echo ""
echo "Phase 3: Creating backup..."

DB_CONTAINER=$(docker compose -p "$SOURCE_PROJECT" --env-file "$TEST_ENV_DIR/source.env" \
    ps -q db)
if [ -z "$DB_CONTAINER" ]; then
    echo "FAIL: Could not find source database container"
    exit 1
fi

DB_NAME="nyravio"
DB_USER="nyravio"

# Capture the actual encrypted JSON from the isolated tenant catalogue.
read_catalogue() {
    docker exec "$1" psql -X -v ON_ERROR_STOP=1 -U "$DB_USER" -d "$DB_NAME" -tAc \
        "SELECT config_value FROM admin_config WHERE config_key = 'llm.provider.catalogue';"
}
SOURCE_CATALOGUE=$(read_catalogue "$DB_CONTAINER")
jq -se --argjson index "$PROVIDER_INDEX" '
    select(length == 1) | .[0] | arrays |
    map(select(.connectionIndex == $index)) | select(length == 1) |
    .[0].credential | strings | select(startswith("enc:") and length > 4)
' <<< "$SOURCE_CATALOGUE" >/dev/null
if [[ "$SOURCE_CATALOGUE" == *"$DECRYPT_VERIFY_CRED"* ]]; then
    echo "FAIL: Plaintext credential found in persisted catalogue"
    exit 1
fi
echo "Source credential encrypted at rest"

# Record pre-backup state (app still running)
TABLE_COUNT=$(docker exec "$DB_CONTAINER" psql -U "$DB_USER" -d "$DB_NAME" -tAc \
    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public';")
echo "Source database: $TABLE_COUNT tables"

check_migration_count "$DB_CONTAINER" "$DB_USER" "$DB_NAME"
SOURCE_MIGRATION_COUNT="$MIGRATION_COUNT"
echo "Source migrations: $SOURCE_MIGRATION_COUNT"

check_migration_state "$DB_CONTAINER" "$DB_USER" "$DB_NAME"
SOURCE_MIGRATION_STATE="$MIGRATION_STATE"
echo "Source migration state captured ($(echo "$SOURCE_MIGRATION_STATE" | jq 'length') entries)"

# Capture source app container ID before stopping (docker cp needs it)
SOURCE_APP=$(docker compose -p "$SOURCE_PROJECT" --env-file "$TEST_ENV_DIR/source.env" \
    ps -q nyravio)
if [ -z "$SOURCE_APP" ]; then
    echo "FAIL: Could not find source application container"
    exit 1
fi

# Stop application before backup for consistent snapshot (database keeps running)
echo "Stopping source application for consistent backup..."
docker compose -p "$SOURCE_PROJECT" --env-file "$TEST_ENV_DIR/source.env" \
    stop nyravio

# Verify app is in "exited" state (fail-closed — rejects "unknown", "dead", etc.)
require_container_stopped "$SOURCE_APP" "source application"
echo "Source application stopped (confirmed exited)"

docker exec "$DB_CONTAINER" pg_dump -U "$DB_USER" -d "$DB_NAME" --clean --if-exists \
    > "$BACKUP_FILE"

BACKUP_SIZE=$(wc -c < "$BACKUP_FILE")
if [ "$BACKUP_SIZE" -lt 100 ]; then
    echo "FAIL: Backup file suspiciously small ($BACKUP_SIZE bytes)"
    exit 1
fi
echo "Backup created: $BACKUP_SIZE bytes"

# Generate backup metadata for verification before restore
BACKUP_SHA=$(sha256sum "$BACKUP_FILE" | awk '{print $1}')
BACKUP_TIMESTAMP=$(date -u +%Y-%m-%dT%H:%M:%SZ)
SOURCE_IMAGE_ID=$(docker inspect --format='{{.Id}}' "$CANDIDATE_IMAGE")
PG_VERSION=$(docker exec "$DB_CONTAINER" psql -X -U "$DB_USER" -d "$DB_NAME" -tAc "SHOW server_version;")
cat > "$TEST_ENV_DIR/backup-metadata.json" <<METAEOF
{
  "timestamp": "$BACKUP_TIMESTAMP",
  "image_id": "$SOURCE_IMAGE_ID",
  "pg_version": "$PG_VERSION",
  "dump_sha256": "$BACKUP_SHA",
  "dump_size_bytes": $BACKUP_SIZE,
  "migration_count": $SOURCE_MIGRATION_COUNT
}
METAEOF
echo "Backup metadata: sha256=${BACKUP_SHA:0:16}... pg=$PG_VERSION"

# Backup uploads volume (docker cp works on stopped containers — fail-closed)
docker cp "$SOURCE_APP:/app/data/uploads" "$TEST_ENV_DIR/uploads-backup"
echo "Uploads volume backed up"

# Restart source application after backup
docker compose -p "$SOURCE_PROJECT" --env-file "$TEST_ENV_DIR/source.env" \
    start nyravio

# ── Phase 4: Start separate restore environment ──
echo ""
echo "Phase 4: Starting restore environment (port $RESTORE_PORT)..."

NYRAVIO_IMAGE="$CANDIDATE_IMAGE" docker compose -p "$RESTORE_PROJECT" \
    --env-file "$TEST_ENV_DIR/restore.env" \
    up -d --no-build --pull never --wait --wait-timeout 240

wait_for_ready "$RESTORE_URL" 120

# Capture restore app container ID before stopping (docker cp needs it)
RESTORE_APP=$(docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
    ps -q nyravio)
if [ -z "$RESTORE_APP" ]; then
    echo "FAIL: Could not find restore application container"
    exit 1
fi

# Stop application before restore (keep db running)
docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
    stop nyravio

RESTORE_DB=$(docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
    ps -q db)
if [ -z "$RESTORE_DB" ]; then
    echo "FAIL: Could not find restore database container"
    exit 1
fi

# ── Phase 5: Atomic restore with schema cleanup ──
echo ""
echo "Phase 5: Restoring backup to separate environment..."

# Preflight checks: verify backup integrity before destructive operations
if [ ! -f "$BACKUP_FILE" ] || [ ! -r "$BACKUP_FILE" ]; then
    echo "FAIL: Backup file missing or not readable: $BACKUP_FILE"
    exit 1
fi
PREFLIGHT_SIZE=$(wc -c < "$BACKUP_FILE")
if [ "$PREFLIGHT_SIZE" -lt 100 ]; then
    echo "FAIL: Backup file too small for valid dump ($PREFLIGHT_SIZE bytes)"
    exit 1
fi
PREFLIGHT_SHA=$(sha256sum "$BACKUP_FILE" | awk '{print $1}')
if [ "$PREFLIGHT_SHA" != "$BACKUP_SHA" ]; then
    echo "FAIL: Backup checksum mismatch before restore (expected ${BACKUP_SHA:0:16}..., got ${PREFLIGHT_SHA:0:16}...)"
    exit 1
fi
echo "Preflight passed: backup intact ($PREFLIGHT_SIZE bytes, checksum verified)"

# Explicit psql contract: -X skips .psqlrc, -c runs schema reset, -f reads
# dump from stdin. --single-transaction wraps both in one transaction:
# if any statement fails, the entire restore rolls back.
docker exec -i "$RESTORE_DB" psql -X --single-transaction -v ON_ERROR_STOP=1 \
    -U "$DB_USER" -d "$DB_NAME" \
    -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;" \
    -f - < "$BACKUP_FILE" > /dev/null 2>&1

RESTORED_TABLE_COUNT=$(docker exec "$RESTORE_DB" psql -U "$DB_USER" -d "$DB_NAME" -tAc \
    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public';")

if [ "$RESTORED_TABLE_COUNT" -eq 0 ]; then
    echo "FAIL: No tables after restore"
    exit 1
fi
if [ "$RESTORED_TABLE_COUNT" -ne "$TABLE_COUNT" ]; then
    echo "FAIL: Table count mismatch: source=$TABLE_COUNT restored=$RESTORED_TABLE_COUNT"
    exit 1
fi
echo "Database restored: $RESTORED_TABLE_COUNT tables (matches source)"

# Verify migration count matches source
check_migration_count "$RESTORE_DB" "$DB_USER" "$DB_NAME"
RESTORE_MIGRATION_COUNT="$MIGRATION_COUNT"
if [ "$RESTORE_MIGRATION_COUNT" != "$SOURCE_MIGRATION_COUNT" ]; then
    echo "FAIL: Migration count mismatch: source=$SOURCE_MIGRATION_COUNT restored=$RESTORE_MIGRATION_COUNT"
    exit 1
fi
echo "Migrations preserved: $RESTORE_MIGRATION_COUNT (matches source)"

# Verify full migration state (versions, checksums, success) matches source
check_migration_state "$RESTORE_DB" "$DB_USER" "$DB_NAME"
RESTORE_MIGRATION_STATE="$MIGRATION_STATE"

# Compare migration versions and checksums between source and restore
SOURCE_VERSIONS=$(echo "$SOURCE_MIGRATION_STATE" | jq -S '[.[] | {version, checksum}]')
RESTORE_VERSIONS=$(echo "$RESTORE_MIGRATION_STATE" | jq -S '[.[] | {version, checksum}]')
if [ "$SOURCE_VERSIONS" != "$RESTORE_VERSIONS" ]; then
    echo "FAIL: Migration state mismatch between source and restore"
    echo "  Source:  $SOURCE_VERSIONS"
    echo "  Restore: $RESTORE_VERSIONS"
    exit 1
fi
echo "Migration state verified: versions and checksums match"

# Restore uploads volume (docker cp works on stopped containers — fail-closed)
if [ ! -d "$TEST_ENV_DIR/uploads-backup" ]; then
    echo "FAIL: Uploads backup directory not found"
    exit 1
fi

# Plant stale files (normal + hidden + nested) to verify cleanup removes all
docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
    run --rm --pull never --no-deps --user root --entrypoint sh nyravio -c \
    "echo stale > /app/data/uploads/stale-file.txt && \
     echo hidden > /app/data/uploads/.hidden-stale && \
     mkdir -p /app/data/uploads/.hidden-dir && \
     echo nested > /app/data/uploads/.hidden-dir/nested.txt"
echo "Stale files planted (normal + hidden + nested directory)"

# Remove all stale files including hidden ones (BusyBox-compatible)
docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
    run --rm --pull never --no-deps --user root --entrypoint sh nyravio -c \
    "find /app/data/uploads -mindepth 1 -maxdepth 1 -exec rm -rf {} +"

# Verify cleanup removed all stale files (fail-closed)
STALE_COUNT=$(docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
    run --rm --pull never --no-deps --user root --entrypoint sh nyravio -c \
    "find /app/data/uploads -mindepth 1 | wc -l")
STALE_COUNT=$(echo "$STALE_COUNT" | tr -d '[:space:]')
if [ "$STALE_COUNT" != "0" ]; then
    echo "FAIL: Stale file cleanup incomplete — $STALE_COUNT entries remain"
    exit 1
fi
echo "Stale file cleanup verified: all files including hidden ones removed"

docker cp "$TEST_ENV_DIR/uploads-backup/." "$RESTORE_APP:/app/data/uploads/"
# Fix ownership: docker cp creates files as root; app runs as nyravio.
docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
    run --rm --pull never --no-deps --user root --entrypoint sh nyravio -c \
    "chown -R nyravio:nyravio /app/data/uploads"
echo "Uploads volume restored (ownership fixed)"

# ── Phase 6: Verify application on restored data ──
echo ""
echo "Phase 6: Verifying application on restored data..."

docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
    start nyravio

wait_for_ready "$RESTORE_URL" 120

# Verify restore container uses expected image
verify_container_image "$EXPECTED_IMAGE_ID" "$RESTORE_PROJECT" "$TEST_ENV_DIR/restore.env" "nyravio"
echo "Restore instance image verified"

# Re-authenticate against restored instance
api_login "$RESTORE_URL" "$TEST_EMAIL" "$TEST_PASSWORD"

# Verify thread content survived backup/restore
verify_thread "$RESTORE_URL" "$ACCESS_TOKEN" "$SAVED_THREAD_ID" "$THREAD_TITLE"
echo "Data verified after restore: thread $SAVED_THREAD_ID intact"

# Verify uploaded file content survived backup/restore
verify_file_content "$RESTORE_URL" "$ACCESS_TOKEN" "$SAVED_FILE_ID" "$TEST_FILE_SHA"
echo "File verified after restore: $SAVED_FILE_ID content intact"

# Verify write-after-restore: upload a NEW file to confirm ownership allows writes
POST_RESTORE_FILE="$TEST_ENV_DIR/post-restore-upload.txt"
echo "post-restore-write-test-$(date +%s)" > "$POST_RESTORE_FILE"
POST_RESTORE_SHA=$(sha256sum "$POST_RESTORE_FILE" | awk '{print $1}')
upload_file "$RESTORE_URL" "$ACCESS_TOKEN" "$CSRF_TOKEN" "$POST_RESTORE_FILE"
verify_file_content "$RESTORE_URL" "$ACCESS_TOKEN" "$UPLOADED_FILE_ID" "$POST_RESTORE_SHA"
echo "Write-after-restore verified: new file $UPLOADED_FILE_ID uploaded and read back"

# Verify encrypted admin config survives backup/restore
RESTORED_CONFIG=$(curl -sS -H "Authorization: Bearer $ACCESS_TOKEN" \
    "${RESTORE_URL}/api/admin/config/web_search")
RESTORED_SECRET=$(echo "$RESTORED_CONFIG" | jq -r '.value.credential // empty')
if [ -z "$RESTORED_SECRET" ]; then
    echo "FAIL: Encrypted credential lost after restore"
    exit 1
fi
RESTORED_PROVIDER=$(echo "$RESTORED_CONFIG" | jq -r '.value.provider // empty')
if [ "$RESTORED_PROVIDER" != "tavily" ]; then
    echo "FAIL: Admin config provider field lost after restore (got: $RESTORED_PROVIDER)"
    exit 1
fi
echo "Admin config entry preserved after restore"

# Compare persisted ciphertext and authenticated decryption after restore.
RESTORED_CATALOGUE=$(read_catalogue "$RESTORE_DB")
if [ "$RESTORED_CATALOGUE" != "$SOURCE_CATALOGUE" ]; then
    echo "FAIL: Persisted provider catalogue changed during restore"
    exit 1
fi
verify_decrypted_provider "$RESTORE_URL"
echo "Restored ciphertext preserved and authenticated decryption verified"

# Verify liveness
if ! curl -sf "${RESTORE_URL}/health/live" > /dev/null 2>&1; then
    echo "FAIL: Liveness probe failed on restored instance"
    exit 1
fi

# Recreate only the application container when changing its environment.
# Preserve the restored database and mounted uploads, and never rebuild.
recreate_restore_app() {
    local key="$1" signing_secret="${2:-$SIGNING_SECRET}" previous="$RESTORE_APP"
    NYRAVIO_SIGNING_SECRET="$signing_secret" NYRAVIO_ADMIN_ENCRYPTION_KEY="$key" NYRAVIO_IMAGE="$CANDIDATE_IMAGE" \
        docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
        up -d --no-deps --no-build --pull never --force-recreate nyravio
    RESTORE_APP=$(docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" ps -q nyravio)
    [ -n "$RESTORE_APP" ] && [ "$RESTORE_APP" != "$previous" ] || {
        echo "FAIL: Restore application container was not recreated"
        return 1
    }
    docker inspect "$RESTORE_APP" | jq -e --arg expected "NYRAVIO_ADMIN_ENCRYPTION_KEY=$key" \
        '.[0].Config.Env | map(select(startswith("NYRAVIO_ADMIN_ENCRYPTION_KEY="))) == [$expected]' >/dev/null
    docker inspect "$RESTORE_APP" | jq -e --arg expected "NYRAVIO_SIGNING_SECRET=$signing_secret" \
        '.[0].Config.Env | map(select(startswith("NYRAVIO_SIGNING_SECRET="))) == [$expected]' >/dev/null
    [ "$(docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" ps -q db)" = "$RESTORE_DB" ]
    verify_container_image "$EXPECTED_IMAGE_ID" "$RESTORE_PROJECT" "$TEST_ENV_DIR/restore.env" nyravio
    wait_for_ready "$RESTORE_URL" 120
    api_login "$RESTORE_URL" "$TEST_EMAIL" "$TEST_PASSWORD"
}

expect_decryption_failure() {
    local code logs
    # Prove authenticated API access and health independently of this endpoint.
    verify_thread "$RESTORE_URL" "$ACCESS_TOKEN" "$SAVED_THREAD_ID" "$THREAD_TITLE"
    curl -fsS "$RESTORE_URL/health/live" >/dev/null
    code=$(curl -sS -w '%{http_code}' -o /dev/null \
        -H "Authorization: Bearer $ACCESS_TOKEN" \
        "$RESTORE_URL/api/admin/llm-providers/$PROVIDER_INDEX")
    if [ "$code" != "500" ]; then
        echo "FAIL: Expected HTTP 500 for authenticated decryption failure, got $code"
        return 1
    fi
    logs=$(docker logs "$RESTORE_APP" 2>&1)
    if [[ "$logs" != *"Failed to decrypt config value"* || "$logs" != *"AEADBadTagException"* ]]; then
        echo "FAIL: AES-GCM authentication failure not found in application diagnostics"
        return 1
    fi
}

# ── Phase 6b: Negative restore test (corrupt dump → rollback preserves data) ──
echo ""
echo "Phase 6b: Verifying failed restore preserves existing data..."

# Record current state before attempted corrupt restore
PRE_CORRUPT_TABLE_COUNT=$(docker exec "$RESTORE_DB" psql -X -U "$DB_USER" -d "$DB_NAME" -tAc \
    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public';")

# Create a corrupt SQL dump that will fail mid-transaction
CORRUPT_FILE="$TEST_ENV_DIR/corrupt-backup.sql"
{
    echo "CREATE TABLE negative_test_canary (id int);"
    echo "INSERT INTO negative_test_canary VALUES (1);"
    echo "THIS IS NOT VALID SQL AND WILL CAUSE AN ERROR;"
} > "$CORRUPT_FILE"

# Stop application before corrupt restore attempt
docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" \
    stop nyravio
require_container_stopped "$RESTORE_APP" "restore application"

# Attempt restore with corrupt dump — MUST fail with a SQL syntax error.
# Capture stderr to verify the diagnostic is a genuine SQL parse failure,
# not an unrelated connection error or permission denial.
CORRUPT_STDERR="$TEST_ENV_DIR/corrupt-restore-stderr.txt"
if docker exec -i "$RESTORE_DB" psql -X --single-transaction -v ON_ERROR_STOP=1 \
    -U "$DB_USER" -d "$DB_NAME" \
    -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;" \
    -f - < "$CORRUPT_FILE" > /dev/null 2>"$CORRUPT_STDERR"; then
    echo "FAIL: Corrupt restore should have failed but succeeded"
    exit 1
fi
# Verify the failure is a SQL syntax error (not a connectivity/auth issue)
if ! grep -qi "syntax error" "$CORRUPT_STDERR"; then
    echo "FAIL: Corrupt restore failed but not with expected SQL syntax error"
    echo "  Captured stderr:"
    cat "$CORRUPT_STDERR"
    exit 1
fi
echo "Corrupt restore correctly rejected (SQL syntax error confirmed)"

# Verify original data is preserved (single-transaction rollback)
POST_CORRUPT_TABLE_COUNT=$(docker exec "$RESTORE_DB" psql -X -U "$DB_USER" -d "$DB_NAME" -tAc \
    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public';")
if [ "$POST_CORRUPT_TABLE_COUNT" != "$PRE_CORRUPT_TABLE_COUNT" ]; then
    echo "FAIL: Table count changed after failed restore: before=$PRE_CORRUPT_TABLE_COUNT after=$POST_CORRUPT_TABLE_COUNT"
    exit 1
fi

# Verify the canary table from corrupt dump was NOT created (transaction rolled back)
CANARY_EXISTS=$(docker exec "$RESTORE_DB" psql -X -U "$DB_USER" -d "$DB_NAME" -tAc \
    "SELECT count(*) FROM information_schema.tables WHERE table_name = 'negative_test_canary';")
if [ "$CANARY_EXISTS" != "0" ]; then
    echo "FAIL: Canary table from corrupt dump survived rollback"
    exit 1
fi
echo "Data preserved after failed restore: $POST_CORRUPT_TABLE_COUNT tables intact, canary absent"

# Restart application and verify it works with original data
recreate_restore_app "$ENCRYPTION_KEY"
verify_thread "$RESTORE_URL" "$ACCESS_TOKEN" "$SAVED_THREAD_ID" "$THREAD_TITLE"
verify_file_content "$RESTORE_URL" "$ACCESS_TOKEN" "$SAVED_FILE_ID" "$TEST_FILE_SHA"
echo "Application operational after failed restore — original data fully accessible"

echo "Phase 7: Verify rejection of wrong signing-derived encryption key..."
WRONG_KEY=$(openssl rand -base64 32)
WRONG_SIGNING_SECRET=$(openssl rand -base64 48)
[ "$WRONG_KEY" != "$ENCRYPTION_KEY" ]
[ "$WRONG_SIGNING_SECRET" != "$SIGNING_SECRET" ]
recreate_restore_app "$WRONG_KEY" "$WRONG_SIGNING_SECRET"
[ "$(read_catalogue "$RESTORE_DB")" = "$SOURCE_CATALOGUE" ]
expect_decryption_failure
echo "Wrong encryption key rejected by AES-GCM"
recreate_restore_app "$ENCRYPTION_KEY"
verify_decrypted_provider "$RESTORE_URL"

# Change one byte of authenticated ciphertext in the isolated restored DB.
echo "Phase 8: Verify rejection of corrupted ciphertext..."
CORRUPTED_CATALOGUE=$(python3 -c '
import base64
import json
import sys

catalogue = json.load(sys.stdin)
matches = [entry for entry in catalogue if entry["connectionIndex"] == int(sys.argv[1])]
assert len(matches) == 1
value = matches[0]["credential"]
assert value.startswith("enc:")
data = bytearray(base64.b64decode(value[4:], validate=True))
assert len(data) > 28
data[-1] ^= 1
matches[0]["credential"] = "enc:" + base64.b64encode(data).decode("ascii")
print(json.dumps(catalogue, separators=(",", ":")))
' "$PROVIDER_INDEX" <<< "$SOURCE_CATALOGUE")

replace_catalogue() {
    local payload="$1" expected="$2" changed
    # psql quotes variables as SQL literals. Change only the expected fixture.
    changed=$(docker exec -i "$RESTORE_DB" psql -X -qAt -v ON_ERROR_STOP=1 \
        -v "payload=$payload" -v "expected=$expected" -U "$DB_USER" -d "$DB_NAME" <<'SQL'
WITH updated AS (
    UPDATE admin_config SET config_value = :'payload'
    WHERE config_key = 'llm.provider.catalogue' AND config_value = :'expected'
    RETURNING 1
)
SELECT count(*) FROM updated;
SQL
)
    [ "$changed" = "1" ]
    [ "$(read_catalogue "$RESTORE_DB")" = "$payload" ]
}

docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" stop nyravio
require_container_stopped "$RESTORE_APP" "restore application"
replace_catalogue "$CORRUPTED_CATALOGUE" "$SOURCE_CATALOGUE"
recreate_restore_app "$ENCRYPTION_KEY"
expect_decryption_failure
echo "Corrupted ciphertext rejected by AES-GCM"

docker compose -p "$RESTORE_PROJECT" --env-file "$TEST_ENV_DIR/restore.env" stop nyravio
require_container_stopped "$RESTORE_APP" "restore application"
replace_catalogue "$SOURCE_CATALOGUE" "$CORRUPTED_CATALOGUE"
recreate_restore_app "$ENCRYPTION_KEY"
verify_decrypted_provider "$RESTORE_URL"
verify_file_content "$RESTORE_URL" "$ACCESS_TOKEN" "$SAVED_FILE_ID" "$TEST_FILE_SHA"
echo "Original key and ciphertext restored; authenticated decryption and file access verified"

echo ""
echo "═══════════════════════════════════════════════"
echo " Backup & Recovery test: PASSED"
echo " Tables: $TABLE_COUNT → 0 → $RESTORED_TABLE_COUNT"
echo " Migrations: $SOURCE_MIGRATION_COUNT preserved"
echo " Data: thread $SAVED_THREAD_ID preserved"
echo " File: $SAVED_FILE_ID content verified"
echo " Credential decryption: verified"
echo " Wrong key and corrupted ciphertext rejection: verified"
echo " Negative restore (corrupt dump rollback): verified"
echo " Stale file cleanup (hidden files): verified"
echo " Backup checksum: ${BACKUP_SHA:0:16}..."
echo " Backup size: $BACKUP_SIZE bytes"
echo " Restore target: separate environment (port $RESTORE_PORT)"
echo "═══════════════════════════════════════════════"
