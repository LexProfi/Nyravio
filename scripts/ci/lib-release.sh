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
# Source the shared registry resolver.
_LIB_RELEASE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [ -f "$_LIB_RELEASE_DIR/lib-registry.sh" ]; then
    # shellcheck source=lib-registry.sh
    source "$_LIB_RELEASE_DIR/lib-registry.sh"
fi

# SemVer precedence without shell integer overflow or locale-dependent ordering.
_semver_valid() {
    local v="$1" id
    [[ "${#v}" -le 128 && "$v" =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-[0-9A-Za-z-]+(\.[0-9A-Za-z-]+)*)?$ ]] || return 1
    if [[ "$v" == *-* ]]; then
        local -a ids
        IFS=. read -ra ids <<< "${v#*-}"
        for id in "${ids[@]}"; do
            if [[ "$id" =~ ^0[0-9]+$ ]]; then return 1; fi
        done
    fi
    return 0
}

compare_semver() {
    if ! _semver_valid "$1" || ! _semver_valid "$2"; then
        echo INVALID
        return
    fi
    python3 - "$1" "$2" <<'PY'
import sys

def precedence(version):
    core, sep, pre = version.partition("-")
    identifiers = tuple((0, int(x)) if x.isdigit() else (1, x) for x in pre.split(".")) if sep else ()
    return tuple(map(int, core.split("."))), not bool(sep), identifiers

a, b = map(precedence, sys.argv[1:])
print("GT" if a > b else "LT" if a < b else "EQ")
PY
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

# Validate the public manifest against independently supplied identity.
cross_verify_manifest() {
    [ "$#" -eq 7 ] || return 1
    local manifest="$1" sha="$2" version="$3" digest="$4" id="$5" image="$6" orch="$7"
    validate_release_manifest_fields "$manifest" || return 1
    jq -e --arg sha "$sha" --arg version "$version" --arg digest "$digest" \
        --arg id "$id" --arg image "$image" --arg orch "$orch" '
        .source_sha == $sha and .version == $version and .registry_digest == $digest
        and .candidate_image_id == $id and .registry_image == $image
        and .orchestration_sha == $orch' "$manifest" >/dev/null
}

validate_release_manifest_fields() {
    python3 - "$1" <<'PY'
import json, re, sys

def unique(pairs):
    obj = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError("duplicate manifest field")
        obj[key] = value
    return obj

try:
    with open(sys.argv[1]) as stream:
        m = json.load(stream, object_pairs_hook=unique)
    patterns = {
        "version": r"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-[0-9A-Za-z-]+(\.[0-9A-Za-z-]+)*)?",
        "source_sha": r"[0-9a-f]{40}",
        "orchestration_sha": r"[0-9a-f]{40}",
        "registry_digest": r"sha256:[0-9a-f]{64}",
        "expected_digest": r"sha256:[0-9a-f]{64}",
        "candidate_image_id": r"sha256:[0-9a-f]{64}",
        "registry_image": r"[^:\s]+:[^\s:]+",
        "workflow_run_id": r"[1-9][0-9]*",
        "run_attempt": r"[1-9][0-9]*",
    }
    for name, pattern in patterns.items():
        if not isinstance(m.get(name), str) or not re.fullmatch(pattern, m[name]):
            raise ValueError("invalid manifest field: " + name)
    version = m["version"]
    if len(version) > 128 or any(re.fullmatch(r"0[0-9]+", x) for x in version.partition("-")[2].split(".")):
        raise ValueError("invalid SemVer")
    if m["registry_digest"] != m["expected_digest"]:
        raise ValueError("manifest digest mismatch")
except (OSError, ValueError, TypeError, AttributeError) as exc:
    print("FAIL: " + str(exc), file=sys.stderr)
    sys.exit(1)
PY
}

# The signed manifest binds the three SBOMs, archive and exact notes.
# Run only after the exact-file validator at the package/download boundary.
verify_manifest_payload() {
    local manifest="$1"
    python3 - "$manifest" <<'PY'
import hashlib, json, re, sys
from pathlib import Path

p = Path(sys.argv[1])
m = json.loads(p.read_text())
files = {"backend-sbom.cdx.json", "frontend-sbom.cdx.json", "container-sbom.cdx.json"}
scans = {"grype-nyravio.json", "grype-tika.json", "grype-db.json", "grype-metadata.json", "deployment-assessment.json", "deployment-vex.json"}
try:
    if type(m.get("schema_version")) is not int or m["schema_version"] != 1:
        raise ValueError("unsupported manifest schema")
    if m.get("distribution_scope") != {"published_images": ["nyravio"],
                                       "deployment_images": "local-source-build"}:
        raise ValueError("invalid distribution scope")
    for field in ("archive_sha256", "notes_sha256"):
        if not re.fullmatch(r"[0-9a-f]{64}", m[field]):
            raise ValueError("invalid " + field)
    hashes = m["sbom_sha256"]
    if set(hashes) != files:
        raise ValueError("invalid SBOM hash set")
    for name in files:
        if hashlib.sha256((p.parent / name).read_bytes()).hexdigest() != hashes[name]:
            raise ValueError("signed SBOM checksum mismatch: " + name)
    scan_hashes = m["scan_sha256"]
    if set(scan_hashes) != scans:
        raise ValueError("invalid scan hash set")
    for name in scans:
        if hashlib.sha256((p.parent / name).read_bytes()).hexdigest() != scan_hashes[name]:
            raise ValueError("signed scan checksum mismatch: " + name)
    if hashlib.sha256((p.parent / "oci-layer-inventory.json").read_bytes()).hexdigest() != m["oci_inventory_sha256"]:
        raise ValueError("signed OCI inventory checksum mismatch")
    if hashlib.sha256((p.parent / "oci-corresponding-sources.tar.gz").read_bytes()).hexdigest() != m["oci_sources_sha256"]:
        raise ValueError("signed OCI source checksum mismatch")
except (OSError, ValueError, TypeError, KeyError) as exc:
    print("FAIL: " + str(exc), file=sys.stderr)
    sys.exit(1)
PY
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
    [ "$(jq -j '.body' <<< "$release" | sha256sum | awk '{print $1}')" = "$(jq -er '.notes_sha256' "$dir/release-manifest.json")" ] || return 1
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
    verify_manifest_payload "$manifest" || return 1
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
            add | if all(.[]; (.ref | type == "string") and (.object | type == "object") and (.object.sha | type == "string" and test("^[0-9a-f]{40}$")) and (.object.type | IN("commit","tag")))
                  then map(select(.ref == $ref)) | length
                  else error("invalid ref object") end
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
        and (.assets | type == "array") and all(.assets[]; (.name | IN("backend-sbom.cdx.json", "frontend-sbom.cdx.json", "container-sbom.cdx.json", "grype-nyravio.json", "grype-tika.json", "grype-db.json", "grype-metadata.json", "deployment-assessment.json", "deployment-vex.json", "oci-layer-inventory.json", "oci-corresponding-sources.tar.gz", "SHA256SUMS", "release-manifest.json")))
        and (([.assets[].name] | unique | length) == (.assets | length))' <<< "$data" >/dev/null || return 1
    dir=$(mktemp -d) || return 1
    trap 'rm -rf "$dir"' EXIT
    jq -j '.body' <<< "$data" > "$dir/notes" || return 1
    cmp -s "$notes" "$dir/notes" || { echo "FAIL: release notes differ from approved notes" >&2; return 1; }
    mkdir "$dir/assets" || return 1
    shopt -s dotglob nullglob
    if jq -e '.assets | length > 0' <<< "$data" >/dev/null; then
        gh release download "$tag" --dir "$dir/assets" >&2 || return 1
    fi
    while IFS= read -r name; do
        cmp -s "$assets/$name" "$dir/assets/$name" || { echo "FAIL: remote asset conflict: $name" >&2; return 1; }
    done < <(jq -r '.assets[].name' <<< "$data")
    for file in "$dir/assets/"*; do
        [ -f "$file" ] && [ ! -L "$file" ] || return 1
        name="${file##*/}"
        jq -e --arg name "$name" 'any(.assets[]; .name == $name)' <<< "$data" >/dev/null || return 1
        cmp -s "$file" "$assets/$name" || return 1
    done
    for file in "$assets"/*; do
        name="${file##*/}"
        [ -f "$dir/assets/$name" ] || missing+=("$file")
    done
    if [ "${#missing[@]}" -gt 0 ]; then
        jq -e '.isDraft == true' <<< "$data" >/dev/null || return 1
        case "$mode" in
            check) ;;
            upload) gh release upload "$tag" "${missing[@]}" >&2 || return 1 ;;
            complete) echo "FAIL: ${#missing[@]} asset(s) still missing after upload" >&2; return 1 ;;
            *) echo "FAIL: unknown sync mode: $mode" >&2; return 1 ;;
        esac
    fi
)


# Return all published stable versions; empty output means a verified empty set.
published_stable_versions() {
    local repo="$1" pages tags tag
    pages=$(gh api --paginate "repos/$repo/releases?per_page=100") || return 1
    tags=$(jq -rs '
        if length > 0 and all(.[]; type == "array") then
            add | if all(.[]; (.tag_name | type == "string") and (.draft | type == "boolean") and (.prerelease | type == "boolean"))
                  then map(select(.draft == false and .prerelease == false) | .tag_name)
                       | if all(.[]; test("^v[0-9]+[.][0-9]+[.][0-9]+$")) then join("\n") else error("invalid stable tag") end
                  else error("invalid release list") end
        else error("invalid release pages") end' <<< "$pages") || return 1
    while IFS= read -r tag; do
        [ -n "$tag" ] || continue
        [[ "$tag" == v* ]] && _semver_valid "${tag#v}" && [[ "$tag" != *-* ]] || return 1
        printf '%s\n' "${tag#v}"
    done <<< "$tags"
}
