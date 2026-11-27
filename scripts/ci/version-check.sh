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
# Full SemVer 2.0 regex: MAJOR.MINOR.PATCH[-prerelease]
# No leading zeros on numeric identifiers per SemVer spec
SEMVER_REGEX='^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-([0-9A-Za-z-]+(\.[0-9A-Za-z-]+)*))?$'

if [[ "$VERSION" =~ $SEMVER_REGEX ]]; then
    pass "SemVer format"
else
    fail "Invalid SemVer format: $VERSION"
    echo "       Expected: MAJOR.MINOR.PATCH or MAJOR.MINOR.PATCH-prerelease"
    echo "       No leading zeros on numeric identifiers (01.0.0 is invalid)"
fi

# Leading zero check for prerelease numeric identifiers
if [[ "$VERSION" == *-* ]]; then
    PRERELEASE="${VERSION#*-}"
    IFS='.' read -ra PARTS <<< "$PRERELEASE"
    for part in "${PARTS[@]}"; do
        # If purely numeric, must not have leading zero
        if [[ "$part" =~ ^[0-9]+$ ]] && [[ "$part" =~ ^0[0-9] ]]; then
            fail "Leading zero in numeric prerelease identifier: $part"
        fi
    done
fi

# Build metadata (+) is not supported in release versions (Docker tags can't contain +)
if [[ "$VERSION" == *+* ]]; then
    fail "Build metadata (+) not supported in release versions"
fi

# Docker tag compatibility: max 128 chars, alphanumeric + dots + hyphens
if [ "${#VERSION}" -gt 128 ]; then
    fail "Version exceeds Docker tag length limit (128 chars): ${#VERSION}"
else
    pass "Docker tag length (${#VERSION}/128)"
fi

# ── Prerelease detection ──
IS_PRERELEASE="false"
if [[ "$VERSION" == *-* ]]; then
    IS_PRERELEASE="true"
    echo "  INFO: Prerelease version detected"
fi

# ── Release mode: cross-source consistency ──
if [ "$MODE" = "--release" ]; then
    echo ""
    echo "Release consistency checks:"

    # Git tag must not exist
    if git rev-parse "v$VERSION" >/dev/null 2>&1; then
        fail "Git tag v$VERSION already exists"
    else
        pass "Git tag v$VERSION available"
    fi

    # CHANGELOG must mention this version (or [Unreleased] for first release)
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

    # Latest stable tag check: prevent downgrade
    LATEST_STABLE=$(git tag -l 'v[0-9]*' --sort=-v:refname \
        | grep -v '-' | head -1 | sed 's/^v//' || true)
    if [ -n "$LATEST_STABLE" ] && [ "$IS_PRERELEASE" = "false" ]; then
        # Compare versions using sort -V
        HIGHER=$(printf '%s\n%s' "$LATEST_STABLE" "$VERSION" | sort -V | tail -1)
        if [ "$HIGHER" = "$LATEST_STABLE" ] && [ "$VERSION" != "$LATEST_STABLE" ]; then
            fail "Version $VERSION would downgrade from current stable $LATEST_STABLE"
        else
            pass "Version $VERSION >= latest stable $LATEST_STABLE"
        fi
    fi

    # Cross-source version consistency
    echo ""
    echo "Cross-source consistency:"

    FRONTEND_VER=""

    if [ -f "backend/build.gradle.kts" ]; then
        BACKEND_VER=$(grep -E '^\s*version\s*=' backend/build.gradle.kts \
            | head -1 | sed 's/.*"\(.*\)".*/\1/')
        if [ -n "$BACKEND_VER" ]; then
            # Accept exact match, SNAPSHOT→release conversion, or maintenance releases
            # e.g., release 0.1.0 is consistent with backend 0.1.0-SNAPSHOT
            BACKEND_BASE="${BACKEND_VER%-SNAPSHOT}"
            if [ "$BACKEND_BASE" = "$VERSION" ]; then
                pass "Backend version ($BACKEND_VER) consistent with release $VERSION"
            else
                fail "Backend version ($BACKEND_VER) differs from release $VERSION (expected $VERSION or ${VERSION}-SNAPSHOT)"
            fi
        fi
    fi

    if [ -f "frontend/package.json" ]; then
        if command -v jq > /dev/null 2>&1; then
            FRONTEND_VER=$(jq -r '.version // empty' frontend/package.json)
        else
            FRONTEND_VER=$(grep '"version"' frontend/package.json \
                | head -1 | sed 's/.*: *"\(.*\)".*/\1/')
        fi
        if [ -n "$FRONTEND_VER" ]; then
            if [ "$FRONTEND_VER" = "$VERSION" ]; then
                pass "Frontend version ($FRONTEND_VER) consistent with release $VERSION"
            else
                fail "Frontend version ($FRONTEND_VER) differs from release $VERSION"
            fi
        fi
    fi

    if [ -f "frontend/package-lock.json" ]; then
        if command -v jq > /dev/null 2>&1; then
            LOCKFILE_VER=$(jq -r '.version // empty' frontend/package-lock.json)
        else
            LOCKFILE_VER=$(grep -m1 '"version"' frontend/package-lock.json \
                | sed 's/.*: *"\(.*\)".*/\1/')
        fi
        if [ -n "${LOCKFILE_VER:-}" ] && [ -n "${FRONTEND_VER:-}" ]; then
            if [ "$LOCKFILE_VER" = "$FRONTEND_VER" ]; then
                pass "package-lock.json version ($LOCKFILE_VER) matches package.json"
            else
                fail "package-lock.json version ($LOCKFILE_VER) differs from package.json ($FRONTEND_VER)"
            fi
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
