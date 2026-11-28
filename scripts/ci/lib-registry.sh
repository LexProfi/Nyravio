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

    # Validate required credentials before any network call
    if [ -z "${GH_ACTOR:-}" ] || [ -z "${GH_TOKEN:-}" ]; then
        echo "UNKNOWN:missing_credentials"
        return
    fi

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
        -H "Accept: application/vnd.oci.image.manifest.v1+json,application/vnd.oci.image.index.v1+json,application/vnd.docker.distribution.manifest.v2+json,application/vnd.docker.distribution.manifest.list.v2+json" \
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
                application/vnd.docker.distribution.manifest.v2+json)
                    # Single-platform manifest: require config descriptor
                    if jq -e '.config.mediaType and (.layers | type == "array")' \
                        < "$body_tmpfile" > /dev/null 2>&1; then
                        valid_body=true
                    fi
                    ;;
                application/vnd.oci.image.index.v1+json|\
                application/vnd.docker.distribution.manifest.list.v2+json)
                    # Multi-platform index: require manifests array
                    if jq -e '(.manifests | type == "array") and (.manifests | length > 0)' \
                        < "$body_tmpfile" > /dev/null 2>&1; then
                        valid_body=true
                    fi
                    ;;
                "")
                    # No mediaType — accept if schemaVersion is 2 AND has config descriptor
                    if [ "$schema_ver" = "2" ]; then
                        if jq -e '.config.mediaType and (.layers | type == "array")' \
                            < "$body_tmpfile" > /dev/null 2>&1; then
                            valid_body=true
                        fi
                    fi
                    ;;
            esac

            # Validate Docker-Content-Digest header format: sha256:<64 hex>
            local digest_value=""
            digest_value=$(grep -i "^Docker-Content-Digest:" "$headers_tmpfile" 2>/dev/null \
                | head -1 | sed 's/^[^:]*: *//;s/[[:space:]]*$//') || true

            local valid_digest=false
            if [[ "$digest_value" =~ ^sha256:[0-9a-f]{64}$ ]]; then
                valid_digest=true
            fi

            # FIX-02: Manifest bytes verification — compute digest from body,
            # compare against Docker-Content-Digest header. A compromised or
            # misbehaving registry could serve a valid manifest with a forged
            # digest header; recomputing closes this trust boundary gap.
            local computed_digest="" digest_match=false
            if [ "$valid_digest" = "true" ] && [ -s "$body_tmpfile" ]; then
                computed_digest="sha256:$(sha256sum < "$body_tmpfile" | awk '{print $1}')"
                if [ "$computed_digest" = "$digest_value" ]; then
                    digest_match=true
                fi
            fi

            rm -f "$body_tmpfile" "$headers_tmpfile"

            if [ "$valid_body" = "true" ] && [ "$digest_match" = "true" ]; then
                # FR-10: Return verified digest so callers don't re-query via mutable tag
                echo "EXISTS:${computed_digest}"
            elif [ "$valid_body" = "true" ] && [ -z "$digest_value" ]; then
                echo "UNKNOWN:missing_digest_header"
            elif [ "$valid_body" = "true" ] && [ "$valid_digest" = "false" ]; then
                echo "UNKNOWN:invalid_digest_format"
            elif [ "$valid_body" = "true" ] && [ "$digest_match" = "false" ]; then
                echo "UNKNOWN:digest_mismatch"
            else
                echo "UNKNOWN:invalid_manifest_body"
            fi
            ;;
        401|403)
            rm -f "$body_tmpfile" "$headers_tmpfile"
            echo "AUTH_FAILURE"
            ;;
        404)
            # Validate 404 is a genuine OCI errors response.
            # Scan ALL error codes in the errors array (not just the first).
            # Only MANIFEST_UNKNOWN and NAME_UNKNOWN confirm resource absence.
            # Any auth-related code anywhere in the array → AUTH_FAILURE.
            # Mixed or unknown codes → UNKNOWN (fail-closed).
            local all_codes
            all_codes=$(jq -re '
                if (.errors | type) == "array" and (.errors | length) > 0
                then [.errors[].code] | join(",")
                else empty end' < "$body_tmpfile" 2>/dev/null) || true
            rm -f "$body_tmpfile" "$headers_tmpfile"

            if [ -z "$all_codes" ]; then
                # No valid OCI error codes — cannot confirm absence
                echo "UNKNOWN:non_oci_404"
                return
            fi

            # Check for auth-related codes anywhere in the array (takes priority)
            local has_auth=false has_absence=false has_unknown=false
            IFS=',' read -ra CODE_ARRAY <<< "$all_codes"
            for code in "${CODE_ARRAY[@]}"; do
                case "$code" in
                    DENIED|UNAUTHORIZED)
                        has_auth=true
                        ;;
                    MANIFEST_UNKNOWN|NAME_UNKNOWN)
                        has_absence=true
                        ;;
                    *)
                        has_unknown=true
                        ;;
                esac
            done

            # Auth failure takes priority over everything
            if [ "$has_auth" = "true" ]; then
                echo "AUTH_FAILURE"
            elif [ "$has_unknown" = "true" ]; then
                # Unknown codes present — cannot confirm absence
                echo "UNKNOWN:oci_error_mixed"
            elif [ "$has_absence" = "true" ]; then
                echo "NOT_FOUND"
            else
                echo "UNKNOWN:non_oci_404"
            fi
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
