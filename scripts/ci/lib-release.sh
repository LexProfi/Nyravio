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
#   verify_attestation_provenance  — verify attestation + source commit binding
#   classify_github_release_state  — classify GitHub Release API response
#   verify_draft_assets            — verify existing draft assets match expected
#   cross_verify_manifest          — cross-verify manifest against trusted context
#   verify_original_run_identity   — verify original workflow run via GitHub API
#   validate_release_manifest_fields — validate manifest field formats
#

# Source lib-registry.sh for check_tag_via_api (used by check_downgrade_guard)
_LIB_RELEASE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [ -f "$_LIB_RELEASE_DIR/lib-registry.sh" ]; then
    # shellcheck source=lib-registry.sh
    source "$_LIB_RELEASE_DIR/lib-registry.sh"
fi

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
# Usage: check_downgrade_guard CANDIDATE_VERSION REGISTRY IMAGE_NAME [VERIFIED_DIGEST]
# Requires: crane in PATH, authenticated to registry, GH_ACTOR/GH_TOKEN env vars
#
# VERIFIED_DIGEST: if provided, used for EQ comparison instead of re-querying registry.
#
# Output (stdout): ALLOW, BLOCK_DOWNGRADE, NO_CURRENT_LATEST, INVALID_CANDIDATE,
#                  MALFORMED_LATEST, REGISTRY_ERROR
#
# BLOCK_DOWNGRADE is emitted when the candidate version is strictly less than
# the current latest. If the current latest tag carries a prerelease or
# malformed version, MALFORMED_LATEST is returned (fail-closed).
#
check_downgrade_guard() {
    local candidate="$1" registry="$2" image_name="$3" verified_digest="${4:-}"

    # Validate candidate version
    if ! _semver_valid "$candidate"; then
        echo "INVALID_CANDIDATE"
        return
    fi

    # Reject prerelease candidate — only stable versions promote to latest
    if [[ "$candidate" == *-* ]]; then
        echo "BLOCK_PRERELEASE"
        return
    fi

    # Check if latest tag exists via OCI Distribution API (fail-closed).
    # Requires GH_ACTOR and GH_TOKEN environment variables.
    if ! type -t check_tag_via_api > /dev/null 2>&1; then
        echo "REGISTRY_ERROR"
        return
    fi

    # Validate required credentials are present
    if [ -z "${GH_ACTOR:-}" ] || [ -z "${GH_TOKEN:-}" ]; then
        echo "REGISTRY_ERROR"
        return
    fi

    local tag_state
    tag_state=$(check_tag_via_api "${registry}/${image_name}:latest")

    case "$tag_state" in
        NOT_FOUND)
            echo "NO_CURRENT_LATEST"
            return
            ;;
        EXISTS:*)
            # FR-10: check_tag_via_api returns EXISTS:<verified-digest>
            # AUD-09: Extract and use verified digest for all subsequent queries
            ;;
        AUTH_FAILURE)
            echo "REGISTRY_ERROR"
            return
            ;;
        *)
            # Any UNKNOWN state — fail-closed
            echo "REGISTRY_ERROR"
            return
            ;;
    esac

    # AUD-09: Use verified digest from API check, not mutable :latest tag
    local latest_verified_digest="${tag_state#EXISTS:}"
    if [ -z "$latest_verified_digest" ]; then
        echo "REGISTRY_ERROR"
        return
    fi

    # Latest exists. Get version label via crane config using verified digest.
    local latest_version crane_exit=0
    latest_version=$(crane config "${registry}/${image_name}@${latest_verified_digest}" 2>/dev/null \
        | jq -r '.config.Labels["org.opencontainers.image.version"] // empty' 2>/dev/null) || crane_exit=$?

    if [ "$crane_exit" -ne 0 ] || [ -z "$latest_version" ]; then
        echo "MALFORMED_LATEST"
        return
    fi

    # Reject prerelease on latest (should not happen, but fail-closed)
    if [[ "$latest_version" == *-* ]]; then
        echo "MALFORMED_LATEST"
        return
    fi

    if ! _semver_valid "$latest_version"; then
        echo "MALFORMED_LATEST"
        return
    fi

    # Compare candidate against current latest
    local cmp
    cmp=$(compare_semver "$candidate" "$latest_version")
    case "$cmp" in
        GT)
            echo "ALLOW"
            ;;
        LT)
            # Maintenance release: candidate older than latest — successful no-op
            echo "MAINTENANCE_NOOP"
            ;;
        EQ)
            # Same version — compare digests to distinguish idempotent re-run from conflict.
            # Use verified_digest if provided (avoids re-querying mutable tag).
            local candidate_digest="" latest_digest="" crane_exit=0

            if [ -n "$verified_digest" ]; then
                candidate_digest="$verified_digest"
            else
                crane_exit=0
                candidate_digest=$(crane digest "${registry}/${image_name}:${candidate}" 2>/dev/null) || crane_exit=$?
                if [ "$crane_exit" -ne 0 ] || [ -z "$candidate_digest" ]; then
                    echo "REGISTRY_ERROR"
                    return
                fi
            fi

            # AUD-09: Use verified digest from API check (already known),
            # no need to re-query the mutable :latest tag.
            latest_digest="$latest_verified_digest"

            if [ "$candidate_digest" = "$latest_digest" ]; then
                echo "SAME_VERSION_SAME_DIGEST"
            else
                echo "SAME_VERSION_DIFFERENT_DIGEST"
            fi
            ;;
        *)
            echo "MALFORMED_LATEST"
            ;;
    esac
}

# ── classify_attestation_state ──
#
# Classify the result of `gh attestation verify` for a given image reference.
# Runs the command and interprets exit code + output.
#
# Usage: classify_attestation_state IMAGE_DIGEST_REF REPO [SIGNER_WORKFLOW]
#   IMAGE_DIGEST_REF: oci://ghcr.io/owner/repo@sha256:abc...
#   REPO: owner/repo
#   SIGNER_WORKFLOW: (optional) workflow ref for --signer-workflow constraint
#
# Requires: gh CLI authenticated with attestations:read scope
#
# Output (stdout): VALID, ABSENT, ERROR
#
# VALID   — attestation exists and verifies (with signer constraint if provided)
# ABSENT  — no attestation found (clean exit, empty result, or specific error)
# ERROR   — verification command failed for a non-absence reason
#
classify_attestation_state() {
    local image_ref="$1" repo="$2" signer_workflow="${3:-}"
    local output exit_code=0

    # Build verify command with optional signer constraint
    local -a verify_cmd=(gh attestation verify "$image_ref" --repo "$repo" --format json)
    if [ -n "$signer_workflow" ]; then
        verify_cmd+=(--signer-workflow "$signer_workflow" --signer-repo "$repo")
    fi

    output=$("${verify_cmd[@]}" 2>&1) || exit_code=$?

    if [ "$exit_code" -eq 0 ]; then
        # Verify output contains actual attestation data (non-empty JSON array).
        # Exit 0 without valid attestation structure is suspicious — fail-closed.
        if echo "$output" | jq -e 'if type == "array" and length > 0 then true else empty end' > /dev/null 2>&1; then
            echo "VALID"
        elif [ -z "$output" ] || [ "$output" = "[]" ] || [ "$output" = "null" ]; then
            # Exit 0 but no attestation data — treat as absent
            echo "ABSENT"
        else
            # Exit 0 with unexpected output format — fail-closed
            echo "ERROR"
        fi
        return
    fi

    # Non-zero exit code. gh attestation verify uses exit code 1 for both
    # "not found" and "verification failure." Use --format json output to
    # distinguish: an empty/missing result means no attestation exists,
    # while a structured error means verification or API failure.
    #
    # Fail-closed: default to ERROR. Only classify as ABSENT when the tool
    # explicitly indicates no attestations exist.
    if [ -z "$output" ]; then
        # No output at all — cannot determine state
        echo "ERROR"
        return
    fi

    # Check for JSON error structure from gh CLI
    local error_msg
    error_msg=$(echo "$output" | jq -r '.message // empty' 2>/dev/null)

    # Only the exact "no attestations found" message confirms absence.
    # Do NOT match broad patterns like "could not find" which may mask real errors.
    if [ -n "$error_msg" ]; then
        case "$error_msg" in
            *"no attestations found"*)
                echo "ABSENT"
                return
                ;;
        esac
    fi

    # For non-JSON output, check for the specific absence message from gh CLI
    # This is a narrow match — only the exact gh CLI absence message
    if echo "$output" | grep -qF "no attestations found"; then
        echo "ABSENT"
        return
    fi

    echo "ERROR"
}

# ── verify_attestation_provenance ──
#
# Verify that a valid attestation exists for the given image AND that
# the provenance source commit matches the expected SHA.
#
# This closes the artifact→run binding gap: classify_attestation_state
# confirms the attestation exists and was signed by the correct workflow,
# while this function additionally verifies the source commit recorded
# in the provenance matches the expected source SHA.
#
# Usage: verify_attestation_provenance IMAGE_DIGEST_REF REPO SIGNER_WORKFLOW EXPECTED_SHA
#
# Returns 0 on success (VALID + source match), non-zero on failure.
# Outputs: diagnostic messages on stderr.
#
verify_attestation_provenance() {
    local image_ref="$1" repo="$2" signer_workflow="$3" expected_sha="$4"

    if [ -z "$image_ref" ] || [ -z "$repo" ] || [ -z "$signer_workflow" ] || [ -z "$expected_sha" ]; then
        echo "FAIL: verify_attestation_provenance requires 4 arguments" >&2
        return 1
    fi

    local output exit_code=0
    local -a verify_cmd=(gh attestation verify "$image_ref" --repo "$repo" --format json
        --signer-workflow "$signer_workflow" --signer-repo "$repo")

    output=$("${verify_cmd[@]}" 2>&1) || exit_code=$?

    if [ "$exit_code" -ne 0 ]; then
        echo "FAIL: attestation verification failed (exit $exit_code)" >&2
        return 1
    fi

    # Verify output is a non-empty JSON array
    if ! echo "$output" | jq -e 'if type == "array" and length > 0 then true else empty end' > /dev/null 2>&1; then
        echo "FAIL: attestation output is not a valid non-empty array" >&2
        return 1
    fi

    # ── AUD-R10: Repository URI verification ──
    # Extract the source repository URI from provenance and verify it matches
    # the expected repository. Prevents accepting an attestation that references
    # a different repository's source code.
    local provenance_repo_uri=""
    provenance_repo_uri=$(echo "$output" | jq -r '
        .[0].verificationResult.statement.predicate.buildDefinition.resolvedDependencies[]?
        | select(.uri | test("git\\+https://github.com"))
        | .uri // empty
    ' 2>/dev/null | head -1)

    if [ -z "$provenance_repo_uri" ]; then
        # Fallback: SLSA v0.2 configSource.uri
        provenance_repo_uri=$(echo "$output" | jq -r '
            .[0].verificationResult.statement.predicate.invocation.configSource.uri // empty
        ' 2>/dev/null)
    fi

    if [ -n "$provenance_repo_uri" ]; then
        # Normalize: strip git+ prefix and @ref suffix for comparison
        local normalized_uri="${provenance_repo_uri#git+}"
        normalized_uri="${normalized_uri%%@*}"
        local expected_uri="https://github.com/${repo}"
        if [ "$normalized_uri" != "$expected_uri" ]; then
            echo "FAIL: provenance repository URI ($normalized_uri) != expected ($expected_uri)" >&2
            return 1
        fi
        echo "PASS: provenance repository URI matches $repo" >&2
    else
        echo "FAIL: Cannot extract repository URI from provenance — fail-closed" >&2
        return 1
    fi

    # ── AUD-R16: Signer workflow verification ──
    # Verify the workflow identity in the attestation certificate matches the
    # expected release workflow. gh attestation verify --signer-workflow already
    # performs cryptographic verification, but we also confirm the provenance
    # predicate records the correct workflow path.
    local provenance_workflow=""
    provenance_workflow=$(echo "$output" | jq -r '
        .[0].verificationResult.statement.predicate.buildDefinition.externalParameters.workflow.path // empty
    ' 2>/dev/null)

    if [ -z "$provenance_workflow" ]; then
        # Try SLSA v0.2 configSource.entryPoint
        provenance_workflow=$(echo "$output" | jq -r '
            .[0].verificationResult.statement.predicate.invocation.configSource.entryPoint // empty
        ' 2>/dev/null)
    fi

    if [ -n "$provenance_workflow" ]; then
        # signer_workflow format: https://github.com/OWNER/REPO/.github/workflows/release.yml@refs/heads/main
        # provenance_workflow format may be just: .github/workflows/release.yml
        # Strip @ref suffix first (refs/heads/main contains slashes), then extract filename.
        local signer_no_ref="${signer_workflow%%@*}"
        local expected_path="${signer_no_ref##*/}"
        local actual_path="${provenance_workflow##*/}"
        if [ "$actual_path" != "$expected_path" ]; then
            echo "FAIL: provenance workflow ($provenance_workflow) does not match expected ($signer_workflow)" >&2
            return 1
        fi
        echo "PASS: provenance workflow matches expected release workflow" >&2
    fi
    # Workflow path not in provenance is acceptable — gh already verified
    # the signer identity cryptographically via --signer-workflow.

    # ── Extract source commit from provenance ──
    # gh attestation verify --format json returns an array of attestation bundles.
    # GitHub Actions build provenance:
    #   .[0].verificationResult.statement.predicate.buildDefinition.resolvedDependencies[].digest.gitCommit
    # SLSA v0.2:
    #   .[0].verificationResult.statement.predicate.invocation.configSource.digest.sha1
    local provenance_sha=""

    # Try GitHub Actions build provenance format (most common)
    provenance_sha=$(echo "$output" | jq -r '
        .[0].verificationResult.statement.predicate.buildDefinition.resolvedDependencies[]?
        | select(.uri | test("git\\+https://github.com"))
        | .digest.gitCommit // empty
    ' 2>/dev/null | head -1)

    # Fallback: SLSA v0.2 invocation.configSource format
    if [ -z "$provenance_sha" ]; then
        provenance_sha=$(echo "$output" | jq -r '
            .[0].verificationResult.statement.predicate.invocation.configSource.digest.sha1 // empty
        ' 2>/dev/null)
    fi

    if [ -z "$provenance_sha" ]; then
        echo "FAIL: Cannot extract source commit from attestation provenance" >&2
        echo "FAIL: Provenance source binding is mandatory — cannot verify artifact origin" >&2
        echo "$output" | jq '.[0].verificationResult.statement.predicate' >&2 2>/dev/null || true
        return 1
    fi

    if [ "$provenance_sha" != "$expected_sha" ]; then
        echo "FAIL: provenance source commit ($provenance_sha) != expected ($expected_sha)" >&2
        return 1
    fi

    echo "PASS: attestation valid, provenance source commit matches $expected_sha" >&2
    return 0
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
        # gh api exits non-zero for HTTP 4xx/5xx. Re-query with --include
        # to capture the HTTP status line, then parse the numeric code.
        local status_line http_code
        status_line=$(gh api "repos/${repo}/releases/tags/${tag}" \
            --include 2>&1 | head -1) || true

        # Extract numeric HTTP status code from the status line
        http_code=$(echo "$status_line" | grep -oE 'HTTP/[0-9.]+ ([0-9]+)' | grep -oE '[0-9]+$') || true

        if [ "$http_code" = "404" ]; then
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
    if ! gh release download "$tag" --dir "$tmp_dir" 2>/dev/null; then
        rm -rf "$tmp_dir"
        echo "DOWNLOAD_ERROR"
        return
    fi

    local required_files="backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json SHA256SUMS release-manifest.json"
    local has_conflict=false has_missing=false has_unexpected=false
    local f

    # Check each required file: MATCH, MISSING, or CONFLICT
    for f in $required_files; do
        if [ ! -f "$tmp_dir/$f" ]; then
            echo "MISSING:$f"
            has_missing=true
            continue
        fi
        if [ ! -f "$local_dir/$f" ]; then
            # Local file missing — cannot compare
            echo "UNKNOWN:$f"
            has_conflict=true
            continue
        fi

        local local_sum remote_sum
        local_sum=$(sha256sum "$local_dir/$f" | awk '{print $1}')
        remote_sum=$(sha256sum "$tmp_dir/$f" | awk '{print $1}')
        if [ "$local_sum" = "$remote_sum" ]; then
            echo "MATCH:$f"
        else
            echo "CONFLICT:$f"
            has_conflict=true
        fi
    done

    # Check for unexpected assets in draft (not in required set)
    local remote_file
    for remote_file in "$tmp_dir"/*; do
        [ -f "$remote_file" ] || continue
        local base
        base=$(basename "$remote_file")
        local found=false
        for f in $required_files; do
            if [ "$base" = "$f" ]; then
                found=true
                break
            fi
        done
        if [ "$found" = "false" ]; then
            echo "UNEXPECTED:$base"
            has_unexpected=true
        fi
    done

    rm -rf "$tmp_dir"
    echo "SUMMARY:has_conflict=$has_conflict,has_missing=$has_missing,has_unexpected=$has_unexpected"
}

# ── cross_verify_manifest ──
#
# Cross-verify release manifest fields against trusted workflow context.
# This is the production verification logic used by finalize jobs.
#
# Usage: cross_verify_manifest MANIFEST_FILE EXPECTED_SHA EXPECTED_VERSION \
#            EXPECTED_DIGEST EXPECTED_IMAGE_ID EXPECTED_IMAGE EXPECTED_ORCH_SHA
#
# All 7 positional parameters are mandatory.
#
# AUD-R06: orchestration_sha is always verified. For normal runs, callers
# pass the current orchestration HEAD. For recovery, callers pass the
# original candidate's orchestration SHA (preserved from the first run).
# This ensures the manifest's identity is fully verified in all code paths.
#
# Returns 0 if all fields match, 1 if any mismatch.
# On failure, writes diagnostic to stdout.
#
cross_verify_manifest() {
    local manifest="$1" expected_sha="$2" expected_version="$3"
    local expected_digest="$4" expected_image_id="$5" expected_image="$6"
    local expected_orch_sha="$7"

    if [ ! -f "$manifest" ]; then
        echo "FAIL: Manifest file not found: $manifest"
        return 1
    fi

    if [ -z "$expected_orch_sha" ]; then
        echo "FAIL: expected_orch_sha is required (7th parameter)"
        return 1
    fi

    local errors=0
    local m_sha m_version m_digest m_image_id m_image m_orch_sha

    m_sha=$(jq -r '.source_sha // empty' "$manifest")
    m_version=$(jq -r '.version // empty' "$manifest")
    m_digest=$(jq -r '.registry_digest // empty' "$manifest")
    m_image_id=$(jq -r '.candidate_image_id // empty' "$manifest")
    m_image=$(jq -r '.registry_image // empty' "$manifest")
    m_orch_sha=$(jq -r '.orchestration_sha // empty' "$manifest")

    if [ "$m_sha" != "$expected_sha" ]; then
        echo "FAIL: source_sha mismatch: manifest=$m_sha expected=$expected_sha"
        errors=$((errors + 1))
    fi
    if [ "$m_version" != "$expected_version" ]; then
        echo "FAIL: version mismatch: manifest=$m_version expected=$expected_version"
        errors=$((errors + 1))
    fi
    if [ "$m_digest" != "$expected_digest" ]; then
        echo "FAIL: registry_digest mismatch: manifest=$m_digest expected=$expected_digest"
        errors=$((errors + 1))
    fi
    if [ "$m_image_id" != "$expected_image_id" ]; then
        echo "FAIL: candidate_image_id mismatch: manifest=$m_image_id expected=$expected_image_id"
        errors=$((errors + 1))
    fi
    if [ "$m_image" != "$expected_image" ]; then
        echo "FAIL: registry_image mismatch: manifest=$m_image expected=$expected_image"
        errors=$((errors + 1))
    fi
    if [ "$m_orch_sha" != "$expected_orch_sha" ]; then
        echo "FAIL: orchestration_sha mismatch: manifest=$m_orch_sha expected=$expected_orch_sha"
        errors=$((errors + 1))
    fi

    [ "$errors" -eq 0 ]
}

# ── verify_original_run_identity ──
#
# Verify that a manifest's claimed workflow run exists and matches expected
# identity via the GitHub Actions API (attempts endpoint).
#
# FINAL-03: This is the single production function for run identity
# verification, used by recovery detection, finalize-prerelease, and
# finalize-stable. Eliminates triple duplication of inline API calls.
#
# Checks performed:
#   1. manifest has non-empty workflow_run_id and run_attempt
#   2. GitHub API confirms the run/attempt exists
#   3. API head_sha matches expected orchestration SHA
#   4. API workflow path is release.yml (with @ref suffix stripping)
#   5. API run_attempt matches manifest's run_attempt
#
# Usage: verify_original_run_identity MANIFEST_FILE EXPECTED_ORCH_SHA GITHUB_REPOSITORY
#
# Requires: gh CLI authenticated with actions:read permission.
# Returns 0 if verified, 1 if any check fails.
# Writes diagnostic output to stdout on failure, summary on success.
#
verify_original_run_identity() {
    local manifest="$1"
    local expected_orch_sha="$2"
    local github_repository="$3"

    if [ ! -f "$manifest" ]; then
        echo "FAIL: manifest file not found: $manifest"
        return 1
    fi

    if [ -z "$expected_orch_sha" ]; then
        echo "FAIL: expected_orch_sha is required"
        return 1
    fi

    if [ -z "$github_repository" ]; then
        echo "FAIL: github_repository is required"
        return 1
    fi

    local run_id attempt
    run_id=$(jq -r '.workflow_run_id // empty' "$manifest")
    attempt=$(jq -r '.run_attempt // empty' "$manifest")

    if ! [[ "$run_id" =~ ^[1-9][0-9]*$ ]] || ! [[ "$attempt" =~ ^[1-9][0-9]*$ ]]; then
        echo "FAIL: manifest missing workflow_run_id or run_attempt"
        return 1
    fi

    local run_data
    if ! run_data=$(gh api "repos/${github_repository}/actions/runs/${run_id}/attempts/${attempt}" 2>/dev/null); then
        echo "FAIL: cannot verify run ${run_id} attempt ${attempt} via GitHub API"
        return 1
    fi

    local api_head_sha api_workflow api_run_attempt
    api_head_sha=$(echo "$run_data" | jq -r '.head_sha // empty')
    api_workflow=$(echo "$run_data" | jq -r '.path // empty')
    api_run_attempt=$(echo "$run_data" | jq -r '.run_attempt // empty')

    # Verify head_sha matches expected orchestration SHA
    if [ "$api_head_sha" != "$expected_orch_sha" ]; then
        echo "FAIL: run head_sha ($api_head_sha) != expected orchestration_sha ($expected_orch_sha)"
        return 1
    fi

    if ! jq -e --arg id "$run_id" --arg repo "$github_repository" '
        (.id | tostring) == $id and
        .head_branch == "main" and
        .event == "workflow_dispatch" and
        .head_repository.full_name == $repo
    ' <<< "$run_data" >/dev/null; then
        echo "FAIL: original run ID, repository, branch or event is unauthorized"
        return 1
    fi
    if [ "$api_workflow" != ".github/workflows/release.yml" ] &&
       [ "$api_workflow" != ".github/workflows/release.yml@refs/heads/main" ] &&
       [ "$api_workflow" != ".github/workflows/release.yml@main" ]; then
        echo "FAIL: run workflow ($api_workflow) is not release.yml"
        return 1
    fi

    # Verify exact run attempt
    if [ "$api_run_attempt" != "$attempt" ]; then
        echo "FAIL: API run_attempt ($api_run_attempt) != manifest run_attempt ($attempt)"
        return 1
    fi

    echo "PASS: run ${run_id} attempt ${attempt} verified (sha=${api_head_sha})"
    return 0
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
# Field format requirements (all mandatory):
#   version            — valid semver (via _semver_valid)
#   source_sha         — exactly 40 lowercase hex characters
#   candidate_image_id — sha256:<64 lowercase hex chars>
#   registry_digest    — sha256:<64 lowercase hex chars>
#   registry_image     — non-empty string containing ':'
#   workflow_run_id    — non-empty numeric string
#   run_attempt        — non-empty numeric string
#   orchestration_sha  — exactly 40 lowercase hex characters
#   expected_digest    — sha256:<64 lowercase hex chars>
#
validate_release_manifest_fields() {
    _validate_release_identity_fields "$1" final
}

validate_candidate_record_fields() {
    _validate_release_identity_fields "$1" candidate
}

_validate_release_identity_fields() {
    local manifest="$1" mode="$2"

    if [ ! -f "$manifest" ]; then
        echo "FAIL: Manifest file not found: $manifest"
        return 1
    fi

    # Parse JSON — fail on invalid JSON
    # Path passed via argv (not interpolated into Python source code)
    local content
    content=$(python3 - "$manifest" <<'PYEOF'
import json, sys
try:
    with open(sys.argv[1]) as f:
        m = json.load(f)
    # Output field values for shell consumption
    fields = ['version', 'source_sha', 'candidate_image_id', 'registry_digest',
              'registry_image', 'workflow_run_id', 'run_attempt', 'orchestration_sha',
              'expected_digest']
    for k in fields:
        v = m.get(k, '')
        if not isinstance(v, str):
            # Reject non-string values — do not silently convert
            print(f'TYPE_ERROR: field {k} is {type(v).__name__}, not string', file=sys.stderr)
            sys.exit(1)
        if any(ord(c) < 32 or ord(c) == 127 for c in v):
            raise ValueError(f'Invalid control character in {k}')
        print(v)
except Exception as e:
    print(f'JSON_ERROR: {e}', file=sys.stderr)
    sys.exit(1)
PYEOF
    ) || {
        echo "FAIL: Invalid JSON in manifest"
        return 1
    }

    local version source_sha candidate_id registry_digest registry_image run_id run_attempt orchestration_sha expected_digest
    {
        read -r version
        read -r source_sha
        read -r candidate_id
        read -r registry_digest
        read -r registry_image
        read -r run_id
        read -r run_attempt
        read -r orchestration_sha
        read -r expected_digest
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
    if [ "$mode" = candidate ]; then
        if [ "$registry_digest" != PENDING ]; then
            echo "FAIL: candidate registry_digest must be PENDING"
            errors=$((errors + 1))
        fi
    elif ! [[ "$registry_digest" =~ ^sha256:[0-9a-f]{64}$ ]]; then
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

    # orchestration_sha — mandatory, exactly 40 lowercase hex chars
    if [ -z "$orchestration_sha" ]; then
        echo "FAIL: orchestration_sha is required but missing"
        errors=$((errors + 1))
    elif ! [[ "$orchestration_sha" =~ ^[0-9a-f]{40}$ ]]; then
        echo "FAIL: orchestration_sha must be 40 lowercase hex chars, got: '$orchestration_sha'"
        errors=$((errors + 1))
    fi

    # expected_digest — mandatory, sha256:<64 hex>
    # This is the pre-push digest computed before registry interaction.
    if [ -z "$expected_digest" ]; then
        echo "FAIL: expected_digest is required but missing"
        errors=$((errors + 1))
    elif ! [[ "$expected_digest" =~ ^sha256:[0-9a-f]{64}$ ]]; then
        echo "FAIL: expected_digest must match sha256:<64 hex>, got: '$expected_digest'"
        errors=$((errors + 1))
    fi

    # Digest consistency: expected_digest must equal registry_digest.
    # A manifest where the pre-push expected digest differs from the
    # post-push registry digest indicates a non-reproducible publication.
    # Both fields are already format-validated above; only compare if both passed.
    if [[ "$registry_digest" =~ ^sha256:[0-9a-f]{64}$ ]] && \
       [[ "$expected_digest" =~ ^sha256:[0-9a-f]{64}$ ]] && \
       [ "$expected_digest" != "$registry_digest" ]; then
        echo "FAIL: expected_digest ($expected_digest) != registry_digest ($registry_digest) — digest mismatch"
        errors=$((errors + 1))
    fi

    [ "$errors" -eq 0 ]
}


# Resolve a lightweight or annotated Git tag to its exact commit.
resolve_release_tag_commit() {
    local repo="$1" tag="$2" object kind sha
    object=$(gh api "repos/$repo/git/ref/tags/$tag") || return 1
    kind=$(jq -er '.object.type' <<< "$object") || return 1
    sha=$(jq -er '.object.sha' <<< "$object") || return 1
    local depth=0
    while [ "$kind" = tag ]; do
        depth=$((depth + 1))
        [ "$depth" -le 16 ] && [[ "$sha" =~ ^[0-9a-f]{40}$ ]] || return 1
        object=$(gh api "repos/$repo/git/tags/$sha") || return 1
        kind=$(jq -er '.object.type' <<< "$object") || return 1
        sha=$(jq -er '.object.sha' <<< "$object") || return 1
    done
    [ "$kind" = commit ] && [[ "$sha" =~ ^[0-9a-f]{40}$ ]] || return 1
    printf '%s\n' "$sha"
}

# The version label is a lookup hint, not evidence. Confirm the release
# identity, exact tag, assets, registry digest, Image ID and provenance.
resolve_trusted_latest() (
    set -euo pipefail
    local registry="$1" image="$2" repo="$3" validator="$4"
    local state digest version tag release source expected_image_id orch dir
    state=$(check_tag_via_api "$registry/$image:latest") || return 1
    case "$state" in
        NOT_FOUND) echo NOT_FOUND; return 0 ;;
        EXISTS:*) digest="${state#EXISTS:}" ;;
        *) echo "FAIL: latest registry state is unknown: $state" >&2; return 1 ;;
    esac
    [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || return 1
    version=$(crane config "$registry/$image@$digest" | jq -er '.config.Labels["org.opencontainers.image.version"]') || return 1
    _semver_valid "$version" && [[ "$version" != *-* ]] || return 1
    tag="v$version"
    release=$(gh api "repos/$repo/releases/tags/$tag") || return 1
    jq -e --arg tag "$tag" '.tag_name == $tag and .draft == false and .prerelease == false' <<< "$release" >/dev/null || return 1
    source=$(resolve_release_tag_commit "$repo" "$tag") || return 1
    dir=$(mktemp -d) || return 1
    trap 'rm -rf "$dir"' EXIT
    gh release download "$tag" --dir "$dir" >&2 || return 1
    bash "$validator" --strict "$dir" >&2 || return 1
    expected_image_id=$(crane manifest "$registry/$image@$digest" | jq -er '.config.digest') || return 1
    orch=$(jq -er '.orchestration_sha' "$dir/release-manifest.json") || return 1
    cross_verify_manifest "$dir/release-manifest.json" "$source" "$version" "$digest" \
        "$expected_image_id" "$registry/$image:$version" "$orch" >&2 || return 1
    verify_original_run_identity "$dir/release-manifest.json" "$orch" "$repo" >&2 || return 1
    verify_attestation_provenance "oci://$registry/$image@$digest" "$repo" \
        "https://github.com/$repo/.github/workflows/release.yml@refs/heads/main" "$source" >&2 || return 1
    printf 'EXISTS:%s|%s\n' "$digest" "$version"
)

# Decide against a verified snapshot, without another unbound registry read.
decide_verified_promotion() {
    local candidate="$1" digest="$2" state="$3" latest_digest latest_version
    _semver_valid "$candidate" && [[ "$candidate" != *-* ]] &&
        [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || return 1
    if [ "$state" = NOT_FOUND ]; then
        echo NO_CURRENT_LATEST
        return
    fi
    [[ "$state" == EXISTS:*'|'* ]] || return 1
    latest_digest="${state#EXISTS:}"
    latest_version="${latest_digest#*|}"
    latest_digest="${latest_digest%%|*}"
    [[ "$latest_digest" =~ ^sha256:[0-9a-f]{64}$ ]] &&
        _semver_valid "$latest_version" && [[ "$latest_version" != *-* ]] || return 1
    case "$(compare_semver "$candidate" "$latest_version")" in
        GT) echo ALLOW ;;
        LT) echo MAINTENANCE_NOOP ;;
        EQ) if [ "$digest" = "$latest_digest" ]; then
                echo SAME_VERSION_SAME_DIGEST
            else
                echo SAME_VERSION_DIFFERENT_DIGEST
            fi ;;
        *) return 1 ;;
    esac
}


# Materialize public assets from a verified candidate without changing the
# original package. Preserve the original SBOM hashes; only the final manifest
# gets a new checksum. The caller supplies independently verified identity.
finalize_candidate_assets() (
    set -euo pipefail
    local -a flags=()
    if [ "${1:-}" = --strict ]; then
        flags=(--strict)
        shift
    fi
    [ "$#" -eq 8 ] || return 1
    local candidate="$1" output="$2" digest="$3" source="$4"
    local version="$5" image_id="$6" image="$7" orch="$8"
    local validator="$_LIB_RELEASE_DIR/validate-release-assets.sh"
    bash "$validator" "${flags[@]}" --candidate "$candidate" || return 1
    [ ! -e "$output" ] && [ ! -L "$output" ] || return 1
    [[ "$digest" =~ ^sha256:[0-9a-f]{64}$ ]] || return 1
    [ "$(jq -er '.expected_digest' "$candidate/candidate-record.json")" = "$digest" ] || return 1
    mkdir "$output" || return 1
    local f
    for f in backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json; do
        cp "$candidate/$f" "$output/$f" || return 1
    done
    jq --arg digest "$digest" '.registry_digest = $digest' \
        "$candidate/candidate-record.json" > "$output/release-manifest.json" || return 1
    cross_verify_manifest "$output/release-manifest.json" "$source" "$version" "$digest" \
        "$image_id" "$image" "$orch" || return 1
    grep -E '  (backend|frontend|container)-sbom\.cdx\.json$' \
        "$candidate/SHA256SUMS.prepub" > "$output/SHA256SUMS" || return 1
    (cd "$output" && sha256sum release-manifest.json >> SHA256SUMS) || return 1
    bash "$validator" "${flags[@]}" "$output" || return 1
)
