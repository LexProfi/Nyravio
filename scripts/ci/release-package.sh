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
# Release package preparation and verification. All paths are local to one run.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib-release.sh
source "$SCRIPT_DIR/lib-release.sh"

verify_package() {
    local package="$1" expected_checksum="$2" version="$3" sha="$4" orch="$5" image="$6"
    local manifest="$package/assets/release-manifest.json" digest id
    # Validate the outer package before reading its contents.
    python3 - "$package" <<'PY'
import stat, sys
from pathlib import Path
p = Path(sys.argv[1])
assert stat.S_ISDIR(p.lstat().st_mode)
entries = {x.name: x for x in p.iterdir()}
assert set(entries) == {"assets", "image.tar", "notes.md"}
assert stat.S_ISDIR(entries["assets"].lstat().st_mode)
for name in ("image.tar", "notes.md"):
    assert stat.S_ISREG(entries[name].lstat().st_mode)
PY
    bash "$SCRIPT_DIR/validate-release-assets.sh" --strict "$package/assets"
    [ "$(sha256sum "$package/assets/SHA256SUMS" | awk '{print $1}')" = "$expected_checksum" ]
    [ "$(sha256sum "$package/image.tar" | awk '{print $1}')" = "$(jq -er '.archive_sha256' "$manifest")" ]
    [ "$(sha256sum "$package/notes.md" | awk '{print $1}')" = "$(jq -er '.notes_sha256' "$manifest")" ]
    [ "$(jq -er '.workflow_run_id' "$manifest")" = "$GITHUB_RUN_ID" ]
    digest=$(crane digest --tarball "$package/image.tar")
    docker load -i "$package/image.tar" >&2
    id=$(docker inspect --format='{{.Id}}' nyravio:verify)
    cross_verify_manifest "$manifest" "$sha" "$version" "$digest" "$id" "$image:$version" "$orch"
}

# Select the highest published stable release strictly older than the target.
# A missing older release uses the pinned pre-publication migration baseline.
test_upgrade() {
    local version="$1" image="$2" id="$3" pages tags candidate baseline="" digest dir
    pages=$(gh api --paginate "repos/$GITHUB_REPOSITORY/releases?per_page=100")
    tags=$(jq -rs '
        if length > 0 and all(.[]; type == "array") then
            add | if all(.[]; (.tag_name | type == "string") and (.draft | type == "boolean") and (.prerelease | type == "boolean"))
                  then map(select(.draft == false and .prerelease == false) | .tag_name) | join("\n")
                  else error("invalid release list") end
        else error("invalid release pages") end' <<< "$pages")
    while IFS= read -r candidate; do
        [ -n "$candidate" ] || continue
        [[ "$candidate" == v* ]] && _semver_valid "${candidate#v}" && [[ "$candidate" != *-* ]] || return 1
        candidate="${candidate#v}"
        if [ "$(compare_semver "$candidate" "$version")" = LT ] &&
           { [ -z "$baseline" ] || [ "$(compare_semver "$candidate" "$baseline")" = GT ]; }; then
            baseline="$candidate"
        fi
    done <<< "$tags"
    if [ -n "$baseline" ]; then
        local state
        state=$(check_tag_via_api "$image:$baseline")
        [[ "$state" == EXISTS:sha256:* ]] || return 1
        digest="${state#EXISTS:}"
        docker pull "$image@$digest"
        # Existing stable releases must have a manifest confirming the baseline.
        dir=$(mktemp -d)
        gh release download "v$baseline" --pattern release-manifest.json --dir "$dir"
        [ "$(jq -er '.registry_digest' "$dir/release-manifest.json")" = "$digest" ]
        rm -rf "$dir"
        NYRAVIO_IMAGE=nyravio:verify bash scripts/ci/upgrade-test.sh "$image@$digest" --strict --expected-id "$id"
    else
        # Full SHA of the existing pre-release baseline; never selected on API failure.
        local historical=0dc53766faf378d3a8390913bdf7ea5dd7857ffd
        git merge-base --is-ancestor "$historical" HEAD
        dir=$(mktemp -d)
        git archive "$historical" | tar -x -C "$dir"
        docker build -t nyravio:baseline "$dir"
        rm -rf "$dir"
        [ "$(docker inspect --format='{{.Id}}' nyravio:baseline)" != "$id" ]
        NYRAVIO_IMAGE=nyravio:verify bash scripts/ci/upgrade-test.sh nyravio:baseline --strict --expected-id "$id"
    fi
}

case "${1:-}" in
    verify) shift; verify_package "$@" ;;
    upgrade) shift; test_upgrade "$@" ;;
    *) echo "Usage: $0 verify PACKAGE CHECKSUM VERSION SHA ORCH IMAGE | upgrade VERSION IMAGE IMAGE_ID" >&2; exit 1 ;;
esac
