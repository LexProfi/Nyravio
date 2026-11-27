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
# Infrastructure test suite — validates CI scripts, linting, and secret
# scanning using temporary git repositories and controlled test cases.
#
# Usage:
#   test-infrastructure.sh           — run all tests
#   test-infrastructure.sh --quick   — skip slow tests (gitleaks full scan)
#
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

QUICK="${1:-}"
PASS=0
FAIL=0
SKIP=0

pass() { PASS=$((PASS + 1)); echo "  PASS: $1"; }
fail() { FAIL=$((FAIL + 1)); echo "  FAIL: $1"; }
skip() { SKIP=$((SKIP + 1)); echo "  SKIP: $1"; }

cleanup_dirs=()
make_temp_repo() {
    local d
    d=$(mktemp -d)
    cleanup_dirs+=("$d")
    git -C "$d" init -q
    git -C "$d" config user.name "Test"
    git -C "$d" config user.email "test@example.com"
    echo "$d"
}

cleanup() {
    for d in "${cleanup_dirs[@]}"; do
        rm -rf "$d"
    done
}
trap cleanup EXIT

echo "═══════════════════════════════════════════════"
echo " Nyravio Infrastructure Test Suite"
echo "═══════════════════════════════════════════════"
echo ""

# ── 1. safety-check.sh tests ──
echo "── safety-check.sh ──"

# 1a. Allowed file passes
REPO=$(make_temp_repo)
echo "example" > "$REPO/.env.example"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    pass ".env.example allowed"
else
    fail ".env.example should be allowed"
fi

# 1b. Root .env blocked
REPO=$(make_temp_repo)
echo "secret" > "$REPO/.env"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Root .env should be blocked"
else
    pass "Root .env blocked"
fi

# 1c. Nested .env blocked (DEF-05 regression test)
REPO=$(make_temp_repo)
mkdir -p "$REPO/subdir"
echo "secret" > "$REPO/subdir/.env.local"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Nested .env.local should be blocked"
else
    pass "Nested .env.local blocked (DEF-05)"
fi

# 1d. Nested .internal/ blocked (DEF-05 regression test)
REPO=$(make_temp_repo)
mkdir -p "$REPO/sub/.internal"
echo "private" > "$REPO/sub/.internal/data"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Nested .internal/ should be blocked"
else
    pass "Nested .internal/ blocked (DEF-05)"
fi

# 1e. Credentials at depth blocked
REPO=$(make_temp_repo)
mkdir -p "$REPO/config/keys"
echo "key" > "$REPO/config/keys/server.pem"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Nested .pem should be blocked"
else
    pass "Nested .pem blocked"
fi

# 1f. CLAUDE.md at depth blocked
REPO=$(make_temp_repo)
mkdir -p "$REPO/sub"
echo "private" > "$REPO/sub/CLAUDE.md"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Nested CLAUDE.md should be blocked"
else
    pass "Nested CLAUDE.md blocked"
fi

# 1g. Root-level 'tools/' directory blocked (Phase 1 directory match)
REPO=$(make_temp_repo)
mkdir -p "$REPO/tools"
echo "script" > "$REPO/tools/helper.sh"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Root tools/ directory should be blocked"
else
    pass "Root tools/ directory blocked (Phase 1 fix)"
fi

# 1h. Clean repo passes
REPO=$(make_temp_repo)
echo "hello" > "$REPO/README.md"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    pass "Clean repo passes safety check"
else
    fail "Clean repo should pass safety check"
fi

# 1i. Unicode filename with blocked extension (NEW-01)
REPO=$(make_temp_repo)
mkdir -p "$REPO/config"
echo "key" > "$REPO/config/certificaté.pem"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Unicode .pem filename should be blocked"
else
    pass "Unicode .pem filename blocked (NEW-01)"
fi

# 1j. Filename with spaces (NEW-01)
REPO=$(make_temp_repo)
mkdir -p "$REPO/docs"
echo "private" > "$REPO/docs/my secret.key"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Filename with spaces (.key) should be blocked"
else
    pass "Filename with spaces blocked (NEW-01)"
fi

# 1k. .local.md at any depth blocked
REPO=$(make_temp_repo)
mkdir -p "$REPO/deep/nested"
echo "private" > "$REPO/deep/nested/CLAUDE.local.md"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Nested .local.md should be blocked"
else
    pass "Nested .local.md blocked"
fi

echo ""

# ── 2. authorship-check.sh tests ──
echo "── authorship-check.sh ──"

# 2a. Clean commits pass
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "clean commit"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    pass "Clean commits pass"
else
    fail "Clean commits should pass"
fi

# 2b. Forbidden co-author detected
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A
git -C "$REPO" commit -qm "$(printf 'feat: add thing\n\nCo-authored-by: Claude <noreply@anthropic.com>')"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    fail "Forbidden co-author should be detected"
else
    pass "Forbidden co-author detected"
fi

# 2c. Case-insensitive matching (GAP-09)
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A
git -C "$REPO" commit -qm "$(printf 'feat: test\n\nCo-authored-by: CLAUDE OPUS <NOREPLY@ANTHROPIC.COM>')"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    fail "Case-insensitive match should detect CLAUDE OPUS"
else
    pass "Case-insensitive forbidden author detected (GAP-09)"
fi

# 2d. Authorized bot passes
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A
git -C "$REPO" commit -qm "$(printf 'chore: bump deps\n\nCo-authored-by: dependabot[bot] <dependabot@github.com>')"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    pass "Authorized bot (dependabot) passes"
else
    fail "Authorized bot (dependabot) should pass"
fi

# 2e. Empty range passes
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" "HEAD..HEAD") > /dev/null 2>&1; then
    pass "Empty range passes"
else
    fail "Empty range should pass"
fi

# 2f. OpenAI co-author detected
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A
git -C "$REPO" commit -qm "$(printf 'feat: test\n\nCo-authored-by: ChatGPT <noreply@openai.com>')"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    fail "OpenAI co-author should be detected"
else
    pass "OpenAI co-author detected"
fi

echo ""

# ── 3. version-check.sh tests ──
echo "── version-check.sh ──"

# 3a. Valid semver
if bash "$SCRIPT_DIR/version-check.sh" "1.2.3" > /dev/null 2>&1; then
    pass "Valid semver 1.2.3"
else
    fail "1.2.3 should be valid semver"
fi

# 3b. Valid prerelease
if bash "$SCRIPT_DIR/version-check.sh" "1.0.0-beta.1" > /dev/null 2>&1; then
    pass "Valid prerelease 1.0.0-beta.1"
else
    fail "1.0.0-beta.1 should be valid"
fi

# 3c. Invalid: leading zero
if bash "$SCRIPT_DIR/version-check.sh" "01.0.0" > /dev/null 2>&1; then
    fail "01.0.0 should be invalid"
else
    pass "Invalid semver rejected: 01.0.0"
fi

# 3d. Invalid: build metadata
if bash "$SCRIPT_DIR/version-check.sh" "1.0.0+build" > /dev/null 2>&1; then
    fail "Build metadata should be rejected"
else
    pass "Build metadata rejected: 1.0.0+build"
fi

# 3e. Invalid: not semver
if bash "$SCRIPT_DIR/version-check.sh" "v1.0" > /dev/null 2>&1; then
    fail "v1.0 should be invalid"
else
    pass "Invalid format rejected: v1.0"
fi

# 3f. Valid: 0.0.1 (current project version)
if bash "$SCRIPT_DIR/version-check.sh" "0.0.1" > /dev/null 2>&1; then
    pass "Valid semver 0.0.1"
else
    fail "0.0.1 should be valid semver"
fi

# 3g. Release mode: cross-source consistency (uses actual repo)
# version-check --release requires git repo context; test format-only here
if bash "$SCRIPT_DIR/version-check.sh" "0.0.0-rc.1" > /dev/null 2>&1; then
    pass "Valid prerelease 0.0.0-rc.1"
else
    fail "0.0.0-rc.1 should be valid"
fi

echo ""

# ── 4. shellcheck ──
echo "── shellcheck ──"

if command -v shellcheck > /dev/null 2>&1; then
    SHELL_SCRIPTS=$(find "$SCRIPT_DIR" -name '*.sh' -type f)
    SC_FAIL=0
    while IFS= read -r script; do
        if ! shellcheck -S warning "$script" > /dev/null 2>&1; then
            fail "shellcheck: $(basename "$script")"
            SC_FAIL=1
        fi
    done <<< "$SHELL_SCRIPTS"
    if [ "$SC_FAIL" -eq 0 ]; then
        pass "shellcheck: all CI scripts clean"
    fi
else
    skip "shellcheck not installed"
fi

echo ""

# ── 5. actionlint ──
echo "── actionlint ──"

if command -v actionlint > /dev/null 2>&1; then
    WORKFLOW_DIR="$REPO_ROOT/.github/workflows"
    if [ -d "$WORKFLOW_DIR" ]; then
        # Capture actionlint output and exit code separately
        AL_EXIT=0
        AL_OUTPUT=$(actionlint "$WORKFLOW_DIR"/*.yml 2>&1) || AL_EXIT=$?

        if [ "$AL_EXIT" -eq 0 ]; then
            pass "actionlint: all workflows clean"
        else
            # Count total error headers (lines starting with file paths)
            # Known FP: ports[5432] integer key → "property access of object must be type of string"
            AL_TOTAL=$(echo "$AL_OUTPUT" | grep -cE '^\.' || true)
            AL_FP=$(echo "$AL_OUTPUT" | grep -c 'property access of object must be type of string' || true)
            AL_REAL=$((AL_TOTAL - AL_FP))
            if [ "$AL_REAL" -le 0 ]; then
                pass "actionlint: all workflows clean (known false-positives excluded)"
            else
                fail "actionlint: $AL_REAL issue(s) found"
                echo "$AL_OUTPUT" | grep -v 'property access of object must be type of string' \
                    | grep -vE '^\s*\||^\s*$|ports\[5432\]|\^~' | head -20
            fi
        fi
    else
        skip "No .github/workflows directory"
    fi
else
    skip "actionlint not installed"
fi

echo ""

# ── 6. gitleaks full scan ──
echo "── gitleaks ──"

if [ "$QUICK" = "--quick" ]; then
    skip "gitleaks full scan (--quick mode)"
elif command -v gitleaks > /dev/null 2>&1; then
    if gitleaks detect --source "$REPO_ROOT" --no-banner --redact --exit-code 1 > /dev/null 2>&1; then
        pass "gitleaks: no secrets in full history"
    else
        fail "gitleaks: secrets detected in repository"
    fi
else
    skip "gitleaks not installed"
fi

echo ""

# ── Summary ──
echo "═══════════════════════════════════════════════"
echo " Results: $PASS passed, $FAIL failed, $SKIP skipped"
echo "═══════════════════════════════════════════════"

if [ "$FAIL" -gt 0 ]; then
    exit 1
fi
