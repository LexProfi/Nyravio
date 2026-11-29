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
# Shared release validation and publication helpers.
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
    local repo="$1" tag="$2" expected_sha="$3" pages matches count body
    local is_draft is_prerelease expected_prerelease=false target_sha
    if ! [[ "$expected_sha" =~ ^[0-9a-f]{40}$ ]]; then
        echo API_ERROR
        return
    fi
    # The release list includes drafts accessible to this token. A failed
    # or malformed list is not evidence of absence.
    if ! pages=$(gh api --paginate "repos/$repo/releases?per_page=100" 2>/dev/null) ||
       ! matches=$(jq -cs --arg tag "$tag" '
         if length > 0 and all(.[]; type == "array") then
           add | if all(.[]; type == "object" and (.tag_name | type == "string"))
                 then map(select(.tag_name == $tag))
                 else error("invalid release list") end
         else error("invalid release pages") end' <<< "$pages" 2>/dev/null); then
        echo API_ERROR
        return
    fi
    count=$(jq -r 'length' <<< "$matches")
    case "$count" in
        0) echo NOT_FOUND; return ;;
        1) body=$(jq -c '.[0]' <<< "$matches") ;;
        *) echo API_ERROR; return ;;
    esac
    if ! jq -e '(.draft | type == "boolean") and (.prerelease | type == "boolean")' \
        <<< "$body" >/dev/null; then
        echo API_ERROR
        return
    fi
    is_draft=$(jq -r '.draft' <<< "$body")
    is_prerelease=$(jq -r '.prerelease' <<< "$body")
    if [[ "$tag" == *-* ]]; then expected_prerelease=true; fi
    if [ "$is_prerelease" != "$expected_prerelease" ]; then
        echo API_ERROR
        return
    fi
    if [ "$is_draft" = true ]; then
        target_sha=$(jq -er '.target_commitish | strings | select(length > 0)' <<< "$body") || {
            echo API_ERROR
            return
        }
        if [ "$target_sha" = "$expected_sha" ]; then
            echo DRAFT_SAME_SHA
        else
            echo DRAFT_DIFFERENT_SHA
        fi
    else
        # Published release identity comes from the actual Git tag.
        if ! target_sha=$(resolve_release_tag_commit "$repo" "$tag"); then
            echo API_ERROR
            return
        fi
        if [ "$target_sha" = "$expected_sha" ]; then
            echo PUBLISHED_SAME_SHA
        else
            echo PUBLISHED_DIFFERENT_SHA
        fi
    fi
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
    local manifest="$1"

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
    verify_release_attestations "$dir/release-manifest.json" "$registry/$image@$digest" "$repo" "$orch" >&2 || return 1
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

# The native verifier validates the certificate, workflow source revision,
# repository, predicate type and subject. The signed manifest binds the
# separately selected product revision to the verified image digest.
verify_release_attestations() {
    local manifest="$1" image="$2" repo="$3" orchestration="$4"
    local identity="${GITHUB_SERVER_URL:-https://github.com}/$repo/.github/workflows/release.yml@refs/heads/main"
    [[ "$orchestration" =~ ^[0-9a-f]{40}$ ]] || return 1
    local -a flags=(--repo "$repo" --cert-identity "$identity" --source-digest "$orchestration"
        --predicate-type https://slsa.dev/provenance/v1)
    gh attestation verify "$manifest" "${flags[@]}" >&2 || return 1
    gh attestation verify "oci://$image" "${flags[@]}" >&2 || return 1
}

# Verify an existing tag without conflating a missing ref with an API error.
check_release_tag() {
    local repo="$1" tag="$2" source="$3" refs count actual
    refs=$(gh api --paginate "repos/$repo/git/matching-refs/tags/$tag?per_page=100") || return 1
    count=$(jq -es --arg ref "refs/tags/$tag" '
        if length > 0 and all(.[]; type == "array") then
            add | map(select(.ref == $ref)) | length
        else error("invalid ref response") end' <<< "$refs") || return 1
    case "$count" in
        0) return 0 ;;
        1) actual=$(resolve_release_tag_commit "$repo" "$tag") || return 1
           [ "$actual" = "$source" ] ;;
        *) return 1 ;;
    esac
}

# Compare remote assets with the approved local set. Only upload missing
# files in a draft after all existing files and notes have been checked.
sync_release_assets() (
    set -euo pipefail
    local tag="$1" assets="$2" notes="$3" mode="$4" data dir file name
    local -a missing=()
    data=$(gh release view "$tag" --json body,assets,isDraft) || return 1
    jq -e '(.body | type == "string") and (.isDraft | type == "boolean")
        and (.assets | type == "array") and all(.assets[]; (.name | type == "string"))
        and (([.assets[].name] | unique | length) == (.assets | length))' <<< "$data" >/dev/null || return 1
    dir=$(mktemp -d) || return 1
    trap 'rm -rf "$dir"' EXIT
    jq -j '.body' <<< "$data" > "$dir/notes" || return 1
    cmp -s "$notes" "$dir/notes" || { echo "FAIL: release notes differ from approved notes" >&2; return 1; }
    while IFS= read -r name; do
        case "$name" in
            backend-sbom.cdx.json|frontend-sbom.cdx.json|container-sbom.cdx.json|SHA256SUMS|release-manifest.json) ;;
            *) echo "FAIL: unexpected remote asset" >&2; return 1 ;;
        esac
        gh release download "$tag" --pattern "$name" --dir "$dir" >&2 || return 1
        cmp -s "$assets/$name" "$dir/$name" || { echo "FAIL: remote asset conflict: $name" >&2; return 1; }
    done < <(jq -r '.assets[].name' <<< "$data")
    for file in "$assets"/*; do
        name="${file##*/}"
        [ -f "$dir/$name" ] || missing+=("$file")
    done
    if [ "${#missing[@]}" -gt 0 ]; then
        jq -e '.isDraft == true' <<< "$data" >/dev/null || return 1
        case "$mode" in
            check) ;;
            upload) gh release upload "$tag" "${missing[@]}" >&2 || return 1 ;;
            *) return 1 ;;
        esac
    fi
)
