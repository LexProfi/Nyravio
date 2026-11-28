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
# Shared release orchestration functions for release workflows.
#
# Source this file. Functions are designed for testability — each takes
# explicit inputs and produces deterministic outputs without side effects.
#
# Functions:
#   compare_semver                 — compare two semver versions
#   check_downgrade_guard          — block promotion if candidate < current latest
#   classify_attestation_state     — classify attestation verification result
#   classify_github_release_state  — classify GitHub Release API response
#   verify_draft_assets            — verify existing draft assets match expected
#   validate_release_manifest_fields — validate manifest field formats
#

# ── compare_semver ──
#
# Compare two semantic versions. Returns the relationship of A to B.
#
# Usage: compare_semver VERSION_A VERSION_B
# Output (stdout): GT, LT, EQ, or INVALID
#
# Rules:
#   - Both must match semver format: MAJOR.MINOR.PATCH[-prerelease]
#   - Numeric identifiers compared numerically, not lexicographically
#   - A release version (no prerelease) has higher precedence than a
#     prerelease of the same version: 1.0.0 > 1.0.0-rc.1
#   - Prerelease identifiers compared left-to-right; numeric < alpha;
#     shorter set is less if all prior are equal
#   - Leading zeros in numeric components → INVALID
#   - Build metadata (+...) → INVALID (stripped before comparison in semver,
#     but we reject to avoid confusion)
#
compare_semver() {
    local a="$1" b="$2"

    # Validate both versions
    if ! _semver_valid "$a" || ! _semver_valid "$b"; then
        echo "INVALID"
        return
    fi

    # Extract core version parts
    local a_major a_minor a_patch a_pre
    local b_major b_minor b_patch b_pre
    _semver_parse "$a"
    a_major=$_sv_major; a_minor=$_sv_minor; a_patch=$_sv_patch; a_pre=$_sv_pre
    _semver_parse "$b"
    b_major=$_sv_major; b_minor=$_sv_minor; b_patch=$_sv_patch; b_pre=$_sv_pre

    # Compare major.minor.patch numerically
    if [ "$a_major" -gt "$b_major" ]; then echo "GT"; return; fi
    if [ "$a_major" -lt "$b_major" ]; then echo "LT"; return; fi
    if [ "$a_minor" -gt "$b_minor" ]; then echo "GT"; return; fi
    if [ "$a_minor" -lt "$b_minor" ]; then echo "LT"; return; fi
    if [ "$a_patch" -gt "$b_patch" ]; then echo "GT"; return; fi
    if [ "$a_patch" -lt "$b_patch" ]; then echo "LT"; return; fi

    # Same core version — compare prerelease
    # No prerelease > prerelease (release has higher precedence)
    if [ -z "$a_pre" ] && [ -z "$b_pre" ]; then echo "EQ"; return; fi
    if [ -z "$a_pre" ] && [ -n "$b_pre" ]; then echo "GT"; return; fi
    if [ -n "$a_pre" ] && [ -z "$b_pre" ]; then echo "LT"; return; fi

    # Both have prerelease — compare dot-separated identifiers
    _semver_compare_pre "$a_pre" "$b_pre"
}

# Internal: validate semver format
_semver_valid() {
    local v="$1"
    # Must not be empty
    [ -n "$v" ] || return 1
    # Must not contain build metadata
    [[ "$v" != *+* ]] || return 1
    # Must not start with 'v'
    [[ "$v" != v* ]] || return 1
    # Must match MAJOR.MINOR.PATCH with optional -prerelease
    # No leading zeros in numeric fields
    [[ "$v" =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-[0-9A-Za-z-]+(\.[0-9A-Za-z-]+)*)?$ ]] || return 1
    # Validate prerelease identifiers: no leading zeros on numeric identifiers
    local pre="${v#*-}"
    if [ "$pre" != "$v" ]; then
        # Has prerelease
        local IFS='.'
        # shellcheck disable=SC2086
        set -- $pre
        local id
        for id in "$@"; do
            # Numeric identifier with leading zero
            if [[ "$id" =~ ^[0-9]+$ ]] && [[ "$id" =~ ^0[0-9] ]]; then
                return 1
            fi
        done
    fi
    return 0
}

# Internal: parse semver into _sv_major, _sv_minor, _sv_patch, _sv_pre
_sv_major=0; _sv_minor=0; _sv_patch=0; _sv_pre=""
_semver_parse() {
    local v="$1"
    local core="${v%%-*}"
    if [ "$core" = "$v" ]; then
        _sv_pre=""
    else
        _sv_pre="${v#*-}"
    fi
    _sv_major="${core%%.*}"
    local rest="${core#*.}"
    _sv_minor="${rest%%.*}"
    _sv_patch="${rest#*.}"
}

# Internal: compare prerelease identifiers
_semver_compare_pre() {
    local a_pre="$1" b_pre="$2"

    local a_ids b_ids
    IFS='.' read -ra a_ids <<< "$a_pre"
    IFS='.' read -ra b_ids <<< "$b_pre"

    local len=${#a_ids[@]}
    [ ${#b_ids[@]} -gt "$len" ] && len=${#b_ids[@]}

    local i
    for (( i=0; i<len; i++ )); do
        local a_id="${a_ids[$i]:-}"
        local b_id="${b_ids[$i]:-}"

        # Fewer identifiers → lower precedence
        if [ -z "$a_id" ] && [ -n "$b_id" ]; then echo "LT"; return; fi
        if [ -n "$a_id" ] && [ -z "$b_id" ]; then echo "GT"; return; fi

        # Both numeric → compare numerically
        if [[ "$a_id" =~ ^[0-9]+$ ]] && [[ "$b_id" =~ ^[0-9]+$ ]]; then
            if [ "$a_id" -gt "$b_id" ]; then echo "GT"; return; fi
            if [ "$a_id" -lt "$b_id" ]; then echo "LT"; return; fi
            continue
        fi

        # Numeric < alpha
        if [[ "$a_id" =~ ^[0-9]+$ ]] && ! [[ "$b_id" =~ ^[0-9]+$ ]]; then echo "LT"; return; fi
        if ! [[ "$a_id" =~ ^[0-9]+$ ]] && [[ "$b_id" =~ ^[0-9]+$ ]]; then echo "GT"; return; fi

        # Both alpha — compare lexicographically
        if [[ "$a_id" > "$b_id" ]]; then echo "GT"; return; fi
        if [[ "$a_id" < "$b_id" ]]; then echo "LT"; return; fi
    done

    echo "EQ"
}

# ── check_downgrade_guard ──
#
# Determine whether promoting a candidate version to 'latest' would be a
# downgrade. Queries the registry for the current latest version label.
#
# Usage: check_downgrade_guard CANDIDATE_VERSION REGISTRY IMAGE_NAME
# Requires: crane in PATH, authenticated to registry
#
# Output (stdout): ALLOW, BLOCK_DOWNGRADE, NO_CURRENT_LATEST, INVALID_CANDIDATE,
#                  MALFORMED_LATEST, REGISTRY_ERROR
#
# BLOCK_DOWNGRADE is emitted when the candidate version is strictly less than
# the current latest. If the current latest tag carries a prerelease or
# malformed version, MALFORMED_LATEST is returned (fail-closed).
#
check_downgrade_guard() {
    local candidate="$1" registry="$2" image_name="$3"

    # Validate candidate version
    if ! _semver_valid "$candidate"; then
        echo "INVALID_CANDIDATE"
        return
    fi

    # Query current latest version label
    local latest_version crane_exit=0
    latest_version=$(crane config "${registry}/${image_name}:latest" 2>/dev/null \
        | jq -r '.config.Labels["org.opencontainers.image.version"] // empty' 2>/dev/null) || crane_exit=$?

    if [ "$crane_exit" -ne 0 ] || [ -z "$latest_version" ]; then
        # Distinguish "no latest tag" from "crane error"
        # Try to check if the tag exists at all
        local digest_check
        digest_check=$(crane digest "${registry}/${image_name}:latest" 2>/dev/null) || true
        if [ -z "$digest_check" ]; then
            echo "NO_CURRENT_LATEST"
            return
        fi
        # Tag exists but no version label — fail-closed
        echo "MALFORMED_LATEST"
        return
    fi

    # Reject prerelease on latest (should not happen, but fail-closed)
    if [[ "$latest_version" == *-* ]]; then
        echo "MALFORMED_LATEST"
        return
    fi

    # Validate the current latest version
    if ! _semver_valid "$latest_version"; then
        echo "MALFORMED_LATEST"
        return
    fi

    # Compare
    local cmp
    cmp=$(compare_semver "$candidate" "$latest_version")
    case "$cmp" in
        GT|EQ) echo "ALLOW" ;;
        LT)    echo "BLOCK_DOWNGRADE" ;;
        *)     echo "MALFORMED_LATEST" ;;
    esac
}

# ── classify_attestation_state ──
#
# Classify the result of `gh attestation verify` for a given image reference.
# Runs the command and interprets exit code + output.
#
# Usage: classify_attestation_state IMAGE_DIGEST_REF REPO
#   IMAGE_DIGEST_REF: oci://ghcr.io/owner/repo@sha256:abc...
#   REPO: owner/repo
#
# Requires: gh CLI authenticated with attestations:read scope
#
# Output (stdout): VALID, ABSENT, ERROR
#
# VALID   — attestation exists and verifies
# ABSENT  — no attestation found (clean exit, empty result, or specific error)
# ERROR   — verification command failed for a non-absence reason
#
classify_attestation_state() {
    local image_ref="$1" repo="$2"
    local output exit_code=0

    output=$(gh attestation verify "$image_ref" \
        --repo "$repo" 2>&1) || exit_code=$?

    if [ "$exit_code" -eq 0 ]; then
        echo "VALID"
        return
    fi

    # Distinguish "no attestation" from "real error"
    # gh attestation verify exits non-zero for both cases.
    # "no attestations found" or "could not find" indicates absence.
    if echo "$output" | grep -qi "no attestation\|could not find\|not found\|no matching"; then
        echo "ABSENT"
        return
    fi

    echo "ERROR"
}

# ── classify_github_release_state ──
#
# Classify the state of a GitHub Release for a given tag.
# Uses the GitHub API directly (not grep on stderr text).
#
# Usage: classify_github_release_state REPO TAG_NAME EXPECTED_SHA
#   REPO: owner/repo
#   TAG_NAME: v1.2.3 (with 'v' prefix)
#   EXPECTED_SHA: full commit SHA to compare against
#
# Requires: GH_TOKEN environment variable
#
# Output (stdout): one of:
#   NOT_FOUND              — release does not exist (confirmed 404)
#   DRAFT_SAME_SHA         — draft release targeting expected SHA
#   DRAFT_DIFFERENT_SHA    — draft release targeting different SHA
#   PUBLISHED_SAME_SHA     — published release targeting expected SHA
#   PUBLISHED_DIFFERENT_SHA — published release targeting different SHA
#   API_ERROR              — API call failed for non-404 reason
#
classify_github_release_state() {
    local repo="$1" tag="$2" expected_sha="$3"
    local body

    # Use gh api with explicit error handling — NOT grep on stderr
    # --silent suppresses gh's own error messages; we capture the HTTP status
    body=$(gh api "repos/${repo}/releases/tags/${tag}" 2>/dev/null) && local api_ok=true || local api_ok=false

    if [ "$api_ok" = "false" ]; then
        # Determine if this is a 404 or a real API error.
        # gh api returns non-zero for HTTP 4xx/5xx. Use --include to get status.
        local status_response
        status_response=$(gh api "repos/${repo}/releases/tags/${tag}" \
            --include 2>&1 | head -1) || true

        if echo "$status_response" | grep -q "404\|Not Found"; then
            echo "NOT_FOUND"
            return
        fi

        echo "API_ERROR"
        return
    fi

    # API succeeded — parse the response
    local is_draft target_sha
    is_draft=$(echo "$body" | jq -r '.draft // false')
    target_sha=$(echo "$body" | jq -r '.target_commitish // empty')

    if [ "$is_draft" = "true" ]; then
        if [ "$target_sha" = "$expected_sha" ]; then
            echo "DRAFT_SAME_SHA"
        else
            echo "DRAFT_DIFFERENT_SHA"
        fi
    else
        if [ "$target_sha" = "$expected_sha" ]; then
            echo "PUBLISHED_SAME_SHA"
        else
            echo "PUBLISHED_DIFFERENT_SHA"
        fi
    fi
}

# ── verify_draft_assets ──
#
# Verify that existing draft release assets match expected checksums.
# Downloads assets to a temporary directory and validates.
#
# Usage: verify_draft_assets TAG_NAME LOCAL_ASSETS_DIR
#   TAG_NAME: v1.2.3
#   LOCAL_ASSETS_DIR: directory containing expected assets with SHA256SUMS
#
# Requires: gh CLI, sha256sum
#
# Output (stdout): MATCH, CONFLICT, MISSING, DOWNLOAD_ERROR
#
# MATCH     — all assets present with matching checksums
# CONFLICT  — assets present but checksums differ
# MISSING   — some expected assets are absent from draft
# DOWNLOAD_ERROR — failed to download draft assets
#
verify_draft_assets() {
    local tag="$1" local_dir="$2"
    local tmp_dir
    tmp_dir=$(mktemp -d)

    # Download existing draft assets
    if ! gh release download "$tag" --dir "$tmp_dir" > /dev/null 2>&1; then
        rm -rf "$tmp_dir"
        echo "DOWNLOAD_ERROR"
        return
    fi

    # Check required files exist
    local required_files="backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json SHA256SUMS release-manifest.json"
    local f
    for f in $required_files; do
        if [ ! -f "$tmp_dir/$f" ]; then
            rm -rf "$tmp_dir"
            echo "MISSING"
            return
        fi
    done

    # Compare checksums of each checksummed file
    local checksummed="backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json release-manifest.json"
    for f in $checksummed; do
        local local_sum remote_sum
        local_sum=$(sha256sum "$local_dir/$f" 2>/dev/null | awk '{print $1}')
        remote_sum=$(sha256sum "$tmp_dir/$f" 2>/dev/null | awk '{print $1}')
        if [ "$local_sum" != "$remote_sum" ]; then
            rm -rf "$tmp_dir"
            echo "CONFLICT"
            return
        fi
    done

    rm -rf "$tmp_dir"
    echo "MATCH"
}

# ── validate_release_manifest_fields ──
#
# Validate that release manifest fields have correct formats.
# Does NOT require network access — purely structural validation.
#
# Usage: validate_release_manifest_fields MANIFEST_FILE
#
# Returns 0 if valid, 1 if invalid.
# On failure, writes diagnostic to stdout.
#
# Field format requirements:
#   version          — valid semver (via _semver_valid)
#   source_sha       — exactly 40 lowercase hex characters
#   candidate_image_id — sha256:<64 lowercase hex chars>
#   registry_digest  — sha256:<64 lowercase hex chars>
#   registry_image   — non-empty string containing ':'
#   workflow_run_id  — non-empty numeric string
#   run_attempt      — non-empty numeric string
#
validate_release_manifest_fields() {
    local manifest="$1"

    if [ ! -f "$manifest" ]; then
        echo "FAIL: Manifest file not found: $manifest"
        return 1
    fi

    # Parse JSON — fail on invalid JSON
    local content
    content=$(python3 -c "
import json, sys
try:
    with open('$manifest') as f:
        m = json.load(f)
    # Output field values as tab-separated for shell consumption
    fields = ['version', 'source_sha', 'candidate_image_id', 'registry_digest',
              'registry_image', 'workflow_run_id', 'run_attempt']
    for k in fields:
        v = m.get(k, '')
        if not isinstance(v, str):
            v = str(v)
        print(v)
except Exception as e:
    print(f'JSON_ERROR: {e}', file=sys.stderr)
    sys.exit(1)
" 2>&1) || {
        echo "FAIL: Invalid JSON in manifest"
        return 1
    }

    local version source_sha candidate_id registry_digest registry_image run_id run_attempt
    {
        read -r version
        read -r source_sha
        read -r candidate_id
        read -r registry_digest
        read -r registry_image
        read -r run_id
        read -r run_attempt
    } <<< "$content"

    local errors=0

    # version — valid semver
    if ! _semver_valid "$version"; then
        echo "FAIL: version is not valid semver: '$version'"
        errors=$((errors + 1))
    fi

    # source_sha — exactly 40 lowercase hex chars
    if ! [[ "$source_sha" =~ ^[0-9a-f]{40}$ ]]; then
        echo "FAIL: source_sha must be 40 lowercase hex chars, got: '$source_sha'"
        errors=$((errors + 1))
    fi

    # candidate_image_id — sha256:<64 hex>
    if ! [[ "$candidate_id" =~ ^sha256:[0-9a-f]{64}$ ]]; then
        echo "FAIL: candidate_image_id must match sha256:<64 hex>, got: '$candidate_id'"
        errors=$((errors + 1))
    fi

    # registry_digest — sha256:<64 hex>
    if ! [[ "$registry_digest" =~ ^sha256:[0-9a-f]{64}$ ]]; then
        echo "FAIL: registry_digest must match sha256:<64 hex>, got: '$registry_digest'"
        errors=$((errors + 1))
    fi

    # registry_image — non-empty, contains ':'
    if [ -z "$registry_image" ] || [[ "$registry_image" != *:* ]]; then
        echo "FAIL: registry_image must be non-empty and contain ':', got: '$registry_image'"
        errors=$((errors + 1))
    fi

    # workflow_run_id — non-empty numeric
    if ! [[ "$run_id" =~ ^[0-9]+$ ]]; then
        echo "FAIL: workflow_run_id must be numeric, got: '$run_id'"
        errors=$((errors + 1))
    fi

    # run_attempt — non-empty numeric
    if ! [[ "$run_attempt" =~ ^[0-9]+$ ]]; then
        echo "FAIL: run_attempt must be numeric, got: '$run_attempt'"
        errors=$((errors + 1))
    fi

    [ "$errors" -eq 0 ]
}
