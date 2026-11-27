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
#   wait_for_ready, run_setup, api_login, create_thread, verify_thread
#
# Conventions:
#   - All functions return 0 on success, 1 on failure.
#   - Results are communicated via global variables documented per function.
#   - Requires: curl, jq
#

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
