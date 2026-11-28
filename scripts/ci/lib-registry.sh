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
    # Verify .token is a non-empty string (not number, bool, null, or absent)
    local token
    token=$(jq -re 'if (.token | type) == "string" and (.token | length) > 0
                     then .token else empty end' < "$token_tmpfile" 2>/dev/null) || true
    rm -f "$token_tmpfile"

    if [ -z "$token" ]; then
        echo "AUTH_FAILURE"
        return
    fi

    # Query manifest via OCI Distribution API
    # Capture response body AND headers for validation.
    local body_tmpfile headers_tmpfile http_code
    body_tmpfile=$(mktemp)
    headers_tmpfile=$(mktemp)
    curl_exit=0
    http_code=$(curl -sS -w '%{http_code}' -o "$body_tmpfile" \
        -D "$headers_tmpfile" \
        --connect-timeout "$_REGISTRY_CONNECT_TIMEOUT" \
        --max-time "$_REGISTRY_MAX_TIME" \
        -H "Authorization: Bearer $token" \
        -H "Accept: application/vnd.oci.image.manifest.v2+json,application/vnd.oci.image.index.v1+json,application/vnd.docker.distribution.manifest.v2+json" \
        "https://${host}/v2/${image_path}/manifests/${tag}" 2>/dev/null) || curl_exit=$?

    if [ "$curl_exit" -ne 0 ]; then
        rm -f "$body_tmpfile" "$headers_tmpfile"
        echo "UNKNOWN:manifest_curl_exit_${curl_exit}"
        return
    fi

    case "$http_code" in
        200)
            # Validate manifest body has a recognized OCI/Docker media type
            local media_type schema_ver
            media_type=$(jq -r '.mediaType // empty' < "$body_tmpfile" 2>/dev/null)
            schema_ver=$(jq -r '.schemaVersion // empty' < "$body_tmpfile" 2>/dev/null)

            local valid_body=false
            case "$media_type" in
                application/vnd.oci.image.manifest.v1+json|\
                application/vnd.oci.image.index.v1+json|\
                application/vnd.docker.distribution.manifest.v2+json|\
                application/vnd.docker.distribution.manifest.list.v2+json)
                    valid_body=true
                    ;;
                "")
                    # No mediaType — accept only if schemaVersion is exactly 2
                    if [ "$schema_ver" = "2" ]; then
                        valid_body=true
                    fi
                    ;;
            esac

            # Verify Docker-Content-Digest header is present
            local has_digest=false
            if grep -qi "^Docker-Content-Digest:" "$headers_tmpfile" 2>/dev/null; then
                has_digest=true
            fi

            rm -f "$body_tmpfile" "$headers_tmpfile"
            if [ "$valid_body" = "true" ] && [ "$has_digest" = "true" ]; then
                echo "EXISTS"
            elif [ "$valid_body" = "true" ]; then
                echo "UNKNOWN:missing_digest_header"
            else
                echo "UNKNOWN:invalid_manifest_body"
            fi
            ;;
        401|403)
            rm -f "$body_tmpfile" "$headers_tmpfile"
            echo "AUTH_FAILURE"
            ;;
        404)
            # Validate 404 is a genuine OCI errors response with specific error codes.
            # Only MANIFEST_UNKNOWN and NAME_UNKNOWN confirm resource absence.
            local error_code
            error_code=$(jq -re '
                if (.errors | type) == "array" and (.errors | length) > 0
                then .errors[0].code
                else empty end' < "$body_tmpfile" 2>/dev/null) || true
            rm -f "$body_tmpfile" "$headers_tmpfile"

            case "$error_code" in
                MANIFEST_UNKNOWN|NAME_UNKNOWN)
                    echo "NOT_FOUND"
                    ;;
                DENIED|UNAUTHORIZED)
                    echo "AUTH_FAILURE"
                    ;;
                "")
                    # No valid OCI error code — cannot confirm absence
                    echo "UNKNOWN:non_oci_404"
                    ;;
                *)
                    echo "UNKNOWN:oci_error_${error_code}"
                    ;;
            esac
            ;;
        429)
            rm -f "$body_tmpfile" "$headers_tmpfile"
            echo "UNKNOWN:http_429"
            ;;
        *)
            rm -f "$body_tmpfile" "$headers_tmpfile"
            echo "UNKNOWN:http_${http_code}"
            ;;
    esac
}
