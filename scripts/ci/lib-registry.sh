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
# Shared OCI registry operations for release workflows.
#
# Source this file. Requires environment variables:
#   GH_ACTOR  — GitHub actor (username) for GHCR authentication
#   GH_TOKEN  — GitHub token with packages:read scope
#
# Functions:
#   check_tag_via_api  — classify registry tag status via OCI Distribution API
#

# Connection and response timeout for registry operations (seconds).
_REGISTRY_CONNECT_TIMEOUT=10
_REGISTRY_MAX_TIME=30

# Classify registry tag status via OCI Distribution API (HTTP status codes).
#
# Usage: check_tag_via_api <image-ref>
#   image-ref format: ghcr.io/owner/repo:tag
#
# Returns one of:
#   EXISTS           — manifest exists (HTTP 200, valid manifest body)
#   NOT_FOUND        — confirmed absent (HTTP 404, OCI error body validated)
#   AUTH_FAILURE     — authentication or authorization failed
#   UNKNOWN:<detail> — any other state (fail-closed)
#
# Requires: GH_ACTOR, GH_TOKEN environment variables.
# Does NOT use || true on critical paths — curl failures propagate
# as UNKNOWN states rather than being silently suppressed.
check_tag_via_api() {
    local image_ref="$1"
    local host="${image_ref%%/*}"
    local image_path="${image_ref#*/}"
    local tag="${image_path##*:}"
    image_path="${image_path%:*}"

    # GHCR token exchange (OCI Distribution Spec auth)
    # Capture both response body and HTTP status code.
    local token_http_code curl_exit=0
    local token_tmpfile
    token_tmpfile=$(mktemp)

    token_http_code=$(curl -sS -w '%{http_code}' -o "$token_tmpfile" \
        --connect-timeout "$_REGISTRY_CONNECT_TIMEOUT" \
        --max-time "$_REGISTRY_MAX_TIME" \
        -u "${GH_ACTOR}:${GH_TOKEN}" \
        "https://${host}/token?scope=repository:${image_path}:pull&service=${host}" \
        2>/dev/null) || curl_exit=$?

    if [ "$curl_exit" -ne 0 ]; then
        rm -f "$token_tmpfile"
        echo "UNKNOWN:token_exchange_curl_exit_${curl_exit}"
        return
    fi

    # Validate token exchange HTTP status
    if [ "$token_http_code" != "200" ]; then
        rm -f "$token_tmpfile"
        echo "AUTH_FAILURE"
        return
    fi

    # Extract and validate token from JSON response
    local token
    token=$(jq -r '.token // empty' < "$token_tmpfile" 2>/dev/null)
    rm -f "$token_tmpfile"

    if [ -z "$token" ]; then
        echo "AUTH_FAILURE"
        return
    fi

    # Query manifest via OCI Distribution API
    # Capture response body for validation (not discarded).
    local body_tmpfile http_code
    body_tmpfile=$(mktemp)
    curl_exit=0
    http_code=$(curl -sS -w '%{http_code}' -o "$body_tmpfile" \
        --connect-timeout "$_REGISTRY_CONNECT_TIMEOUT" \
        --max-time "$_REGISTRY_MAX_TIME" \
        -H "Authorization: Bearer $token" \
        -H "Accept: application/vnd.oci.image.manifest.v2+json,application/vnd.oci.image.index.v1+json,application/vnd.docker.distribution.manifest.v2+json" \
        "https://${host}/v2/${image_path}/manifests/${tag}" 2>/dev/null) || curl_exit=$?

    if [ "$curl_exit" -ne 0 ]; then
        rm -f "$body_tmpfile"
        echo "UNKNOWN:manifest_curl_exit_${curl_exit}"
        return
    fi

    case "$http_code" in
        200)
            # Validate response body is valid manifest JSON (has mediaType or schemaVersion)
            if jq -e '.mediaType // .schemaVersion // empty' < "$body_tmpfile" > /dev/null 2>&1; then
                rm -f "$body_tmpfile"
                echo "EXISTS"
            else
                rm -f "$body_tmpfile"
                echo "UNKNOWN:invalid_manifest_body"
            fi
            ;;
        401|403)
            rm -f "$body_tmpfile"
            echo "AUTH_FAILURE"
            ;;
        404)
            # Validate 404 is a genuine OCI errors response (not a proxy/CDN page)
            local is_oci_error
            is_oci_error=$(jq -e '.errors // empty' < "$body_tmpfile" 2>/dev/null) || true
            rm -f "$body_tmpfile"
            if [ -n "$is_oci_error" ]; then
                echo "NOT_FOUND"
            else
                # 404 without OCI error body — could be wrong endpoint
                echo "UNKNOWN:non_oci_404"
            fi
            ;;
        *)
            rm -f "$body_tmpfile"
            echo "UNKNOWN:http_${http_code}"
            ;;
    esac
}
