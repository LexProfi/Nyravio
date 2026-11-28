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

# Classify registry tag status via OCI Distribution API (HTTP status codes).
#
# Usage: check_tag_via_api <image-ref>
#   image-ref format: ghcr.io/owner/repo:tag
#
# Returns one of:
#   EXISTS           — manifest exists (HTTP 200)
#   NOT_FOUND        — confirmed absent (HTTP 404)
#   AUTH_FAILURE      — authentication or authorization failed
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
    local token curl_exit=0
    token=$(curl -sS -u "${GH_ACTOR}:${GH_TOKEN}" \
        "https://${host}/token?scope=repository:${image_path}:pull&service=${host}" \
        2>/dev/null | jq -r '.token // empty' 2>/dev/null) || curl_exit=$?

    if [ "$curl_exit" -ne 0 ]; then
        echo "UNKNOWN:token_exchange_curl_exit_${curl_exit}"
        return
    fi

    if [ -z "$token" ]; then
        echo "AUTH_FAILURE"
        return
    fi

    # Query manifest via OCI Distribution API
    local http_code
    curl_exit=0
    http_code=$(curl -sS -o /dev/null -w '%{http_code}' \
        -H "Authorization: Bearer $token" \
        -H "Accept: application/vnd.oci.image.manifest.v2+json,application/vnd.oci.image.index.v1+json,application/vnd.docker.distribution.manifest.v2+json" \
        "https://${host}/v2/${image_path}/manifests/${tag}" 2>/dev/null) || curl_exit=$?

    if [ "$curl_exit" -ne 0 ]; then
        echo "UNKNOWN:manifest_curl_exit_${curl_exit}"
        return
    fi

    case "$http_code" in
        200)     echo "EXISTS" ;;
        401|403) echo "AUTH_FAILURE" ;;
        404)     echo "NOT_FOUND" ;;
        *)       echo "UNKNOWN:http_${http_code}" ;;
    esac
}
