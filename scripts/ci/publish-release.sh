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
# Publication uses one approved package from the same Actions run.
# Retry failed jobs; conflicting or missing state requires maintainer action.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
# shellcheck source=lib-release.sh
source "$SCRIPT_DIR/lib-release.sh"
PACKAGE="${RUNNER_TEMP:?}/release-package"
ASSETS="$PACKAGE/assets"
TAG="v${VERSION:?}"
: "${IMAGE:?}" "${SOURCE_SHA:?}" "${ORCH_SHA:?}" "${DIGEST:?}" "${GITHUB_REPOSITORY:?}"
[[ "$DIGEST" =~ ^sha256:[0-9a-f]{64}$ ]]

preflight() {
    check_release_tag "$GITHUB_REPOSITORY" "$TAG" "$SOURCE_SHA"
    RELEASE_STATE=$(classify_github_release_state "$GITHUB_REPOSITORY" "$TAG" "$SOURCE_SHA")
    case "$RELEASE_STATE" in
        NOT_FOUND) ;;
        DRAFT_SAME_SHA|PUBLISHED_SAME_SHA)
            # Existing assets may be incomplete only for a draft. Conflicts
            # must be rejected before any registry or release write.
            sync_release_assets "$TAG" "$ASSETS" "$PACKAGE/notes.md" check
            ;;
        *) echo "FAIL: conflicting or unknown release state: $RELEASE_STATE" >&2; return 1 ;;
    esac
    REGISTRY_STATE=$(check_tag_via_api "$IMAGE:$VERSION")
    case "$REGISTRY_STATE" in
        "EXISTS:$DIGEST") ;;
        NOT_FOUND) [ "$RELEASE_STATE" != PUBLISHED_SAME_SHA ] ;;
        *) echo "FAIL: conflicting or unknown versioned tag: $REGISTRY_STATE" >&2; return 1 ;;
    esac
}

case "${1:-}" in
    image)
        preflight
        gh api "repos/$GITHUB_REPOSITORY/attestations/$DIGEST" | jq -e '.attestations | type == "array"' >/dev/null
        if [ "$REGISTRY_STATE" = NOT_FOUND ]; then
            [ "$(check_tag_via_api "$IMAGE:$VERSION")" = NOT_FOUND ]
            crane push "$PACKAGE/image.tar" "$IMAGE:$VERSION" >&2
        fi
        [ "$(check_tag_via_api "$IMAGE:$VERSION")" = "EXISTS:$DIGEST" ]
        printf 'published=%s\n' "$([ "$RELEASE_STATE" = PUBLISHED_SAME_SHA ] && echo true || echo false)" >> "$GITHUB_OUTPUT"
        ;;
    finalize)
        preflight
        [ "$REGISTRY_STATE" = "EXISTS:$DIGEST" ]
        verify_release_attestations "$ASSETS/release-manifest.json" "$IMAGE@$DIGEST" "$GITHUB_REPOSITORY" "$ORCH_SHA"
        # Check trusted latest before publishing any stable release; if unknown,
        # leave the already verified versioned image/draft untouched.
        decision=PRERELEASE
        snapshot=
        if [[ "$VERSION" != *-* ]]; then
            snapshot=$(resolve_trusted_latest "${IMAGE%%/*}" "${IMAGE#*/}" "$GITHUB_REPOSITORY" "$SCRIPT_DIR/validate-release-assets.sh")
            decision=$(decide_verified_promotion "$VERSION" "$DIGEST" "$snapshot")
            versions=$(published_stable_versions "$GITHUB_REPOSITORY")
            while IFS= read -r published; do
                [ -n "$published" ] || continue
                if [ "$(compare_semver "$published" "$VERSION")" = GT ]; then
                    case "$decision" in
                        ALLOW|NO_CURRENT_LATEST) decision=MAINTENANCE_NOOP ;;
                    esac
                fi
            done <<< "$versions"
            case "$decision" in
                ALLOW|NO_CURRENT_LATEST|MAINTENANCE_NOOP|SAME_VERSION_SAME_DIGEST) ;;
                *) echo "FAIL: stable promotion refused: $decision" >&2; exit 1 ;;
            esac
        fi
        if [ "$RELEASE_STATE" = NOT_FOUND ]; then
            flags=(--draft --target "$SOURCE_SHA" --title "Nyravio $TAG" --notes-file "$PACKAGE/notes.md" --latest=false)
            if [[ "$VERSION" == *-* ]]; then flags+=(--prerelease); fi
            gh release create "$TAG" "${flags[@]}" "${ASSETS}/"* >&2
        elif [ "$RELEASE_STATE" = DRAFT_SAME_SHA ]; then
            sync_release_assets "$TAG" "$ASSETS" "$PACKAGE/notes.md" upload
        fi
        sync_release_assets "$TAG" "$ASSETS" "$PACKAGE/notes.md" complete
        [ "$(check_tag_via_api "$IMAGE:$VERSION")" = "EXISTS:$DIGEST" ]
        check_release_tag "$GITHUB_REPOSITORY" "$TAG" "$SOURCE_SHA"
        RELEASE_STATE=$(classify_github_release_state "$GITHUB_REPOSITORY" "$TAG" "$SOURCE_SHA")
        case "$RELEASE_STATE" in
            DRAFT_SAME_SHA)
                if [ "$decision" = ALLOW ] || [ "$decision" = NO_CURRENT_LATEST ]; then
                    gh release edit "$TAG" --draft=false --latest >&2
                else
                    gh release edit "$TAG" --draft=false --latest=false >&2
                fi ;;
            PUBLISHED_SAME_SHA) ;;
            *) exit 1 ;;
        esac
        [ "$(resolve_release_tag_commit "$GITHUB_REPOSITORY" "$TAG")" = "$SOURCE_SHA" ]
        [ "$(classify_github_release_state "$GITHUB_REPOSITORY" "$TAG" "$SOURCE_SHA")" = PUBLISHED_SAME_SHA ]
        case "$decision" in
            ALLOW|NO_CURRENT_LATEST)
                if [ "$(check_tag_via_api "$IMAGE:latest")" != "${snapshot%%|*}" ]; then
                    echo "FAIL: latest changed after verification; promotion refused" >&2
                    exit 1
                fi
                crane tag "$IMAGE@$DIGEST" latest >&2
                [ "$(check_tag_via_api "$IMAGE:latest")" = "EXISTS:$DIGEST" ]
                ;;
            SAME_VERSION_SAME_DIGEST) ;;
            MAINTENANCE_NOOP|PRERELEASE) ;;
        esac
        echo "Published $TAG ($DIGEST); promotion=$decision"
        ;;
    *) exit 1 ;;
esac
