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
# Release version validation — validates SemVer format, consistency
# across project sources, and release safety checks.
#
# Usage:
#   version-check.sh <version>              — validate format only
#   version-check.sh <version> --release    — full release validation
#
set -euo pipefail

VERSION="${1:-}"
MODE="${2:-format}"

if [ -z "$VERSION" ]; then
    echo "Usage: $0 <version> [--release]"
    exit 1
fi

errors=0
fail() { errors=$((errors + 1)); echo "  FAIL: $1"; }
pass() { echo "  PASS: $1"; }

echo "Validating version: $VERSION"
echo ""

# ── SemVer format validation ──
SEMVER_REGEX='^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-([0-9A-Za-z-]+(\.[0-9A-Za-z-]+)*))?$'

if [[ "$VERSION" =~ $SEMVER_REGEX ]]; then
    pass "SemVer format"
else
    fail "Invalid SemVer format: $VERSION"
    echo "       Expected: MAJOR.MINOR.PATCH or MAJOR.MINOR.PATCH-prerelease"
fi

# Leading zero check for prerelease numeric identifiers
if [[ "$VERSION" == *-* ]]; then
    PRERELEASE="${VERSION#*-}"
    IFS='.' read -ra PARTS <<< "$PRERELEASE"
    for part in "${PARTS[@]}"; do
        if [[ "$part" =~ ^[0-9]+$ ]] && [[ "$part" =~ ^0[0-9] ]]; then
            fail "Leading zero in numeric prerelease identifier: $part"
        fi
    done
fi

# Build metadata (+) is not supported (Docker tags can't contain +)
if [[ "$VERSION" == *+* ]]; then
    fail "Build metadata (+) not supported in release versions"
fi

# Docker tag length
if [ "${#VERSION}" -gt 128 ]; then
    fail "Version exceeds Docker tag length limit (128 chars): ${#VERSION}"
else
    pass "Docker tag length (${#VERSION}/128)"
fi

# Prerelease detection (informational)
if [[ "$VERSION" == *-* ]]; then
    echo "  INFO: Prerelease version detected"
fi

# ── Release mode: cross-source consistency ──
if [ "$MODE" = "--release" ]; then
    echo ""
    echo "Release consistency checks:"

    # jq is mandatory for structured JSON parsing
    if ! command -v jq > /dev/null 2>&1; then
        fail "jq is required for release validation but not found"
        echo ""
        echo "Version validation FAILED with $errors error(s)"
        exit 1
    fi

    # Git tag must not exist OR must point to current HEAD (idempotent re-run)
    if git rev-parse "v$VERSION" >/dev/null 2>&1; then
        TAG_SHA=$(git rev-parse "v$VERSION^{commit}" 2>/dev/null || true)
        HEAD_SHA=$(git rev-parse HEAD 2>/dev/null || true)
        if [ -n "$TAG_SHA" ] && [ "$TAG_SHA" = "$HEAD_SHA" ]; then
            pass "Git tag v$VERSION exists but points to current HEAD (idempotent re-run)"
        else
            fail "Git tag v$VERSION already exists (points to ${TAG_SHA:-unknown})"
        fi
    else
        pass "Git tag v$VERSION available"
    fi

    # CHANGELOG must mention this version
    if [ -f "CHANGELOG.md" ]; then
        if grep -qF "## [$VERSION]" CHANGELOG.md; then
            pass "CHANGELOG.md has entry for [$VERSION]"
        elif grep -qF "[Unreleased]" CHANGELOG.md; then
            fail "CHANGELOG.md has [Unreleased] but no [$VERSION] entry"
        else
            fail "CHANGELOG.md missing entry for version $VERSION"
        fi
    else
        fail "CHANGELOG.md not found"
    fi

    # NOTE: Downgrade prevention is enforced by promote-latest.yml
    # (which guards the latest tag), not here. A maintenance release
    # for an older supported line is a valid operation.

    # Cross-source version consistency — all sources mandatory
    echo ""
    echo "Cross-source consistency:"

    # Backend version — prefer Gradle printVersion task (authoritative), fall back to regex
    if [ ! -f "backend/build.gradle.kts" ]; then
        fail "backend/build.gradle.kts not found (mandatory version source)"
    else
        BACKEND_VER=""
        BACKEND_METHOD=""
        # Prefer Gradle task for authoritative version resolution
        if [ -f "backend/gradlew" ]; then
            BACKEND_VER=$(cd backend && ./gradlew -q printVersion -PreleaseVersion="$VERSION" --no-daemon 2>/dev/null) || true
            [ -n "$BACKEND_VER" ] && BACKEND_METHOD="Gradle"
        fi
        if [ -z "$BACKEND_VER" ] && command -v gradle > /dev/null 2>&1; then
            BACKEND_VER=$(cd backend && gradle -q printVersion -PreleaseVersion="$VERSION" --no-daemon 2>/dev/null) || true
            [ -n "$BACKEND_VER" ] && BACKEND_METHOD="Gradle"
        fi
        # Fallback: extract version string from build.gradle.kts
        # Handles both simple `version = "X.Y.Z"` and expression with `?: "X.Y.Z-SNAPSHOT"`
        if [ -z "$BACKEND_VER" ]; then
            VER_LINE=$(grep -E '^\s*version\s*=' backend/build.gradle.kts | head -1)
            if [ -n "$VER_LINE" ]; then
                # Extract the LAST quoted string on the version line (the default/fallback value)
                BACKEND_VER=$(echo "$VER_LINE" | grep -oE '"[^"]*"' | tail -1 | tr -d '"')
                [ -n "$BACKEND_VER" ] && BACKEND_METHOD="regex"
            fi
        fi
        if [ -z "$BACKEND_VER" ]; then
            fail "No version field found in backend/build.gradle.kts"
        else
            BACKEND_BASE="${BACKEND_VER%-SNAPSHOT}"
            if [ "$BACKEND_BASE" = "$VERSION" ]; then
                pass "Backend version ($BACKEND_VER) consistent with release $VERSION (via $BACKEND_METHOD)"
            else
                fail "Backend version ($BACKEND_VER) differs from release $VERSION (expected $VERSION or ${VERSION}-SNAPSHOT)"
            fi
        fi
    fi

    # Frontend version (jq for structured parsing)
    if [ ! -f "frontend/package.json" ]; then
        fail "frontend/package.json not found (mandatory version source)"
    else
        FRONTEND_VER=$(jq -r '.version // empty' frontend/package.json)
        if [ -z "$FRONTEND_VER" ]; then
            fail "No version field in frontend/package.json"
        elif [ "$FRONTEND_VER" = "$VERSION" ]; then
            pass "Frontend version ($FRONTEND_VER) consistent with release $VERSION"
        else
            fail "Frontend version ($FRONTEND_VER) differs from release $VERSION"
        fi
    fi

    # Lockfile version consistency
    if [ ! -f "frontend/package-lock.json" ]; then
        fail "frontend/package-lock.json not found (mandatory version source)"
    else
        LOCKFILE_VER=$(jq -r '.version // empty' frontend/package-lock.json)
        LOCKFILE_PKG_VER=$(jq -r '.packages[""].version // empty' frontend/package-lock.json)
        if [ -z "$LOCKFILE_VER" ]; then
            fail "No root version in frontend/package-lock.json"
        elif [ -n "${FRONTEND_VER:-}" ] && [ "$LOCKFILE_VER" != "$FRONTEND_VER" ]; then
            fail "package-lock.json root version ($LOCKFILE_VER) differs from package.json ($FRONTEND_VER)"
        else
            pass "package-lock.json root version ($LOCKFILE_VER) matches package.json"
        fi
        if [ -z "$LOCKFILE_PKG_VER" ]; then
            fail "Missing packages[\"\"].version in frontend/package-lock.json (mandatory version source)"
        elif [ -n "${FRONTEND_VER:-}" ] && [ "$LOCKFILE_PKG_VER" != "$FRONTEND_VER" ]; then
            fail "package-lock.json packages[\"\"].version ($LOCKFILE_PKG_VER) differs from package.json ($FRONTEND_VER)"
        else
            pass "package-lock.json packages[\"\"].version ($LOCKFILE_PKG_VER) consistent"
        fi
    fi
fi

echo ""
if [ "$errors" -gt 0 ]; then
    echo "Version validation FAILED with $errors error(s)"
    exit 1
else
    echo "Version validation PASSED"
fi
