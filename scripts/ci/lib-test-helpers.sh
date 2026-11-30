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
# Shared test helper functions for Nyravio integration tests.
# Source this file from upgrade-test.sh, backup-test.sh, and smoke-test.sh.
#
# Provides reusable functions for API operations:
#   wait_for_ready, run_setup, api_login, create_thread, verify_thread,
#   upload_file, verify_file_content, check_migration_count,
#   check_migration_state, require_container_stopped, verify_container_image
#
# Conventions:
#   - All functions return 0 on success, 1 on failure.
#   - Results are communicated via global variables documented per function.
#   - Requires: curl, jq
#

# Isolate test environment from inherited shell variables.
#
# Docker Compose interpolation precedence: shell environment > .env file.
# Without explicit isolation, a caller's POSTGRES_PASSWORD, NYRAVIO_SIGNING_SECRET,
# or COMPOSE_FILE could silently override the test's --env-file values.
#
# This function:
# 1. Pins COMPOSE_FILE to the repository's compose.yaml (no override files).
# 2. Unsets all Compose-interpolated product variables so --env-file controls them.
# 3. Preserves infrastructure variables (PATH, HOME, DOCKER_*, CI, RUNNER_*, etc.).
# 4. Sets umask 077 for temp files containing secrets.
#
# Usage: isolate_test_environment REPO_ROOT
isolate_test_environment() {
    local repo_root="$1"
    export COMPOSE_FILE="$repo_root/compose.yaml"
    # NYRAVIO_IMAGE is intentionally preserved — it is a test parameter
    # (which candidate image to verify), not inherited configuration pollution.
    # Callers pass it explicitly: NYRAVIO_IMAGE=img docker compose ...
    unset NYRAVIO_PORT NYRAVIO_SIGNING_SECRET \
          NYRAVIO_ADMIN_ENCRYPTION_KEY NYRAVIO_SETUP_TOKEN \
          NYRAVIO_SETUP_NETWORKALLOWLIST NYRAVIO_MCP_MASTER_KEYS \
          NYRAVIO_MCP_OAUTH_CLIENT_ID NYRAVIO_MCP_OAUTH_REDIRECT_URI \
          POSTGRES_DB POSTGRES_USER POSTGRES_PASSWORD \
          JAVA_TOOL_OPTIONS COMPOSE_PROFILES 2>/dev/null || true
    umask 077
}

# Wait for application readiness probe.
# Usage: wait_for_ready BASE_URL [TIMEOUT_SECONDS]
wait_for_ready() {
    local base_url="$1"
    local timeout="${2:-60}"
    local interval=2
    local elapsed=0

    while [ "$elapsed" -lt "$timeout" ]; do
        if curl -sf "${base_url}/health/ready" > /dev/null 2>&1; then
            return 0
        fi
        sleep "$interval"
        elapsed=$((elapsed + interval))
    done
    echo "FAIL: API did not become ready within ${timeout}s at ${base_url}"
    return 1
}

# Run initial setup wizard.
# Usage: run_setup BASE_URL SETUP_TOKEN EMAIL PASSWORD DISPLAY_NAME
# Sets: SETUP_ACCESS_TOKEN, SETUP_CSRF_TOKEN
# shellcheck disable=SC2034  # globals consumed by sourcing scripts
SETUP_ACCESS_TOKEN=""
# shellcheck disable=SC2034
SETUP_CSRF_TOKEN=""
run_setup() {
    local base_url="$1" token="$2" email="$3" password="$4" display="$5"

    local resp http_code body
    resp=$(curl -sS -w '\n%{http_code}' \
        -H "Content-Type: application/json" \
        -H "X-Setup-Token: $token" \
        -d "{\"email\":\"$email\",\"displayName\":\"$display\",\"password\":\"$password\"}" \
        "${base_url}/api/setup")
    http_code=$(echo "$resp" | tail -1)
    body=$(echo "$resp" | sed '$d')

    if [ "$http_code" = "201" ]; then
        # shellcheck disable=SC2034
        SETUP_ACCESS_TOKEN=$(echo "$body" | jq -r '.accessToken')
        # shellcheck disable=SC2034
        SETUP_CSRF_TOKEN=$(echo "$body" | jq -r '.csrfToken // empty')
        return 0
    elif [ "$http_code" = "409" ]; then
        # Already set up — caller should login instead
        return 0
    else
        echo "FAIL: Setup returned HTTP $http_code"
        echo "  Response: $body"
        return 1
    fi
}

# Authenticate via login endpoint.
# Usage: api_login BASE_URL EMAIL PASSWORD
# Sets: ACCESS_TOKEN, CSRF_TOKEN
ACCESS_TOKEN=""
# shellcheck disable=SC2034  # consumed by sourcing scripts
CSRF_TOKEN=""
api_login() {
    local base_url="$1" email="$2" password="$3"

    local resp http_code body
    resp=$(curl -sS -w '\n%{http_code}' \
        -H "Content-Type: application/json" \
        -d "{\"email\":\"$email\",\"password\":\"$password\"}" \
        "${base_url}/api/auth/login")
    http_code=$(echo "$resp" | tail -1)
    body=$(echo "$resp" | sed '$d')

    if [ "$http_code" != "200" ]; then
        echo "FAIL: Login returned HTTP $http_code"
        return 1
    fi

    ACCESS_TOKEN=$(echo "$body" | jq -r '.accessToken')
    # shellcheck disable=SC2034
    CSRF_TOKEN=$(echo "$body" | jq -r '.csrfToken // empty')

    if [ -z "$ACCESS_TOKEN" ] || [ "$ACCESS_TOKEN" = "null" ]; then
        echo "FAIL: No access token in login response"
        return 1
    fi
    return 0
}

# Create a thread via API.
# Usage: create_thread BASE_URL ACCESS_TOKEN CSRF_TOKEN TITLE
# Sets: CREATED_THREAD_ID
CREATED_THREAD_ID=""
create_thread() {
    local base_url="$1" token="$2" csrf="$3" title="$4"

    local resp http_code body
    resp=$(curl -sS -w '\n%{http_code}' \
        -H "Content-Type: application/json" \
        -H "Authorization: Bearer $token" \
        -H "X-CSRF-Token: $csrf" \
        -d "{\"title\":\"$title\"}" \
        "${base_url}/api/threads")
    http_code=$(echo "$resp" | tail -1)
    body=$(echo "$resp" | sed '$d')

    if [ "$http_code" != "201" ]; then
        echo "FAIL: Thread creation returned HTTP $http_code"
        echo "  Response: $body"
        return 1
    fi

    CREATED_THREAD_ID=$(echo "$body" | jq -r '.id')
    if [ -z "$CREATED_THREAD_ID" ] || [ "$CREATED_THREAD_ID" = "null" ]; then
        echo "FAIL: No thread ID in creation response"
        return 1
    fi
    return 0
}

# Verify a thread exists with expected title.
# Usage: verify_thread BASE_URL ACCESS_TOKEN THREAD_ID EXPECTED_TITLE
verify_thread() {
    local base_url="$1" token="$2" thread_id="$3" expected_title="$4"

    local body
    body=$(curl -sS -H "Authorization: Bearer $token" "${base_url}/api/threads")

    if echo "$body" | jq -e ".content[] | select(.id == \"$thread_id\" and .title == \"$expected_title\")" > /dev/null 2>&1; then
        return 0
    else
        echo "FAIL: Thread $thread_id with title '$expected_title' not found in listing"
        return 1
    fi
}

# Upload a file via API.
# Usage: upload_file BASE_URL ACCESS_TOKEN CSRF_TOKEN FILE_PATH
# Sets: UPLOADED_FILE_ID
# shellcheck disable=SC2034
UPLOADED_FILE_ID=""
upload_file() {
    local base_url="$1" token="$2" csrf="$3" filepath="$4"

    local resp http_code body
    resp=$(curl -sS -w '\n%{http_code}' \
        -H "Authorization: Bearer $token" \
        -H "X-CSRF-Token: $csrf" \
        -F "file=@$filepath" \
        "${base_url}/api/files")
    http_code=$(echo "$resp" | tail -1)
    body=$(echo "$resp" | sed '$d')

    if [ "$http_code" != "201" ]; then
        echo "FAIL: File upload returned HTTP $http_code"
        echo "  Response: $body"
        return 1
    fi

    # shellcheck disable=SC2034
    UPLOADED_FILE_ID=$(echo "$body" | jq -r '.id')
    if [ -z "$UPLOADED_FILE_ID" ] || [ "$UPLOADED_FILE_ID" = "null" ]; then
        echo "FAIL: No file ID in upload response"
        return 1
    fi
    return 0
}

# Verify file content matches expected SHA-256 checksum.
# Usage: verify_file_content BASE_URL ACCESS_TOKEN FILE_ID EXPECTED_SHA256
verify_file_content() {
    local base_url="$1" token="$2" file_id="$3" expected_sha="$4"
    local tmpfile
    tmpfile=$(mktemp)

    local http_code
    http_code=$(curl -sS -w '%{http_code}' -o "$tmpfile" \
        -H "Authorization: Bearer $token" \
        "${base_url}/api/files/${file_id}/content")

    if [ "$http_code" != "200" ]; then
        echo "FAIL: File download returned HTTP $http_code"
        rm -f "$tmpfile"
        return 1
    fi

    local actual_sha
    actual_sha=$(sha256sum "$tmpfile" | awk '{print $1}')
    rm -f "$tmpfile"

    if [ "$actual_sha" != "$expected_sha" ]; then
        echo "FAIL: File $file_id content checksum mismatch"
        echo "  Expected: $expected_sha"
        echo "  Actual:   $actual_sha"
        return 1
    fi
    return 0
}

# Check Flyway migration count.
# Usage: check_migration_count DB_CONTAINER DB_USER DB_NAME
# Sets: MIGRATION_COUNT
# shellcheck disable=SC2034
MIGRATION_COUNT=""
check_migration_count() {
    local container="$1" user="$2" db="$3"

    # shellcheck disable=SC2034
    MIGRATION_COUNT=$(docker exec "$container" psql -U "$user" -d "$db" -tAc \
        "SELECT count(*) FROM flyway_schema_history WHERE success = true;")

    if [ -z "$MIGRATION_COUNT" ] || [ "$MIGRATION_COUNT" = "0" ]; then
        echo "FAIL: No successful Flyway migrations found"
        return 1
    fi
    return 0
}

# Check Flyway migration state (versions, checksums, success).
# Returns full migration history as JSON for comparison between upgrade phases.
# Usage: check_migration_state DB_CONTAINER DB_USER DB_NAME
# Sets: MIGRATION_STATE (JSON array of migration records)
# shellcheck disable=SC2034
MIGRATION_STATE=""
check_migration_state() {
    local container="$1" user="$2" db="$3"

    # shellcheck disable=SC2034
    MIGRATION_STATE=$(docker exec "$container" psql -U "$user" -d "$db" -tAc \
        "SELECT json_agg(json_build_object(
            'version', version,
            'type', type,
            'script', script,
            'checksum', checksum,
            'success', success
        ) ORDER BY installed_rank)
        FROM flyway_schema_history;")

    if [ -z "$MIGRATION_STATE" ] || [ "$MIGRATION_STATE" = "null" ]; then
        echo "FAIL: Could not retrieve Flyway migration state"
        return 1
    fi

    # Verify no failed migrations
    local failed
    failed=$(echo "$MIGRATION_STATE" | jq '[.[] | select(.success == false)] | length')
    if [ "$failed" -gt 0 ]; then
        echo "FAIL: $failed failed migration(s) found"
        echo "  Failed:"
        echo "$MIGRATION_STATE" | jq -r '.[] | select(.success == false) | "    \(.version) \(.script)"'
        return 1
    fi
    return 0
}

# Require container is in "exited" state. Failure on any other state or error.
# Usage: require_container_stopped CONTAINER_ID LABEL
require_container_stopped() {
    local container_id="$1" label="${2:-container}"

    if [ -z "$container_id" ]; then
        echo "FAIL: No container ID provided for $label"
        return 1
    fi

    local state
    state=$(docker inspect "$container_id" --format '{{.State.Status}}') || {
        echo "FAIL: docker inspect failed for $label (container: $container_id)"
        return 1
    }

    if [ "$state" != "exited" ]; then
        echo "FAIL: Expected $label state 'exited', got '$state'"
        return 1
    fi

    return 0
}

# Verify running container uses expected image.
# Usage: verify_container_image EXPECTED_ID COMPOSE_PROJECT ENV_FILE SERVICE
verify_container_image() {
    local expected_id="$1" project="$2" env_file="$3" service="$4"

    local container_id
    container_id=$(docker compose -p "$project" --env-file "$env_file" ps -q "$service" 2>/dev/null)
    if [ -z "$container_id" ]; then
        echo "FAIL: No running container for service $service in project $project"
        return 1
    fi

    local actual_id
    actual_id=$(docker inspect "$container_id" --format '{{.Image}}')
    if [ -z "$actual_id" ]; then
        echo "FAIL: Could not determine image ID for container $container_id"
        return 1
    fi

    if [ "$actual_id" != "$expected_id" ]; then
        echo "FAIL: Image identity mismatch for $service"
        echo "  Expected: $expected_id"
        echo "  Actual:   $actual_id"
        return 1
    fi
    return 0
}
