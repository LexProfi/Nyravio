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

QUICK=""
STRICT="false"
for arg in "$@"; do
    case "$arg" in
        --quick)  QUICK="--quick" ;;
        --strict) STRICT="true" ;;
    esac
done
PASS=0
FAIL=0
SKIP=0

pass() { PASS=$((PASS + 1)); echo "  PASS: $1"; }
fail() { FAIL=$((FAIL + 1)); echo "  FAIL: $1"; }
skip() { SKIP=$((SKIP + 1)); echo "  SKIP: $1"; }

# Single base temp directory — avoids the subshell array propagation bug.
# All temp repos are created inside TEST_BASE and cleaned up together.
TEST_BASE=$(mktemp -d)
trap 'rm -rf "$TEST_BASE"' EXIT

make_temp_repo() {
    local d
    d=$(mktemp -d "$TEST_BASE/repo-XXXXXX")
    git -C "$d" init -q
    git -C "$d" config user.name "Test"
    git -C "$d" config user.email "test@example.com"
    echo "$d"
}

echo "═══════════════════════════════════════════════"
echo " Nyravio Infrastructure Test Suite"
echo "═══════════════════════════════════════════════"
echo ""

# ══════════════════════════════════════════════════
# 1. safety-check.sh tests
# ══════════════════════════════════════════════════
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

# 1c. Nested .env blocked (DEF-05)
REPO=$(make_temp_repo)
mkdir -p "$REPO/subdir"
echo "secret" > "$REPO/subdir/.env.local"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Nested .env.local should be blocked"
else
    pass "Nested .env.local blocked (DEF-05)"
fi

# 1d. Nested .internal/ blocked (DEF-05)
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

# 1g. Root-level 'tools/' directory blocked
REPO=$(make_temp_repo)
mkdir -p "$REPO/tools"
echo "script" > "$REPO/tools/helper.sh"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Root tools/ directory should be blocked"
else
    pass "Root tools/ directory blocked"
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

# 1l. REG-01: safety-check must fail outside git repo
NON_GIT_DIR=$(mktemp -d "$TEST_BASE/non-git-XXXXXX")
if (cd "$NON_GIT_DIR" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "safety-check.sh should fail outside git repo (REG-01)"
else
    pass "safety-check.sh fails outside git repo (REG-01)"
fi

# 1m. credentials.json at depth blocked
REPO=$(make_temp_repo)
mkdir -p "$REPO/config/deploy"
echo '{"key":"secret"}' > "$REPO/config/deploy/credentials.json"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Nested credentials.json should be blocked"
else
    pass "Nested credentials.json blocked"
fi

# 1n. secrets.yaml at depth blocked
REPO=$(make_temp_repo)
mkdir -p "$REPO/config/deploy"
echo "password: secret" > "$REPO/config/deploy/secrets.yaml"
git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
if (cd "$REPO" && bash "$SCRIPT_DIR/safety-check.sh") > /dev/null 2>&1; then
    fail "Nested secrets.yaml should be blocked"
else
    pass "Nested secrets.yaml blocked"
fi

echo ""

# ══════════════════════════════════════════════════
# 2. authorship-check.sh tests
# ══════════════════════════════════════════════════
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

# 2g. Legitimate human co-author passes
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A
git -C "$REPO" commit -qm "$(printf 'feat: pair programming\n\nCo-authored-by: Jane Doe <jane@example.com>')"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    pass "Legitimate human co-author passes"
else
    fail "Legitimate human co-author should pass"
fi

# 2h. Bot + AI combo: authorized bot with forbidden AI co-author → FAIL (GAP-09)
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A
git -C "$REPO" commit -qm "$(printf 'chore: bump deps\n\nCo-authored-by: dependabot[bot] <dependabot@github.com>\nCo-authored-by: Claude <noreply@anthropic.com>')"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    fail "Bot+AI combo should be detected as forbidden"
else
    pass "Bot+AI combo co-author detected (GAP-09)"
fi

# 2i. Forbidden committer identity detected (FIX-11)
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A
GIT_COMMITTER_NAME="Claude" GIT_COMMITTER_EMAIL="noreply@anthropic.com" \
    git -C "$REPO" commit -qm "feat: clean author, bad committer"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    fail "Forbidden committer identity should be detected (FIX-11)"
else
    pass "Forbidden committer identity detected (FIX-11)"
fi

# 2j. Clean committer passes (FIX-11)
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A
GIT_COMMITTER_NAME="Human Dev" GIT_COMMITTER_EMAIL="dev@example.com" \
    git -C "$REPO" commit -qm "feat: clean author and committer"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    pass "Clean committer passes (FIX-11)"
else
    fail "Clean committer should pass (FIX-11)"
fi

# 2k. Copilot committer detected (FIX-11)
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A
GIT_COMMITTER_NAME="GitHub Copilot" GIT_COMMITTER_EMAIL="copilot@github.com" \
    git -C "$REPO" commit -qm "feat: copilot as committer"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    fail "Copilot committer should be detected (FIX-11)"
else
    pass "Copilot committer detected (FIX-11)"
fi

# 2l. Forbidden author identity detected (--author override)
REPO=$(make_temp_repo)
echo "code" > "$REPO/file.txt"
git -C "$REPO" add -A
git -C "$REPO" commit -qm "feat: ai-authored commit" \
    --author="ChatGPT <noreply@openai.com>"
if (cd "$REPO" && bash "$SCRIPT_DIR/authorship-check.sh" --all) > /dev/null 2>&1; then
    fail "Forbidden author identity should be detected"
else
    pass "Forbidden author identity (--author override) detected"
fi

echo ""

# ══════════════════════════════════════════════════
# 3. version-check.sh tests
# ══════════════════════════════════════════════════
echo "── version-check.sh ──"

# 3a–3e: Format-only tests
if bash "$SCRIPT_DIR/version-check.sh" "1.2.3" > /dev/null 2>&1; then
    pass "Valid semver 1.2.3"
else
    fail "1.2.3 should be valid semver"
fi

if bash "$SCRIPT_DIR/version-check.sh" "1.0.0-beta.1" > /dev/null 2>&1; then
    pass "Valid prerelease 1.0.0-beta.1"
else
    fail "1.0.0-beta.1 should be valid"
fi

if bash "$SCRIPT_DIR/version-check.sh" "01.0.0" > /dev/null 2>&1; then
    fail "01.0.0 should be invalid"
else
    pass "Invalid semver rejected: 01.0.0"
fi

if bash "$SCRIPT_DIR/version-check.sh" "1.0.0+build" > /dev/null 2>&1; then
    fail "Build metadata should be rejected"
else
    pass "Build metadata rejected: 1.0.0+build"
fi

if bash "$SCRIPT_DIR/version-check.sh" "v1.0" > /dev/null 2>&1; then
    fail "v1.0 should be invalid"
else
    pass "Invalid format rejected: v1.0"
fi

if bash "$SCRIPT_DIR/version-check.sh" "0.0.1" > /dev/null 2>&1; then
    pass "Valid semver 0.0.1"
else
    fail "0.0.1 should be valid semver"
fi

# 3q. Prerelease with leading zero in numeric identifier fails
if bash "$SCRIPT_DIR/version-check.sh" "1.0.0-beta.01" > /dev/null 2>&1; then
    fail "Prerelease leading zero 1.0.0-beta.01 should be invalid"
else
    pass "Prerelease leading zero rejected: 1.0.0-beta.01"
fi

# 3r. Empty version string rejected
if bash "$SCRIPT_DIR/version-check.sh" "" > /dev/null 2>&1; then
    fail "Empty version string should be rejected"
else
    pass "Empty version string rejected"
fi

# 3t. Boundary: 0.0.0 is valid semver
if bash "$SCRIPT_DIR/version-check.sh" "0.0.0" > /dev/null 2>&1; then
    pass "Valid semver 0.0.0"
else
    fail "0.0.0 should be valid semver"
fi

# 3f–3n: Release consistency tests (--release mode)
if command -v jq > /dev/null 2>&1; then

    # Helper: create mock gradlew that handles both override and default version.
    # Usage: make_mock_gradlew <dir> [default_version]
    # With -PreleaseVersion=X: returns X. Without: returns default_version.
    make_mock_gradlew() {
        local dir="$1" default_ver="${2:-0.0.1-SNAPSHOT}"
        cat > "$dir/gradlew" <<GWEOF
#!/bin/bash
HAS_OVERRIDE=false
for arg in "\$@"; do
    case "\$arg" in -PreleaseVersion=*) echo "\${arg#-PreleaseVersion=}"; HAS_OVERRIDE=true;; esac
done
if [ "\$HAS_OVERRIDE" = "false" ]; then echo "$default_ver"; fi
GWEOF
        chmod +x "$dir/gradlew"
    }

    # 3f. Matching versions pass release check
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    echo 'version = "1.0.0"' > "$REPO/backend/build.gradle.kts"
    make_mock_gradlew "$REPO/backend"
    echo '{"version":"1.0.0"}' > "$REPO/frontend/package.json"
    echo '{"version":"1.0.0","packages":{"":{"version":"1.0.0"}}}' > "$REPO/frontend/package-lock.json"
    printf '## [1.0.0]\n\nInitial release\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        pass "Matching versions pass release check"
    else
        fail "Matching versions should pass release check"
    fi

    # 3g. Backend SNAPSHOT matches release
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    echo 'version = "1.0.0-SNAPSHOT"' > "$REPO/backend/build.gradle.kts"
    # Mock gradlew returns the release version (like real Gradle with -PreleaseVersion)
    make_mock_gradlew "$REPO/backend"
    echo '{"version":"1.0.0"}' > "$REPO/frontend/package.json"
    echo '{"version":"1.0.0","packages":{"":{"version":"1.0.0"}}}' > "$REPO/frontend/package-lock.json"
    printf '## [1.0.0]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        pass "Backend SNAPSHOT matches release version"
    else
        fail "Backend SNAPSHOT should match release version"
    fi

    # 3h. Backend version mismatch fails
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    echo 'version = "0.9.0"' > "$REPO/backend/build.gradle.kts"
    # Mock gradlew always returns "0.9.0" regardless of override — triggers mismatch
    cat > "$REPO/backend/gradlew" <<'GWEOF'
#!/bin/bash
echo "0.9.0"
GWEOF
    chmod +x "$REPO/backend/gradlew"
    echo '{"version":"1.0.0"}' > "$REPO/frontend/package.json"
    echo '{"version":"1.0.0","packages":{"":{"version":"1.0.0"}}}' > "$REPO/frontend/package-lock.json"
    printf '## [1.0.0]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        fail "Backend version mismatch should fail"
    else
        pass "Backend version mismatch fails"
    fi

    # 3i. Frontend version mismatch fails
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    echo 'version = "1.0.0"' > "$REPO/backend/build.gradle.kts"
    make_mock_gradlew "$REPO/backend"
    echo '{"version":"0.9.0"}' > "$REPO/frontend/package.json"
    echo '{"version":"0.9.0","packages":{"":{"version":"0.9.0"}}}' > "$REPO/frontend/package-lock.json"
    printf '## [1.0.0]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        fail "Frontend version mismatch should fail"
    else
        pass "Frontend version mismatch fails"
    fi

    # 3j. Lockfile mismatch fails
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    echo 'version = "1.0.0"' > "$REPO/backend/build.gradle.kts"
    make_mock_gradlew "$REPO/backend"
    echo '{"version":"1.0.0"}' > "$REPO/frontend/package.json"
    echo '{"version":"0.9.0","packages":{"":{"version":"0.9.0"}}}' > "$REPO/frontend/package-lock.json"
    printf '## [1.0.0]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        fail "Lockfile version mismatch should fail"
    else
        pass "Lockfile version mismatch fails"
    fi

    # 3k. Missing backend/build.gradle.kts fails
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/frontend"
    echo '{"version":"1.0.0"}' > "$REPO/frontend/package.json"
    echo '{"version":"1.0.0","packages":{"":{"version":"1.0.0"}}}' > "$REPO/frontend/package-lock.json"
    printf '## [1.0.0]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        fail "Missing backend should fail"
    else
        pass "Missing backend/build.gradle.kts fails"
    fi

    # 3l. Missing frontend/package.json fails
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend"
    echo 'version = "1.0.0"' > "$REPO/backend/build.gradle.kts"
    make_mock_gradlew "$REPO/backend"
    printf '## [1.0.0]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        fail "Missing frontend should fail"
    else
        pass "Missing frontend/package.json fails"
    fi

    # 3m. Missing CHANGELOG.md fails
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    echo 'version = "1.0.0"' > "$REPO/backend/build.gradle.kts"
    make_mock_gradlew "$REPO/backend"
    echo '{"version":"1.0.0"}' > "$REPO/frontend/package.json"
    echo '{"version":"1.0.0","packages":{"":{"version":"1.0.0"}}}' > "$REPO/frontend/package-lock.json"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        fail "Missing CHANGELOG should fail"
    else
        pass "Missing CHANGELOG.md fails"
    fi

    # 3n. Missing version field in JSON fails
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    echo 'version = "1.0.0"' > "$REPO/backend/build.gradle.kts"
    make_mock_gradlew "$REPO/backend"
    echo '{"name":"nyravio"}' > "$REPO/frontend/package.json"
    echo '{"name":"nyravio"}' > "$REPO/frontend/package-lock.json"
    printf '## [1.0.0]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        fail "Missing JSON version field should fail"
    else
        pass "Missing JSON version field fails"
    fi

    # 3o. Missing packages[""].version fails (GAP-01)
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    echo 'version = "1.0.0"' > "$REPO/backend/build.gradle.kts"
    make_mock_gradlew "$REPO/backend"
    echo '{"version":"1.0.0"}' > "$REPO/frontend/package.json"
    echo '{"version":"1.0.0","packages":{}}' > "$REPO/frontend/package-lock.json"
    printf '## [1.0.0]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        fail "Missing packages[\"\"].version should fail"
    else
        pass "Missing packages[\"\"].version fails (GAP-01)"
    fi

    # 3p. Empty lockfile root version fails
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    echo 'version = "1.0.0"' > "$REPO/backend/build.gradle.kts"
    make_mock_gradlew "$REPO/backend"
    echo '{"version":"1.0.0"}' > "$REPO/frontend/package.json"
    echo '{"packages":{"":{"version":"1.0.0"}}}' > "$REPO/frontend/package-lock.json"
    printf '## [1.0.0]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        fail "Missing lockfile root version should fail"
    else
        pass "Missing lockfile root version fails"
    fi

    # 3s. Lockfile packages[""].version as empty string fails
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    echo 'version = "1.0.0"' > "$REPO/backend/build.gradle.kts"
    make_mock_gradlew "$REPO/backend"
    echo '{"version":"1.0.0"}' > "$REPO/frontend/package.json"
    echo '{"version":"1.0.0","packages":{"":{"version":""}}}' > "$REPO/frontend/package-lock.json"
    printf '## [1.0.0]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "1.0.0" --release) > /dev/null 2>&1; then
        fail "Empty packages[\"\"].version string should fail"
    else
        pass "Empty packages[\"\"].version string fails"
    fi

    # 3t. FR-03: Gradle printVersion is the only authoritative version source.
    # Uses a mock gradlew that returns the expected version.
    REPO=$(make_temp_repo)
    mkdir -p "$REPO/backend" "$REPO/frontend"
    cat > "$REPO/backend/build.gradle.kts" <<'GRADLEOF'
version = findProperty("releaseVersion")?.toString() ?: "0.0.1-SNAPSHOT"
GRADLEOF
    make_mock_gradlew "$REPO/backend" "0.0.1-SNAPSHOT"
    echo '{"version":"0.0.1"}' > "$REPO/frontend/package.json"
    echo '{"version":"0.0.1","packages":{"":{"version":"0.0.1"}}}' > "$REPO/frontend/package-lock.json"
    printf '## [0.0.1]\n\nRelease\n' > "$REPO/CHANGELOG.md"
    git -C "$REPO" add -A && git -C "$REPO" commit -qm "init"
    if (cd "$REPO" && bash "$SCRIPT_DIR/version-check.sh" "0.0.1" --release) > /dev/null 2>&1; then
        pass "Gradle printVersion resolves version correctly"
    else
        fail "Gradle printVersion should resolve 0.0.1 from mock gradlew"
    fi

    # 3t2. FR-03: No regex fallback — Gradle failure is a hard failure.
    REPO2=$(make_temp_repo)
    mkdir -p "$REPO2/backend" "$REPO2/frontend"
    cat > "$REPO2/backend/build.gradle.kts" <<'GRADLEOF'
version = findProperty("releaseVersion")?.toString() ?: "0.0.1-SNAPSHOT"
GRADLEOF
    # No gradlew, no gradle — should fail
    echo '{"version":"0.0.1"}' > "$REPO2/frontend/package.json"
    echo '{"version":"0.0.1","packages":{"":{"version":"0.0.1"}}}' > "$REPO2/frontend/package-lock.json"
    printf '## [0.0.1]\n\nRelease\n' > "$REPO2/CHANGELOG.md"
    git -C "$REPO2" add -A && git -C "$REPO2" commit -qm "init"
    if (cd "$REPO2" && bash "$SCRIPT_DIR/version-check.sh" "0.0.1" --release) > /dev/null 2>&1; then
        fail "version-check.sh should fail without Gradle (no regex fallback)"
    else
        pass "No regex fallback: Gradle failure is hard failure"
    fi

else
    if [ "$STRICT" = "true" ]; then
        fail "jq not installed (required in --strict mode for release consistency tests)"
    else
        skip "jq not installed — release consistency tests skipped"
    fi
fi

echo ""

# ══════════════════════════════════════════════════
# 4. shellcheck
# ══════════════════════════════════════════════════
echo "── shellcheck ──"

if command -v shellcheck > /dev/null 2>&1; then
    SC_FAIL=0
    while IFS= read -r script; do
        if ! shellcheck -S warning "$script" > /dev/null 2>&1; then
            fail "shellcheck: $(basename "$script")"
            SC_FAIL=1
        fi
    done < <(find "$SCRIPT_DIR" -name '*.sh' -type f)
    if [ "$SC_FAIL" -eq 0 ]; then
        pass "shellcheck: all CI scripts clean"
    fi
else
    if [ "$STRICT" = "true" ]; then
        fail "shellcheck not installed (required in --strict mode)"
    else
        skip "shellcheck not installed"
    fi
fi

echo ""

# ══════════════════════════════════════════════════
# 5. actionlint
# ══════════════════════════════════════════════════
echo "── actionlint ──"

if command -v actionlint > /dev/null 2>&1; then
    WORKFLOW_DIR="$REPO_ROOT/.github/workflows"
    if [ -d "$WORKFLOW_DIR" ]; then
        # Use -ignore to suppress confirmed actionlint false-positives:
        # 1. ports[5432] integer key is valid GitHub Actions syntax but
        #    actionlint reports "property access of object must be type of string".
        # 2. SC2153 (info-level): shellcheck flags GHA env: vars as "possible
        #    misspelling" because it cannot see the YAML env: block. These are
        #    not warnings/errors — just informational messages that actionlint
        #    surfaces from its embedded shellcheck.
        # 3. SC2129 (style-level): "Consider using { cmd1; cmd2; } >> file".
        #    Style suggestion for grouping redirects. Not a correctness issue.
        AL_EXIT=0
        AL_OUTPUT=$(actionlint \
            -ignore 'property access of object must be type of string but got "number"' \
            -ignore 'SC2153' \
            -ignore 'SC2129' \
            "$WORKFLOW_DIR"/*.yml 2>&1) || AL_EXIT=$?

        if [ "$AL_EXIT" -eq 0 ]; then
            pass "actionlint: all workflows clean"
        else
            fail "actionlint: issues found (exit code $AL_EXIT)"
            echo "$AL_OUTPUT" | head -30
        fi

        # 5b. Verify suppressed FP does not hide real errors (NEW-02)
        BROKEN_WF="$TEST_BASE/broken-workflow.yml"
        cat > "$BROKEN_WF" <<'ENDWF'
name: test
on: push
jobs:
  build:
    runs-on: ubuntu-latest
    services:
      db:
        image: postgres
        ports:
          - 5432/tcp
    steps:
      - run: echo ${{ env.OK == }}
      - run: echo ${{ job.services.db.ports[5432] }}
ENDWF
        AL_RC=0
        actionlint \
            -ignore 'property access of object must be type of string but got "number"' \
            -ignore 'SC2153' \
            "$BROKEN_WF" > /dev/null 2>&1 || AL_RC=$?
        if [ "$AL_RC" -ne 0 ]; then
            pass "actionlint: suppressed FP does not hide real errors (NEW-02)"
        else
            fail "actionlint: real error should still be caught with FP suppressed"
        fi
    else
        if [ "$STRICT" = "true" ]; then
            fail "No .github/workflows directory (required in --strict mode)"
        else
            skip "No .github/workflows directory"
        fi
    fi
else
    if [ "$STRICT" = "true" ]; then
        fail "actionlint not installed (required in --strict mode)"
    else
        skip "actionlint not installed"
    fi
fi

echo ""

# ══════════════════════════════════════════════════
# 6. gitleaks full scan
# ══════════════════════════════════════════════════
echo "── gitleaks ──"

if [ "$QUICK" = "--quick" ]; then
    skip "gitleaks full scan (covered by separate CI job)"
elif command -v gitleaks > /dev/null 2>&1; then
    if gitleaks detect --source "$REPO_ROOT" --no-banner --redact --exit-code 1 > /dev/null 2>&1; then
        pass "gitleaks: no secrets in full history"
    else
        fail "gitleaks: secrets detected in repository"
    fi
else
    if [ "$STRICT" = "true" ]; then
        fail "gitleaks not installed (required in --strict mode)"
    else
        skip "gitleaks not installed"
    fi
fi

echo ""

# ══════════════════════════════════════════════════
# 7. Shared CI script validation
# ══════════════════════════════════════════════════
echo "── shared CI scripts ──"

# 7a. validate-sbom.sh: valid SBOM passes
SBOM_TEST_DIR=$(mktemp -d)
cat > "$SBOM_TEST_DIR/valid.cdx.json" <<'SBOM'
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "version": 1,
  "metadata": {"component": {"type": "application", "name": "test-app", "version": "1.0.0"}},
  "components": [{"type": "library", "name": "dep-a", "version": "2.0"}]
}
SBOM

if bash "$REPO_ROOT/scripts/ci/validate-sbom.sh" "$SBOM_TEST_DIR/valid.cdx.json" > /dev/null 2>&1; then
    pass "validate-sbom.sh: valid SBOM passes"
else
    fail "validate-sbom.sh: valid SBOM should pass"
fi

# 7b. validate-sbom.sh: invalid bomFormat fails
cat > "$SBOM_TEST_DIR/bad-format.cdx.json" <<'SBOM'
{
  "bomFormat": "SPDX",
  "specVersion": "1.5",
  "metadata": {"component": {"name": "test-app"}},
  "components": [{"type": "library", "name": "dep-a"}]
}
SBOM

if ! bash "$REPO_ROOT/scripts/ci/validate-sbom.sh" "$SBOM_TEST_DIR/bad-format.cdx.json" > /dev/null 2>&1; then
    pass "validate-sbom.sh: invalid bomFormat rejected"
else
    fail "validate-sbom.sh: invalid bomFormat should be rejected"
fi

# 7c. validate-sbom.sh: components as string fails (jq bypass)
cat > "$SBOM_TEST_DIR/string-comp.cdx.json" <<'SBOM'
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "metadata": {"component": {"name": "test-app"}},
  "components": "not-an-array"
}
SBOM

if ! bash "$REPO_ROOT/scripts/ci/validate-sbom.sh" "$SBOM_TEST_DIR/string-comp.cdx.json" > /dev/null 2>&1; then
    pass "validate-sbom.sh: string components rejected (jq bypass)"
else
    fail "validate-sbom.sh: string components should be rejected"
fi

# 7d. validate-sbom.sh: boolean metadata name fails (jq bypass)
cat > "$SBOM_TEST_DIR/bool-name.cdx.json" <<'SBOM'
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "metadata": {"component": {"name": true}},
  "components": [{"type": "library", "name": "dep-a"}]
}
SBOM

if ! bash "$REPO_ROOT/scripts/ci/validate-sbom.sh" "$SBOM_TEST_DIR/bool-name.cdx.json" > /dev/null 2>&1; then
    pass "validate-sbom.sh: boolean metadata name rejected (jq bypass)"
else
    fail "validate-sbom.sh: boolean metadata name should be rejected"
fi

# 7e–7j: validate-release-assets.sh tests
ASSETS_TEST_DIR=$(mktemp -d)

create_scan_fixture() {
    python3 - "$1" "$REPO_ROOT" <<'PY'
import json, sys
from datetime import datetime, timezone
from pathlib import Path

directory, root = Path(sys.argv[1]), Path(sys.argv[2])
ident = "sha256:" + "a" * 64
refs = {"nyravio": "nyravio:verify", "tika": "apache/tika:3.4.0.0@" + ident,
        "db": "pgvector/pgvector:1.0.0-pg16@" + ident}
for service, ref in refs.items():
    report = {"source": {"target": {"userInput": ref, "repoDigests": [ref.split("@")[0] + "@" + ident]}}, "matches": []}
    (directory / f"grype-{service}.json").write_text(json.dumps(report))
now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
metadata = {"scanner": "Version: 0.122.1", "database": "Built: " + now,
            "scanned_at": now, "candidate_image_id": ident,
            "images": [{"service": service, "image": ref, "image_id": ident} for service, ref in refs.items()]}
(directory / "grype-metadata.json").write_text(json.dumps(metadata))
(directory / "deployment-vex.json").write_text('{"schema_version":1,"statements":[]}\n')
PY
    python3 "$REPO_ROOT/scripts/ci/assess-deployment-vulnerabilities.py" "$1" "$1/deployment-vex.json" > /dev/null
}

# Helper: create a valid asset set
create_valid_assets() {
    local dir="$1"
    rm -rf "${dir:?}"/*
    for f in backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json; do
        cat > "$dir/$f" <<SBOM
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "version": 1,
  "metadata": {"component": {"type": "application", "name": "nyravio-${f%%-*}", "version": "1.0.0"}},
  "components": [{"type": "library", "name": "dep-a", "version": "1.0"}]
}
SBOM
    done
    create_scan_fixture "$dir"
    printf '{"schema_version":1,"layers":[],"packages":[]}\n' > "$dir/oci-layer-inventory.json"
    printf 'source fixture\n' > "$dir/oci-corresponding-sources.tar.gz"
    cat > "$dir/release-manifest.json" <<MANIFEST
{
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "orchestration_sha": "def456abc123def456abc123def456abc123abcd",
  "candidate_image_id": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "expected_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
    cd "$dir"
    sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json grype-nyravio.json grype-tika.json grype-db.json grype-metadata.json deployment-assessment.json deployment-vex.json oci-layer-inventory.json oci-corresponding-sources.tar.gz release-manifest.json > SHA256SUMS
    cd - > /dev/null
}

# 7e. validate-release-assets.sh: complete asset set passes
create_valid_assets "$ASSETS_TEST_DIR"
if bash "$REPO_ROOT/scripts/ci/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    pass "validate-release-assets.sh: complete asset set passes"
else
    fail "validate-release-assets.sh: complete asset set should pass"
fi

create_valid_assets "$ASSETS_TEST_DIR"
printf '{"matches":[{"vulnerability":{"severity":"High"}}]}\n' > "$ASSETS_TEST_DIR/grype-tika.json"
(cd "$ASSETS_TEST_DIR" && sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json grype-nyravio.json grype-tika.json grype-db.json grype-metadata.json deployment-assessment.json deployment-vex.json oci-layer-inventory.json oci-corresponding-sources.tar.gz release-manifest.json > SHA256SUMS)
if bash "$REPO_ROOT/scripts/ci/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    fail "validate-release-assets.sh: blocking deployment finding should fail"
else
    pass "validate-release-assets.sh: blocking deployment finding rejected"
fi

# 7f. validate-release-assets.sh: missing SBOM fails
create_valid_assets "$ASSETS_TEST_DIR"
rm "$ASSETS_TEST_DIR/frontend-sbom.cdx.json"
if ! bash "$REPO_ROOT/scripts/ci/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    pass "validate-release-assets.sh: missing SBOM rejected"
else
    fail "validate-release-assets.sh: missing SBOM should be rejected"
fi

# 7g. validate-release-assets.sh: missing SHA256SUMS entry fails
create_valid_assets "$ASSETS_TEST_DIR"
# Remove the manifest entry from SHA256SUMS
grep -v "release-manifest.json" "$ASSETS_TEST_DIR/SHA256SUMS" > "$ASSETS_TEST_DIR/SHA256SUMS.tmp"
mv "$ASSETS_TEST_DIR/SHA256SUMS.tmp" "$ASSETS_TEST_DIR/SHA256SUMS"
if ! bash "$REPO_ROOT/scripts/ci/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    pass "validate-release-assets.sh: missing SHA256SUMS entry rejected"
else
    fail "validate-release-assets.sh: missing SHA256SUMS entry should be rejected"
fi

# 7h. validate-release-assets.sh: duplicate SHA256SUMS entry fails
create_valid_assets "$ASSETS_TEST_DIR"
# Duplicate the first entry
head -1 "$ASSETS_TEST_DIR/SHA256SUMS" >> "$ASSETS_TEST_DIR/SHA256SUMS"
if ! bash "$REPO_ROOT/scripts/ci/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    pass "validate-release-assets.sh: duplicate SHA256SUMS entry rejected"
else
    fail "validate-release-assets.sh: duplicate SHA256SUMS entry should be rejected"
fi

# 7i. validate-release-assets.sh: unexpected file fails
create_valid_assets "$ASSETS_TEST_DIR"
echo "unexpected" > "$ASSETS_TEST_DIR/extra-file.txt"
if ! bash "$REPO_ROOT/scripts/ci/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    pass "validate-release-assets.sh: unexpected file rejected"
else
    fail "validate-release-assets.sh: unexpected file should be rejected"
fi

# 7j. validate-release-assets.sh: path traversal in SHA256SUMS fails
create_valid_assets "$ASSETS_TEST_DIR"
# Inject path traversal entry
echo "deadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeef  ../etc/passwd" >> "$ASSETS_TEST_DIR/SHA256SUMS"
if ! bash "$REPO_ROOT/scripts/ci/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    pass "validate-release-assets.sh: path traversal rejected"
else
    fail "validate-release-assets.sh: path traversal should be rejected"
fi

# 7k. lib-registry.sh: sources without error
if bash -c "source '$REPO_ROOT/scripts/ci/lib-registry.sh' && type check_tag_via_api > /dev/null 2>&1"; then
    pass "lib-registry.sh: sources and exports check_tag_via_api"
else
    fail "lib-registry.sh: should source without error"
fi

# 7l. validate-sbom.sh: missing component type field fails
cat > "$SBOM_TEST_DIR/no-type.cdx.json" <<'SBOM'
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "metadata": {"component": {"name": "test-app"}},
  "components": [{"name": "dep-a", "version": "2.0"}]
}
SBOM

if ! bash "$REPO_ROOT/scripts/ci/validate-sbom.sh" "$SBOM_TEST_DIR/no-type.cdx.json" > /dev/null 2>&1; then
    pass "validate-sbom.sh: missing component type rejected"
else
    fail "validate-sbom.sh: missing component type should be rejected"
fi

# 7m. validate-release-assets.sh: invalid manifest digest format rejected
create_valid_assets "$ASSETS_TEST_DIR"
# Replace manifest with one containing invalid digest (too short)
cat > "$ASSETS_TEST_DIR/release-manifest.json" <<MANIFEST
{
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "orchestration_sha": "def456abc123def456abc123def456abc123abcd",
  "candidate_image_id": "sha256:deadbeef",
  "registry_digest": "sha256:deadbeef",
  "expected_digest": "sha256:deadbeef",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
cd "$ASSETS_TEST_DIR"
sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json grype-nyravio.json grype-tika.json grype-db.json grype-metadata.json deployment-assessment.json deployment-vex.json oci-layer-inventory.json release-manifest.json > SHA256SUMS
cd - > /dev/null
if ! bash "$REPO_ROOT/scripts/ci/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    pass "validate-release-assets.sh: invalid manifest digest rejected"
else
    fail "validate-release-assets.sh: invalid manifest digest should be rejected"
fi

# 7n. validate-release-assets.sh: directory in assets rejected
create_valid_assets "$ASSETS_TEST_DIR"
mkdir -p "$ASSETS_TEST_DIR/subdir"
if ! bash "$REPO_ROOT/scripts/ci/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    pass "validate-release-assets.sh: subdirectory in assets rejected"
else
    fail "validate-release-assets.sh: subdirectory should be rejected"
fi
rmdir "$ASSETS_TEST_DIR/subdir" 2>/dev/null || true

# Cleanup test dirs
rm -rf "$SBOM_TEST_DIR" "$ASSETS_TEST_DIR"

echo ""

# ══════════════════════════════════════════════════
# 8. lib-release.sh tests
# ══════════════════════════════════════════════════
echo "── lib-release.sh ──"

# Source the library for testing
# shellcheck source=lib-release.sh
source "$SCRIPT_DIR/lib-release.sh"

# 8a. compare_semver: GT
if [ "$(compare_semver 2.0.0 1.0.0)" = "GT" ]; then
    pass "compare_semver: 2.0.0 > 1.0.0"
else
    fail "compare_semver: 2.0.0 should be GT 1.0.0"
fi

# 8b. compare_semver: LT
if [ "$(compare_semver 1.0.0 2.0.0)" = "LT" ]; then
    pass "compare_semver: 1.0.0 < 2.0.0"
else
    fail "compare_semver: 1.0.0 should be LT 2.0.0"
fi

# 8c. compare_semver: EQ
if [ "$(compare_semver 1.0.0 1.0.0)" = "EQ" ]; then
    pass "compare_semver: 1.0.0 = 1.0.0"
else
    fail "compare_semver: 1.0.0 should be EQ 1.0.0"
fi

# 8d. compare_semver: release > prerelease
if [ "$(compare_semver 1.0.0 1.0.0-rc.1)" = "GT" ]; then
    pass "compare_semver: 1.0.0 > 1.0.0-rc.1"
else
    fail "compare_semver: 1.0.0 should be GT 1.0.0-rc.1"
fi

# 8e. compare_semver: prerelease ordering
if [ "$(compare_semver 1.0.0-rc.2 1.0.0-rc.1)" = "GT" ]; then
    pass "compare_semver: 1.0.0-rc.2 > 1.0.0-rc.1"
else
    fail "compare_semver: 1.0.0-rc.2 should be GT 1.0.0-rc.1"
fi

# 8f. compare_semver: invalid version → INVALID
if [ "$(compare_semver v1.0.0 1.0.0)" = "INVALID" ]; then
    pass "compare_semver: v-prefixed version → INVALID"
else
    fail "compare_semver: v-prefixed should be INVALID"
fi

# 8g. compare_semver: leading zero → INVALID
if [ "$(compare_semver 01.0.0 1.0.0)" = "INVALID" ]; then
    pass "compare_semver: leading zero → INVALID"
else
    fail "compare_semver: leading zero should be INVALID"
fi

# 8h. compare_semver: build metadata → INVALID
if [ "$(compare_semver 1.0.0+build 1.0.0)" = "INVALID" ]; then
    pass "compare_semver: build metadata → INVALID"
else
    fail "compare_semver: build metadata should be INVALID"
fi

# 8i. compare_semver: empty version → INVALID
if [ "$(compare_semver "" 1.0.0)" = "INVALID" ]; then
    pass "compare_semver: empty → INVALID"
else
    fail "compare_semver: empty should be INVALID"
fi

# 8j. compare_semver: downgrade scenario (spec example)
if [ "$(compare_semver 2.0.5 2.1.0)" = "LT" ]; then
    pass "compare_semver: 2.0.5 < 2.1.0 (downgrade blocked)"
else
    fail "compare_semver: 2.0.5 should be LT 2.1.0"
fi

# 8k. compare_semver: prerelease leading zero in numeric identifier → INVALID
if [ "$(compare_semver 1.0.0-beta.01 1.0.0)" = "INVALID" ]; then
    pass "compare_semver: prerelease leading zero → INVALID"
else
    fail "compare_semver: prerelease leading zero should be INVALID"
fi

# 8l. validate_release_manifest_fields: valid manifest passes
MANIFEST_TEST_DIR=$(mktemp -d "$TEST_BASE/manifest-XXXXXX")
cat > "$MANIFEST_TEST_DIR/valid.json" <<MANIFEST
{
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "orchestration_sha": "abc123def456abc123def456abc123def456abcd",
  "candidate_image_id": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "expected_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
if validate_release_manifest_fields "$MANIFEST_TEST_DIR/valid.json" > /dev/null 2>&1; then
    pass "validate_release_manifest_fields: valid manifest passes"
else
    fail "validate_release_manifest_fields: valid manifest should pass"
fi

# 8m. validate_release_manifest_fields: short digest rejected
cat > "$MANIFEST_TEST_DIR/bad-digest.json" <<MANIFEST
{
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "orchestration_sha": "abc123def456abc123def456abc123def456abcd",
  "candidate_image_id": "sha256:deadbeef",
  "registry_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "expected_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
if ! validate_release_manifest_fields "$MANIFEST_TEST_DIR/bad-digest.json" > /dev/null 2>&1; then
    pass "validate_release_manifest_fields: short digest rejected"
else
    fail "validate_release_manifest_fields: short digest should be rejected"
fi

# 8n. validate_release_manifest_fields: short source_sha rejected
cat > "$MANIFEST_TEST_DIR/bad-sha.json" <<MANIFEST
{
  "version": "1.0.0",
  "source_sha": "abc123",
  "orchestration_sha": "abc123def456abc123def456abc123def456abcd",
  "candidate_image_id": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "expected_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
if ! validate_release_manifest_fields "$MANIFEST_TEST_DIR/bad-sha.json" > /dev/null 2>&1; then
    pass "validate_release_manifest_fields: short source_sha rejected"
else
    fail "validate_release_manifest_fields: short source_sha should be rejected"
fi

# 8o. validate_release_manifest_fields: empty registry_digest rejected
cat > "$MANIFEST_TEST_DIR/empty-digest.json" <<MANIFEST
{
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "orchestration_sha": "abc123def456abc123def456abc123def456abcd",
  "candidate_image_id": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_digest": "",
  "expected_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
if ! validate_release_manifest_fields "$MANIFEST_TEST_DIR/empty-digest.json" > /dev/null 2>&1; then
    pass "validate_release_manifest_fields: empty digest rejected"
else
    fail "validate_release_manifest_fields: empty digest should be rejected"
fi

# 8p. validate_release_manifest_fields: valid manifest with all mandatory fields
cat > "$MANIFEST_TEST_DIR/valid-with-orchsha.json" <<MANIFEST
{
  "schema_version": "1",
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "orchestration_sha": "abc123def456abc123def456abc123def456abcd",
  "candidate_image_id": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "expected_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
if validate_release_manifest_fields "$MANIFEST_TEST_DIR/valid-with-orchsha.json" > /dev/null 2>&1; then
    pass "validate_release_manifest_fields: manifest with all mandatory fields passes"
else
    fail "validate_release_manifest_fields: manifest with all mandatory fields should pass"
fi

# 8p2. validate_release_manifest_fields: missing orchestration_sha rejected
cat > "$MANIFEST_TEST_DIR/no-orchsha.json" <<MANIFEST
{
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "candidate_image_id": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "expected_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
if ! validate_release_manifest_fields "$MANIFEST_TEST_DIR/no-orchsha.json" > /dev/null 2>&1; then
    pass "validate_release_manifest_fields: missing orchestration_sha rejected"
else
    fail "validate_release_manifest_fields: missing orchestration_sha should be rejected"
fi

# 8p3. validate_release_manifest_fields: missing expected_digest rejected
cat > "$MANIFEST_TEST_DIR/no-expected-digest.json" <<MANIFEST
{
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "orchestration_sha": "abc123def456abc123def456abc123def456abcd",
  "candidate_image_id": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
if ! validate_release_manifest_fields "$MANIFEST_TEST_DIR/no-expected-digest.json" > /dev/null 2>&1; then
    pass "validate_release_manifest_fields: missing expected_digest rejected"
else
    fail "validate_release_manifest_fields: missing expected_digest should be rejected"
fi

# 8q. validate_release_manifest_fields: invalid orchestration_sha rejected
cat > "$MANIFEST_TEST_DIR/bad-orchsha.json" <<MANIFEST
{
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "orchestration_sha": "tooshort",
  "candidate_image_id": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "expected_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
if ! validate_release_manifest_fields "$MANIFEST_TEST_DIR/bad-orchsha.json" > /dev/null 2>&1; then
    pass "validate_release_manifest_fields: invalid orchestration_sha rejected"
else
    fail "validate_release_manifest_fields: invalid orchestration_sha should be rejected"
fi

# 8r. validate_release_manifest_fields: mismatched expected/registry digest rejected
cat > "$MANIFEST_TEST_DIR/digest-mismatch.json" <<MANIFEST
{
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "orchestration_sha": "abc123def456abc123def456abc123def456abcd",
  "candidate_image_id": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "expected_digest": "sha256:def456abc123def456abc123def456abc123def456abc123def456abc123abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST
if ! validate_release_manifest_fields "$MANIFEST_TEST_DIR/digest-mismatch.json" > /dev/null 2>&1; then
    pass "validate_release_manifest_fields: mismatched expected/registry digest rejected"
else
    fail "validate_release_manifest_fields: mismatched digests should be rejected"
fi

# 8s. lib-release.sh: sources without error
if bash -c "source '$REPO_ROOT/scripts/ci/lib-release.sh' && type compare_semver > /dev/null 2>&1"; then
    pass "lib-release.sh: sources and exports compare_semver"
else
    fail "lib-release.sh: should source without error"
fi

echo ""

# ══════════════════════════════════════════════════
# 9. Registry, attestation, downgrade guard, draft assets, and validation tests
# ══════════════════════════════════════════════════
echo "── Registry and release function tests (PATH-override mocks) ──"

MOCK_BIN=$(mktemp -d "$TEST_BASE/mock-bin-XXXXXX")

# Source lib-registry.sh and lib-release.sh for function access
source "$REPO_ROOT/scripts/ci/lib-registry.sh"
source "$REPO_ROOT/scripts/ci/lib-release.sh"

# ── check_tag_via_api tests ──

# Helper: create a mock curl that serves controlled responses
# Usage: setup_curl_mock <token_http_code> <token_body> <manifest_http_code> <manifest_body> <manifest_headers> [curl_exit_code]
# If manifest_headers is "AUTO", a correct Docker-Content-Digest header is computed from the body.
setup_curl_mock() {
    local token_http="$1" token_body="$2" manifest_http="$3" manifest_body="$4" manifest_headers="$5" curl_exit="${6:-0}"
    # FIX-02: Auto-compute Docker-Content-Digest from body for tests that need matching digests
    if [ "$manifest_headers" = "AUTO" ]; then
        local body_digest
        body_digest=$(printf '%s\n' "$manifest_body" | sha256sum | awk '{print $1}')
        manifest_headers="Docker-Content-Digest: sha256:${body_digest}"
    fi
    cat > "$MOCK_BIN/curl" <<CURLMOCK
#!/bin/bash
# Track call number via temp file
CALL_FILE="$MOCK_BIN/.curl_call_count"
if [ ! -f "\$CALL_FILE" ]; then echo "0" > "\$CALL_FILE"; fi
CALL=\$(cat "\$CALL_FILE")
CALL=\$((CALL + 1))
echo "\$CALL" > "\$CALL_FILE"

# Parse -o and -D and -w flags
OUTPUT_FILE=""
HEADERS_FILE=""
WRITE_OUT=""
for i in "\$@"; do
    case "\$prev" in
        -o) OUTPUT_FILE="\$i" ;;
        -D) HEADERS_FILE="\$i" ;;
    esac
    if [ "\$i" = "-w" ]; then prev="-w-next"; continue; fi
    if [ "\$prev" = "-w-next" ]; then WRITE_OUT="\$i"; prev=""; continue; fi
    prev="\$i"
done

if [ "\$CALL" -eq 1 ]; then
    # Token exchange call
    [ -n "\$OUTPUT_FILE" ] && echo '$token_body' > "\$OUTPUT_FILE"
    [ "\$WRITE_OUT" = "%{http_code}" ] && printf '%s' '$token_http'
    exit $curl_exit
else
    # Manifest call
    [ -n "\$OUTPUT_FILE" ] && echo '$manifest_body' > "\$OUTPUT_FILE"
    [ -n "\$HEADERS_FILE" ] && printf '%s' '$manifest_headers' > "\$HEADERS_FILE"
    [ "\$WRITE_OUT" = "%{http_code}" ] && printf '%s' '$manifest_http'
    exit 0
fi
CURLMOCK
    chmod +x "$MOCK_BIN/curl"
    rm -f "$MOCK_BIN/.curl_call_count"
}

# 9a. HTTP 200 with valid OCI manifest → EXISTS
setup_curl_mock "200" '{"token":"test-token-value"}' "200" \
    '{"mediaType":"application/vnd.oci.image.manifest.v1+json","schemaVersion":2,"config":{"mediaType":"application/vnd.oci.image.config.v1+json","digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","size":123},"layers":[{"mediaType":"application/vnd.oci.image.rootfs.diff.tar.gzip","digest":"sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","size":456}]}' \
    "AUTO"
export GH_ACTOR="test" GH_TOKEN="test-token"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [[ "$RESULT" == EXISTS:* ]]; then
    pass "check_tag_via_api: valid OCI manifest → EXISTS"
else
    fail "check_tag_via_api: valid OCI manifest should return EXISTS:<digest> (got: $RESULT)"
fi

# 9b. HTTP 200 with arbitrary JSON (no mediaType, no schemaVersion) → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "200" \
    '{"foo":"bar"}' \
    "AUTO"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [[ "$RESULT" == UNKNOWN:* ]]; then
    pass "check_tag_via_api: arbitrary JSON → UNKNOWN"
else
    fail "check_tag_via_api: arbitrary JSON should return UNKNOWN (got: $RESULT)"
fi

# 9c. HTTP 200 without digest header → UNKNOWN:missing_digest_header
setup_curl_mock "200" '{"token":"test-token-value"}' "200" \
    '{"mediaType":"application/vnd.oci.image.manifest.v1+json","schemaVersion":2,"config":{"mediaType":"application/vnd.oci.image.config.v1+json","digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","size":123},"layers":[{"mediaType":"application/vnd.oci.image.rootfs.diff.tar.gzip","digest":"sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","size":456}]}' \
    "Content-Type: application/json"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [[ "$RESULT" == UNKNOWN:* ]]; then
    pass "check_tag_via_api: missing digest header → UNKNOWN"
else
    fail "check_tag_via_api: missing digest header should return UNKNOWN (got: $RESULT)"
fi

# 9d. HTTP 404 with MANIFEST_UNKNOWN → NOT_FOUND
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"MANIFEST_UNKNOWN","message":"manifest unknown"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "NOT_FOUND" ]; then
    pass "check_tag_via_api: 404 MANIFEST_UNKNOWN → NOT_FOUND"
else
    fail "check_tag_via_api: 404 MANIFEST_UNKNOWN should return NOT_FOUND (got: $RESULT)"
fi

# 9e. HTTP 404 with empty errors array → UNKNOWN (fail-closed)
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [[ "$RESULT" == UNKNOWN:* ]]; then
    pass "check_tag_via_api: 404 empty errors → UNKNOWN"
else
    fail "check_tag_via_api: 404 empty errors should return UNKNOWN (got: $RESULT)"
fi

# 9f. HTTP 404 with DENIED code → AUTH_FAILURE
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"DENIED","message":"access denied"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "AUTH_FAILURE" ]; then
    pass "check_tag_via_api: 404 DENIED → AUTH_FAILURE"
else
    fail "check_tag_via_api: 404 DENIED should return AUTH_FAILURE (got: $RESULT)"
fi

# 9g. HTTP 404 with HTML body → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '<html>Not Found</html>' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [[ "$RESULT" == UNKNOWN:* ]]; then
    pass "check_tag_via_api: 404 HTML body → UNKNOWN"
else
    fail "check_tag_via_api: 404 HTML body should return UNKNOWN (got: $RESULT)"
fi

# 9h. HTTP 401 → AUTH_FAILURE
setup_curl_mock "200" '{"token":"test-token-value"}' "401" \
    '{"errors":[{"code":"UNAUTHORIZED"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "AUTH_FAILURE" ]; then
    pass "check_tag_via_api: HTTP 401 → AUTH_FAILURE"
else
    fail "check_tag_via_api: HTTP 401 should return AUTH_FAILURE (got: $RESULT)"
fi

# 9i. HTTP 429 → UNKNOWN:http_429
setup_curl_mock "200" '{"token":"test-token-value"}' "429" \
    '{"errors":[]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:http_429" ]; then
    pass "check_tag_via_api: HTTP 429 → UNKNOWN:http_429"
else
    fail "check_tag_via_api: HTTP 429 should return UNKNOWN:http_429 (got: $RESULT)"
fi

# 9j. HTTP 500 → UNKNOWN:http_500
setup_curl_mock "200" '{"token":"test-token-value"}' "500" \
    'Internal Server Error' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:http_500" ]; then
    pass "check_tag_via_api: HTTP 500 → UNKNOWN:http_500"
else
    fail "check_tag_via_api: HTTP 500 should return UNKNOWN:http_500 (got: $RESULT)"
fi

# 9k. Curl connection failure on manifest → UNKNOWN
cat > "$MOCK_BIN/curl" <<'CURLMOCK'
#!/bin/bash
CALL_FILE="$(dirname "$0")/.curl_call_count"
if [ ! -f "$CALL_FILE" ]; then echo "0" > "$CALL_FILE"; fi
CALL=$(cat "$CALL_FILE")
CALL=$((CALL + 1))
echo "$CALL" > "$CALL_FILE"
OUTPUT_FILE=""
for i in "$@"; do
    [ "$prev" = "-o" ] && OUTPUT_FILE="$i"
    prev="$i"
done
if [ "$CALL" -eq 1 ]; then
    [ -n "$OUTPUT_FILE" ] && echo '{"token":"test-token-value"}' > "$OUTPUT_FILE"
    printf '200'
    exit 0
else
    exit 7
fi
CURLMOCK
chmod +x "$MOCK_BIN/curl"
rm -f "$MOCK_BIN/.curl_call_count"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [[ "$RESULT" == UNKNOWN:manifest_curl_exit_* ]]; then
    pass "check_tag_via_api: curl manifest failure → UNKNOWN:manifest_curl_exit_*"
else
    fail "check_tag_via_api: curl manifest failure should return UNKNOWN:manifest_curl_exit_* (got: $RESULT)"
fi

# 9l. Token exchange curl failure → UNKNOWN
cat > "$MOCK_BIN/curl" <<'CURLMOCK'
#!/bin/bash
exit 6
CURLMOCK
chmod +x "$MOCK_BIN/curl"
rm -f "$MOCK_BIN/.curl_call_count"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [[ "$RESULT" == UNKNOWN:token_exchange_curl_exit_* ]]; then
    pass "check_tag_via_api: token exchange failure → UNKNOWN:token_exchange_curl_exit_*"
else
    fail "check_tag_via_api: token exchange failure should return UNKNOWN (got: $RESULT)"
fi

# 9m. Invalid token JSON → AUTH_FAILURE
setup_curl_mock "200" '{"token":12345}' "200" '' ''
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "AUTH_FAILURE" ]; then
    pass "check_tag_via_api: non-string token → AUTH_FAILURE"
else
    fail "check_tag_via_api: non-string token should return AUTH_FAILURE (got: $RESULT)"
fi

# 9n. HTTP 200 with Docker v2 manifest (no mediaType, schemaVersion=2 with config+layers) → EXISTS
setup_curl_mock "200" '{"token":"test-token-value"}' "200" \
    '{"schemaVersion":2,"config":{"mediaType":"application/vnd.docker.container.image.v1+json","digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","size":123},"layers":[{"mediaType":"application/vnd.docker.image.rootfs.diff.tar.gzip","digest":"sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","size":456}]}' \
    "AUTO"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [[ "$RESULT" == EXISTS:* ]]; then
    pass "check_tag_via_api: schemaVersion=2 with config+layers → EXISTS"
else
    fail "check_tag_via_api: schemaVersion=2 with config+layers should return EXISTS:<digest> (got: $RESULT)"
fi

# 9n2. HTTP 200 with bare schemaVersion=2 (no config descriptor) → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "200" \
    '{"schemaVersion":2}' \
    "AUTO"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:invalid_manifest_body" ]; then
    pass "check_tag_via_api: bare schemaVersion=2 → UNKNOWN:invalid_manifest_body"
else
    fail "check_tag_via_api: bare schemaVersion=2 should return UNKNOWN:invalid_manifest_body (got: $RESULT)"
fi

# 9n2b. HTTP 200 with valid body but invalid digest format (short hash) → UNKNOWN:invalid_digest_format
setup_curl_mock "200" '{"token":"test-token-value"}' "200" \
    '{"mediaType":"application/vnd.oci.image.manifest.v1+json","schemaVersion":2,"config":{"mediaType":"application/vnd.oci.image.config.v1+json","digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","size":123},"layers":[{"mediaType":"application/vnd.oci.image.rootfs.diff.tar.gzip","digest":"sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","size":456}]}' \
    "Docker-Content-Digest: sha256:abc123"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:invalid_digest_format" ]; then
    pass "check_tag_via_api: invalid digest format → UNKNOWN:invalid_digest_format"
else
    fail "check_tag_via_api: invalid digest format should return UNKNOWN:invalid_digest_format (got: $RESULT)"
fi

# 9n2c. HTTP 200 with valid body but forged digest header (mismatch) → UNKNOWN:digest_mismatch
# FIX-02: Manifest bytes verification closes trust boundary gap where registry
# could serve valid manifest with forged Docker-Content-Digest header.
setup_curl_mock "200" '{"token":"test-token-value"}' "200" \
    '{"mediaType":"application/vnd.oci.image.manifest.v1+json","schemaVersion":2,"config":{"mediaType":"application/vnd.oci.image.config.v1+json","digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","size":123},"layers":[{"mediaType":"application/vnd.oci.image.rootfs.diff.tar.gzip","digest":"sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","size":456}]}' \
    "Docker-Content-Digest: sha256:0000000000000000000000000000000000000000000000000000000000000000"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:digest_mismatch" ]; then
    pass "check_tag_via_api: forged digest header → UNKNOWN:digest_mismatch"
else
    fail "check_tag_via_api: forged digest should return UNKNOWN:digest_mismatch (got: $RESULT)"
fi

# 9n2d. HTTP 200 with OCI image index (multi-platform) → EXISTS
setup_curl_mock "200" '{"token":"test-token-value"}' "200" \
    '{"mediaType":"application/vnd.oci.image.index.v1+json","schemaVersion":2,"manifests":[{"mediaType":"application/vnd.oci.image.manifest.v1+json","digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","size":123,"platform":{"architecture":"amd64","os":"linux"}}]}' \
    "AUTO"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [[ "$RESULT" == EXISTS:* ]]; then
    pass "check_tag_via_api: OCI image index (multi-platform) → EXISTS"
else
    fail "check_tag_via_api: OCI image index should return EXISTS:<digest> (got: $RESULT)"
fi

# 9n2e. HTTP 200 with Docker manifest list (multi-platform) → EXISTS
setup_curl_mock "200" '{"token":"test-token-value"}' "200" \
    '{"mediaType":"application/vnd.docker.distribution.manifest.list.v2+json","schemaVersion":2,"manifests":[{"mediaType":"application/vnd.docker.distribution.manifest.v2+json","digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","size":123,"platform":{"architecture":"amd64","os":"linux"}}]}' \
    "AUTO"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [[ "$RESULT" == EXISTS:* ]]; then
    pass "check_tag_via_api: Docker manifest list (multi-platform) → EXISTS"
else
    fail "check_tag_via_api: Docker manifest list should return EXISTS:<digest> (got: $RESULT)"
fi

# 9n2f. Missing credentials → UNKNOWN:missing_credentials
OLD_GH_ACTOR="$GH_ACTOR"
OLD_GH_TOKEN="$GH_TOKEN"
unset GH_ACTOR GH_TOKEN
RESULT=$(check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:missing_credentials" ]; then
    pass "check_tag_via_api: missing credentials → UNKNOWN:missing_credentials"
else
    fail "check_tag_via_api: missing credentials should return UNKNOWN:missing_credentials (got: $RESULT)"
fi
export GH_ACTOR="$OLD_GH_ACTOR" GH_TOKEN="$OLD_GH_TOKEN"

# 9n3. HTTP 404 with DENIED in errors array → AUTH_FAILURE
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"DENIED","message":"access denied"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "AUTH_FAILURE" ]; then
    pass "check_tag_via_api: 404 with DENIED → AUTH_FAILURE"
else
    fail "check_tag_via_api: 404 with DENIED should return AUTH_FAILURE (got: $RESULT)"
fi

# 9n4. HTTP 404 with mixed errors (MANIFEST_UNKNOWN + DENIED) → AUTH_FAILURE (auth takes priority)
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"MANIFEST_UNKNOWN","message":"manifest unknown"},{"code":"DENIED","message":"denied"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "AUTH_FAILURE" ]; then
    pass "check_tag_via_api: 404 with mixed codes (absence+auth) → AUTH_FAILURE"
else
    fail "check_tag_via_api: 404 with mixed codes should return AUTH_FAILURE (got: $RESULT)"
fi

# 9n5. HTTP 404 with unknown error code → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"BLOB_UNKNOWN","message":"blob unknown"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:oci_error_mixed" ]; then
    pass "check_tag_via_api: 404 with unknown code → UNKNOWN:oci_error_mixed"
else
    fail "check_tag_via_api: 404 with unknown code should return UNKNOWN:oci_error_mixed (got: $RESULT)"
fi

# ── AUD-V2-01: OCI 404 edge cases (JSON type preservation) ──
echo ""
echo "── OCI 404 JSON type safety ──"

# 9n6. null code in errors → UNKNOWN (not NOT_FOUND)
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"MANIFEST_UNKNOWN"},{"code":null}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:non_oci_404" ]; then
    pass "check_tag_via_api: 404 with null code → UNKNOWN:non_oci_404"
else
    fail "check_tag_via_api: 404 with null code should be UNKNOWN:non_oci_404 (got: $RESULT)"
fi

# 9n7. empty string code → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":""}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:non_oci_404" ]; then
    pass "check_tag_via_api: 404 with empty code → UNKNOWN:non_oci_404"
else
    fail "check_tag_via_api: 404 with empty code should be UNKNOWN:non_oci_404 (got: $RESULT)"
fi

# 9n8. comma-injected code inside one JSON string → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"MANIFEST_UNKNOWN,NAME_UNKNOWN"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:oci_error_mixed" ]; then
    pass "check_tag_via_api: 404 with comma-injected code → UNKNOWN:oci_error_mixed"
else
    fail "check_tag_via_api: 404 with comma-injected code should be UNKNOWN:oci_error_mixed (got: $RESULT)"
fi

# 9n9. missing code field → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"message":"manifest not found"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:non_oci_404" ]; then
    pass "check_tag_via_api: 404 with missing code → UNKNOWN:non_oci_404"
else
    fail "check_tag_via_api: 404 with missing code should be UNKNOWN:non_oci_404 (got: $RESULT)"
fi

# 9n10. numeric code → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":404}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:non_oci_404" ]; then
    pass "check_tag_via_api: 404 with numeric code → UNKNOWN:non_oci_404"
else
    fail "check_tag_via_api: 404 with numeric code should be UNKNOWN:non_oci_404 (got: $RESULT)"
fi

# 9n11. boolean code → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":true}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:non_oci_404" ]; then
    pass "check_tag_via_api: 404 with boolean code → UNKNOWN:non_oci_404"
else
    fail "check_tag_via_api: 404 with boolean code should be UNKNOWN:non_oci_404 (got: $RESULT)"
fi

# 9n12. non-object error element → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":["MANIFEST_UNKNOWN"]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:non_oci_404" ]; then
    pass "check_tag_via_api: 404 with string element → UNKNOWN:non_oci_404"
else
    fail "check_tag_via_api: 404 with string element should be UNKNOWN:non_oci_404 (got: $RESULT)"
fi

# 9n13. empty errors array → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:non_oci_404" ]; then
    pass "check_tag_via_api: 404 with empty errors array → UNKNOWN:non_oci_404"
else
    fail "check_tag_via_api: 404 with empty errors should be UNKNOWN:non_oci_404 (got: $RESULT)"
fi

# 9n14. errors is not an array → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":"not an array"}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:non_oci_404" ]; then
    pass "check_tag_via_api: 404 with string errors → UNKNOWN:non_oci_404"
else
    fail "check_tag_via_api: 404 with string errors should be UNKNOWN:non_oci_404 (got: $RESULT)"
fi

# 9n15. NAME_UNKNOWN → NOT_FOUND
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"NAME_UNKNOWN","message":"repo not found"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "NOT_FOUND" ]; then
    pass "check_tag_via_api: 404 with NAME_UNKNOWN → NOT_FOUND"
else
    fail "check_tag_via_api: 404 with NAME_UNKNOWN should return NOT_FOUND (got: $RESULT)"
fi

# 9n16. mixed absence codes → NOT_FOUND
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"MANIFEST_UNKNOWN"},{"code":"NAME_UNKNOWN"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "NOT_FOUND" ]; then
    pass "check_tag_via_api: 404 with mixed absence codes → NOT_FOUND"
else
    fail "check_tag_via_api: 404 with mixed absence codes should return NOT_FOUND (got: $RESULT)"
fi

# 9n17. unknown code with MANIFEST_UNKNOWN → UNKNOWN (fail-closed)
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"MANIFEST_UNKNOWN"},{"code":"SIZE_LIMIT_EXCEEDED"}]}' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:oci_error_mixed" ]; then
    pass "check_tag_via_api: 404 with unknown+absence → UNKNOWN:oci_error_mixed"
else
    fail "check_tag_via_api: 404 with unknown+absence should be UNKNOWN:oci_error_mixed (got: $RESULT)"
fi

# 9n18. malformed JSON body → UNKNOWN
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    'not valid json at all' \
    ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:non_oci_404" ]; then
    pass "check_tag_via_api: 404 with malformed JSON → UNKNOWN:non_oci_404"
else
    fail "check_tag_via_api: 404 with malformed JSON should be UNKNOWN:non_oci_404 (got: $RESULT)"
fi

# The HTTP body must be exactly one complete JSON document.
for body in '{"errors":[{"code":"MANIFEST_UNKNOWN"}]} garbage' \
            '{"errors":[{"code":"MANIFEST_UNKNOWN"}]} {}' \
            '{"errors":[{"code":"MANIFEST_UNKNOWN"}]} {"errors":[{"code":"MANIFEST_UNKNOWN"}]}' \
            'null' '[]' ''; do
    setup_curl_mock "200" '{"token":"test-token-value"}' "404" "$body" ""
    RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
    if [ "$RESULT" = "UNKNOWN:non_oci_404" ]; then
        pass "check_tag_via_api: invalid or multiple JSON documents block absence"
    else
        fail "check_tag_via_api: invalid document accepted (got: $RESULT)"
    fi
done
setup_curl_mock "200" '{"token":"test-token-value"} garbage' "404" '{"errors":[{"code":"MANIFEST_UNKNOWN"}]}' ""
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "AUTH_FAILURE" ]; then
    pass "check_tag_via_api: partial token parser output rejected"
else
    fail "check_tag_via_api: malformed token accepted (got: $RESULT)"
fi

# Authenticated 200 must also contain exactly one manifest.
VALID_MULTI_FIXTURE='{"schemaVersion":2,"mediaType":"application/vnd.oci.image.manifest.v1+json","config":{"mediaType":"application/vnd.oci.image.config.v1+json","digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","size":20},"layers":[]}'
setup_curl_mock "200" '{"token":"test-token-value"}' "200" "$VALID_MULTI_FIXTURE $VALID_MULTI_FIXTURE" "AUTO"
RESULT=$(PATH="$MOCK_BIN:$PATH" check_tag_via_api "ghcr.io/test/repo:v1.0.0")
if [ "$RESULT" = "UNKNOWN:invalid_manifest_body" ]; then
    pass "check_tag_via_api: multiple manifests rejected despite matching body digest"
else
    fail "check_tag_via_api: multiple manifests accepted (got: $RESULT)"
fi

# ── classify_github_release_state tests ──
echo ""
echo "── classify_github_release_state tests ──"

# Mock the exact REST endpoints for release pages and tag objects.
RELEASE_TEST_SHA="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
RELEASE_OTHER_SHA="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
setup_gh_release_mock() {
    local exit_code="$1" pages="$2" tag_sha="${3:-$RELEASE_TEST_SHA}"
    cat > "$MOCK_BIN/gh" <<GHMOCK
#!/bin/bash
if [ "\$1" = api ] && [ "\$2" = --paginate ] &&
   [ "\$3" = "repos/test/repo/releases?per_page=100" ]; then
    printf '%s\n' '$pages'
    exit $exit_code
fi
if [ "\$1" = api ] && [ "\$2" = repos/test/repo/git/ref/tags/v1.0.0 ]; then
    echo '{"object":{"type":"commit","sha":"$tag_sha"}}'
    exit 0
fi
exit 99
GHMOCK
    chmod +x "$MOCK_BIN/gh"
}
assert_release_state() {
    local expected="$1" actual
    actual=$(PATH="$MOCK_BIN:$PATH" classify_github_release_state "test/repo" "v1.0.0" "$RELEASE_TEST_SHA")
    if [ "$actual" = "$expected" ]; then
        pass "Release state: $expected"
    else
        fail "Release state: expected $expected, got $actual"
    fi
}
setup_gh_release_mock 0 "[{\"tag_name\":\"v1.0.0\",\"draft\":true,\"prerelease\":false,\"target_commitish\":\"$RELEASE_TEST_SHA\"}]"
assert_release_state DRAFT_SAME_SHA
setup_gh_release_mock 0 "[{\"tag_name\":\"v1.0.0\",\"draft\":true,\"prerelease\":false,\"target_commitish\":\"$RELEASE_OTHER_SHA\"}]"
assert_release_state DRAFT_DIFFERENT_SHA
setup_gh_release_mock 0 '[{"tag_name":"v1.0.0","draft":false,"prerelease":false,"target_commitish":"main"}]'
assert_release_state PUBLISHED_SAME_SHA
setup_gh_release_mock 0 '[{"tag_name":"v1.0.0","draft":false,"prerelease":false,"target_commitish":"main"}]' "$RELEASE_OTHER_SHA"
assert_release_state PUBLISHED_DIFFERENT_SHA
setup_gh_release_mock 0 '[]'
assert_release_state NOT_FOUND
setup_gh_release_mock 1 '[]'
assert_release_state API_ERROR
setup_gh_release_mock 0 '[{"tag_name":"v1.0.0","draft":false,"prerelease":true}]'
assert_release_state API_ERROR
setup_gh_release_mock 0 '[{"tag_name":"v1.0.0"}]'
assert_release_state API_ERROR
setup_gh_release_mock 0 $'[]\n[{"tag_name":"v1.0.0","draft":false,"prerelease":false}]'
assert_release_state PUBLISHED_SAME_SHA
setup_gh_release_mock 0 '[{"tag_name":"v1.0.0"},{"tag_name":"v1.0.0"}]'
assert_release_state API_ERROR

# ── validate-sbom.sh tests ──
echo ""
echo "── validate-sbom.sh strict mode tests ──"

SBOM_TEST_DIR=$(mktemp -d "$TEST_BASE/sbom-XXXXXX")

# Create a minimal valid SBOM fixture (fully schema-valid for CycloneDX 1.5)
cat > "$SBOM_TEST_DIR/valid.cdx.json" <<'SBOMEOF'
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "version": 1,
  "metadata": {
    "component": {
      "name": "test-component",
      "version": "1.0.0",
      "type": "application"
    }
  },
  "components": [
    {"type": "library", "name": "test-lib", "version": "1.0.0"}
  ]
}
SBOMEOF

# Build a deterministic PATH containing only required tools, guaranteed to
# exclude check-jsonschema regardless of the host environment.
SBOM_ISOLATED_BIN=$(mktemp -d "$TEST_BASE/sbom-isolated-bin-XXXXXX")
for tool in python3 bash jq sha256sum awk dirname basename; do
    tool_path=$(command -v "$tool")
    ln -s "$tool_path" "$SBOM_ISOLATED_BIN/$tool"
done
SBOM_CLEAN_PATH="$SBOM_ISOLATED_BIN"

# 9s. Non-strict mode passes without check-jsonschema
SBOM_EXIT=0
RESULT=$(PATH="$SBOM_CLEAN_PATH" bash "$SCRIPT_DIR/validate-sbom.sh" "$SBOM_TEST_DIR/valid.cdx.json" 2>&1) || SBOM_EXIT=$?
if [ "$SBOM_EXIT" -eq 0 ] && grep -Fq "PASS:" <<< "$RESULT" && grep -Fq "Layer 2 (official schema) validation skipped" <<< "$RESULT" && ! grep -q "command not found" <<< "$RESULT"; then
    pass "validate-sbom.sh: non-strict passes structural validation"
else
    fail "validate-sbom.sh: non-strict should pass structural validation (exit=$SBOM_EXIT)"
fi

# 9t. Strict mode must fail specifically for the missing validator.
SBOM_EXIT=0
RESULT=$(PATH="$SBOM_CLEAN_PATH" bash "$SCRIPT_DIR/validate-sbom.sh" --strict "$SBOM_TEST_DIR/valid.cdx.json" 2>&1) || SBOM_EXIT=$?
if [ "$SBOM_EXIT" -eq 1 ] && grep -Fq "FAIL: check-jsonschema not installed" <<< "$RESULT" && ! grep -q "command not found" <<< "$RESULT"; then
    pass "validate-sbom.sh: --strict fails specifically without check-jsonschema"
else
    fail "validate-sbom.sh: unexpected missing-validator result (exit=$SBOM_EXIT)"
fi

# 9u. Invalid SBOM structure rejected
cat > "$SBOM_TEST_DIR/invalid.cdx.json" <<'SBOMEOF'
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "metadata": {
    "component": {
      "name": "test",
      "type": "application"
    }
  },
  "components": "not-an-array"
}
SBOMEOF
if bash "$SCRIPT_DIR/validate-sbom.sh" "$SBOM_TEST_DIR/invalid.cdx.json" > /dev/null 2>&1; then
    fail "validate-sbom.sh: string components should fail"
else
    pass "validate-sbom.sh: string components rejected"
fi

# 9u2. FIX-01: Schema integrity verification — tampered schema detected
# Calls PRODUCTION validate-sbom.sh via symlink with tampered schemas dir.
# SCRIPT_DIR resolves from $0's dirname → picks up our tampered schemas/.
SCHEMA_INTEGRITY_DIR=$(mktemp -d "$TEST_BASE/schema-integrity-XXXXXX")
mkdir -p "$SCHEMA_INTEGRITY_DIR/schemas"

# Tampered bom schema: content changed, sidecar still has original hash
echo '{"corrupted": true}' > "$SCHEMA_INTEGRITY_DIR/schemas/bom-1.5.schema.json"
echo "067f7824b08653839ea050ae9e09ca48375eadc2652b0e2a299476e7db90335b  bom-1.5.schema.json" \
    > "$SCHEMA_INTEGRITY_DIR/schemas/bom-1.5.schema.json.sha256"

# Valid transitive deps (required in --strict)
cp "$REPO_ROOT/scripts/ci/schemas/spdx.schema.json" "$SCHEMA_INTEGRITY_DIR/schemas/"
cp "$REPO_ROOT/scripts/ci/schemas/spdx.schema.json.sha256" "$SCHEMA_INTEGRITY_DIR/schemas/"
cp "$REPO_ROOT/scripts/ci/schemas/jsf-0.82.schema.json" "$SCHEMA_INTEGRITY_DIR/schemas/"
cp "$REPO_ROOT/scripts/ci/schemas/jsf-0.82.schema.json.sha256" "$SCHEMA_INTEGRITY_DIR/schemas/"

# Symlink to production validate-sbom.sh (resolves SCRIPT_DIR to our temp dir)
ln -s "$REPO_ROOT/scripts/ci/validate-sbom.sh" "$SCHEMA_INTEGRITY_DIR/validate-sbom.sh"

# Mock check-jsonschema so Layer 2 tool detection succeeds
cat > "$SCHEMA_INTEGRITY_DIR/check-jsonschema" <<'CJEOF'
#!/bin/bash
exit 0
CJEOF
chmod +x "$SCHEMA_INTEGRITY_DIR/check-jsonschema"

# Valid SBOM fixture that passes Layer 1 structural validation
cat > "$SCHEMA_INTEGRITY_DIR/test.cdx.json" <<'SBOMEOF'
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "version": 1,
  "metadata": {"component": {"name": "test", "version": "1.0.0", "type": "application"}},
  "components": [{"type": "library", "name": "dep", "version": "1.0.0"}]
}
SBOMEOF

if PATH="$SCHEMA_INTEGRITY_DIR:$PATH" \
   bash "$SCHEMA_INTEGRITY_DIR/validate-sbom.sh" --strict \
   "$SCHEMA_INTEGRITY_DIR/test.cdx.json" > /dev/null 2>&1; then
    fail "validate-sbom.sh: tampered schema should fail integrity check"
else
    pass "validate-sbom.sh: tampered schema detected by integrity check"
fi

# 9u3. Schema integrity: missing transitive $ref dependency blocks --strict
SCHEMA_MISSING_DEP_DIR=$(mktemp -d "$TEST_BASE/schema-missing-dep-XXXXXX")
mkdir -p "$SCHEMA_MISSING_DEP_DIR/schemas"

# Valid bom schema + sidecar
cp "$REPO_ROOT/scripts/ci/schemas/bom-1.5.schema.json" "$SCHEMA_MISSING_DEP_DIR/schemas/"
cp "$REPO_ROOT/scripts/ci/schemas/bom-1.5.schema.json.sha256" "$SCHEMA_MISSING_DEP_DIR/schemas/"
# Intentionally omit spdx.schema.json and jsf-0.82.schema.json (transitive deps)

ln -s "$REPO_ROOT/scripts/ci/validate-sbom.sh" "$SCHEMA_MISSING_DEP_DIR/validate-sbom.sh"
cp "$SCHEMA_INTEGRITY_DIR/check-jsonschema" "$SCHEMA_MISSING_DEP_DIR/check-jsonschema"
cp "$SCHEMA_INTEGRITY_DIR/test.cdx.json" "$SCHEMA_MISSING_DEP_DIR/test.cdx.json"

if PATH="$SCHEMA_MISSING_DEP_DIR:$PATH" \
   bash "$SCHEMA_MISSING_DEP_DIR/validate-sbom.sh" --strict \
   "$SCHEMA_MISSING_DEP_DIR/test.cdx.json" > /dev/null 2>&1; then
    fail "validate-sbom.sh: missing transitive dep should fail in --strict"
else
    pass "validate-sbom.sh: missing transitive schema dependency detected"
fi

# 9u4. Schema integrity: --strict without check-jsonschema tool → failure
SCHEMA_NO_TOOL_DIR=$(mktemp -d "$TEST_BASE/schema-no-tool-XXXXXX")
mkdir -p "$SCHEMA_NO_TOOL_DIR/schemas"
cp "$REPO_ROOT/scripts/ci/schemas/bom-1.5.schema.json" "$SCHEMA_NO_TOOL_DIR/schemas/"
cp "$REPO_ROOT/scripts/ci/schemas/bom-1.5.schema.json.sha256" "$SCHEMA_NO_TOOL_DIR/schemas/"
cp "$REPO_ROOT/scripts/ci/schemas/spdx.schema.json" "$SCHEMA_NO_TOOL_DIR/schemas/"
cp "$REPO_ROOT/scripts/ci/schemas/spdx.schema.json.sha256" "$SCHEMA_NO_TOOL_DIR/schemas/"
cp "$REPO_ROOT/scripts/ci/schemas/jsf-0.82.schema.json" "$SCHEMA_NO_TOOL_DIR/schemas/"
cp "$REPO_ROOT/scripts/ci/schemas/jsf-0.82.schema.json.sha256" "$SCHEMA_NO_TOOL_DIR/schemas/"

ln -s "$REPO_ROOT/scripts/ci/validate-sbom.sh" "$SCHEMA_NO_TOOL_DIR/validate-sbom.sh"
cp "$SCHEMA_INTEGRITY_DIR/test.cdx.json" "$SCHEMA_NO_TOOL_DIR/test.cdx.json"

# The schema fixture must fail for the same specific missing-tool reason.
SBOM_EXIT=0
RESULT=$(PATH="$SBOM_CLEAN_PATH" bash "$SCHEMA_NO_TOOL_DIR/validate-sbom.sh" --strict "$SCHEMA_NO_TOOL_DIR/test.cdx.json" 2>&1) || SBOM_EXIT=$?
if [ "$SBOM_EXIT" -eq 1 ] && grep -Fq "FAIL: check-jsonschema not installed" <<< "$RESULT" && ! grep -q "command not found" <<< "$RESULT"; then
    pass "validate-sbom.sh: --strict requires check-jsonschema tool"
else
    fail "validate-sbom.sh: unexpected missing-validator result (exit=$SBOM_EXIT)"
fi

# ── validate-release-assets.sh tests ──
echo ""
echo "── validate-release-assets.sh tests ──"

ASSETS_TEST_DIR=$(mktemp -d "$TEST_BASE/assets-XXXXXX")

# Create valid fixture set
for f in backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json; do
    cat > "$ASSETS_TEST_DIR/$f" <<'SBOMEOF'
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "version": 1,
  "metadata": {"component": {"name": "test", "version": "1.0.0", "type": "application"}},
  "components": [{"type": "library", "name": "dep", "version": "1.0.0"}]
}
SBOMEOF
done

create_scan_fixture "$ASSETS_TEST_DIR"
printf '{"schema_version":1,"layers":[],"packages":[]}\n' > "$ASSETS_TEST_DIR/oci-layer-inventory.json"
printf 'source fixture\n' > "$ASSETS_TEST_DIR/oci-corresponding-sources.tar.gz"

# Create a valid release manifest
cat > "$ASSETS_TEST_DIR/release-manifest.json" <<'MANIFEST'
{
  "version": "1.0.0",
  "source_sha": "abc123def456abc123def456abc123def456abcd",
  "orchestration_sha": "abc123def456abc123def456abc123def456abcd",
  "candidate_image_id": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "expected_digest": "sha256:abc123def456abc123def456abc123def456abc123def456abc123def456abcd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
MANIFEST

# Create SHA256SUMS
cd "$ASSETS_TEST_DIR"
sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json grype-nyravio.json grype-tika.json grype-db.json grype-metadata.json deployment-assessment.json deployment-vex.json oci-layer-inventory.json oci-corresponding-sources.tar.gz release-manifest.json > SHA256SUMS
cd "$REPO_ROOT"

# 9v. Valid asset set passes
if bash "$SCRIPT_DIR/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    pass "validate-release-assets.sh: valid asset set passes"
else
    fail "validate-release-assets.sh: valid asset set should pass"
fi

# 9w. Missing file detected
MISSING_DIR=$(mktemp -d "$TEST_BASE/assets-missing-XXXXXX")
cp "$ASSETS_TEST_DIR"/{backend-sbom.cdx.json,frontend-sbom.cdx.json,SHA256SUMS,release-manifest.json} "$MISSING_DIR/"
if bash "$SCRIPT_DIR/validate-release-assets.sh" "$MISSING_DIR" > /dev/null 2>&1; then
    fail "validate-release-assets.sh: missing file should fail"
else
    pass "validate-release-assets.sh: missing file detected"
fi

# 9x. Extra file detected
EXTRA_DIR=$(mktemp -d "$TEST_BASE/assets-extra-XXXXXX")
cp "$ASSETS_TEST_DIR"/* "$EXTRA_DIR/"
echo "unexpected" > "$EXTRA_DIR/extra-file.txt"
if bash "$SCRIPT_DIR/validate-release-assets.sh" "$EXTRA_DIR" > /dev/null 2>&1; then
    fail "validate-release-assets.sh: extra file should fail"
else
    pass "validate-release-assets.sh: extra file detected"
fi

# 9y. Filename with regex metacharacters in SHA256SUMS handled correctly
REGEX_DIR=$(mktemp -d "$TEST_BASE/assets-regex-XXXXXX")
cp "$ASSETS_TEST_DIR"/* "$REGEX_DIR/"
# Add a line with regex metacharacters to SHA256SUMS — should not match real files
echo "0000000000000000000000000000000000000000000000000000000000000000  file.+json" >> "$REGEX_DIR/SHA256SUMS"
# This should fail (unexpected entry count), proving the parser doesn't treat filenames as regex
if bash "$SCRIPT_DIR/validate-release-assets.sh" "$REGEX_DIR" > /dev/null 2>&1; then
    fail "validate-release-assets.sh: regex metachar filename should fail (extra entry)"
else
    pass "validate-release-assets.sh: regex metachar filename correctly rejected"
fi

# 9z. SHA256SUMS with path traversal rejected
TRAVERSAL_DIR=$(mktemp -d "$TEST_BASE/assets-traversal-XXXXXX")
for f in backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json release-manifest.json; do
    cp "$ASSETS_TEST_DIR/$f" "$TRAVERSAL_DIR/$f"
done
# Create a SHA256SUMS with traversal path
cd "$TRAVERSAL_DIR"
sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json > SHA256SUMS
echo "0000000000000000000000000000000000000000000000000000000000000000  ../etc/passwd" >> SHA256SUMS
cd "$REPO_ROOT"
if bash "$SCRIPT_DIR/validate-release-assets.sh" "$TRAVERSAL_DIR" > /dev/null 2>&1; then
    fail "validate-release-assets.sh: path traversal should fail"
else
    pass "validate-release-assets.sh: path traversal rejected"
fi

# 9z2. FR-04: Hidden dotfiles detected by asset validator
DOTFILE_DIR=$(mktemp -d "$TEST_BASE/assets-dotfile-XXXXXX")
for f in backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json release-manifest.json; do
    cp "$ASSETS_TEST_DIR/$f" "$DOTFILE_DIR/$f"
done
cp "$ASSETS_TEST_DIR/SHA256SUMS" "$DOTFILE_DIR/SHA256SUMS"
# Inject a hidden dotfile
echo "hidden" > "$DOTFILE_DIR/.DS_Store"
if bash "$SCRIPT_DIR/validate-release-assets.sh" "$DOTFILE_DIR" > /dev/null 2>&1; then
    fail "validate-release-assets.sh: hidden dotfile should be detected"
else
    pass "validate-release-assets.sh: hidden dotfile detected (FR-04)"
fi

# ── isolate_test_environment tests ──
echo ""
echo "── isolate_test_environment tests ──"

source "$SCRIPT_DIR/lib-test-helpers.sh"

# Verify that isolate_test_environment clears inherited config variables
# but preserves test parameters (NYRAVIO_IMAGE) and infrastructure (PATH, HOME).
export NYRAVIO_SIGNING_SECRET="leak" POSTGRES_PASSWORD="leak" COMPOSE_FILE="/wrong" \
       NYRAVIO_ADMIN_ENCRYPTION_KEY="leak" NYRAVIO_SETUP_TOKEN="leak" NYRAVIO_PORT="9999" \
       POSTGRES_DB="wrong" POSTGRES_USER="wrong" JAVA_TOOL_OPTIONS="-Xbad" \
       NYRAVIO_IMAGE="candidate:test" COMPOSE_PROFILES="wrong"
isolate_test_environment "$REPO_ROOT"
ISOLATION_OK=true
[ "$COMPOSE_FILE" = "$REPO_ROOT/compose.yaml" ] || ISOLATION_OK=false
[ -z "${NYRAVIO_SIGNING_SECRET:-}" ] || ISOLATION_OK=false
[ -z "${POSTGRES_PASSWORD:-}" ] || ISOLATION_OK=false
[ -z "${NYRAVIO_ADMIN_ENCRYPTION_KEY:-}" ] || ISOLATION_OK=false
[ -z "${NYRAVIO_SETUP_TOKEN:-}" ] || ISOLATION_OK=false
[ -z "${NYRAVIO_PORT:-}" ] || ISOLATION_OK=false
[ -z "${POSTGRES_DB:-}" ] || ISOLATION_OK=false
[ -z "${POSTGRES_USER:-}" ] || ISOLATION_OK=false
[ -z "${JAVA_TOOL_OPTIONS:-}" ] || ISOLATION_OK=false
[ -z "${COMPOSE_PROFILES:-}" ] || ISOLATION_OK=false
# NYRAVIO_IMAGE is a test parameter — must be preserved, not cleared
[ "${NYRAVIO_IMAGE:-}" = "candidate:test" ] || ISOLATION_OK=false
# Infrastructure vars must survive
[ -n "${PATH:-}" ] || ISOLATION_OK=false
[ -n "${HOME:-}" ] || ISOLATION_OK=false
if [ "$ISOLATION_OK" = "true" ]; then
    pass "isolate_test_environment: config cleared, test params and infrastructure preserved"
else
    fail "isolate_test_environment: isolation incorrect"
fi
unset NYRAVIO_IMAGE

# ── require_container_stopped tests ──
echo ""
echo "── require_container_stopped tests ──"

# 9ab. Empty container ID → failure
if require_container_stopped "" "test-label" > /dev/null 2>&1; then
    fail "require_container_stopped: empty ID should fail"
else
    pass "require_container_stopped: empty ID rejected"
fi

# 9ac. Mock docker for non-exited state → failure
cat > "$MOCK_BIN/docker" <<'DOCKERMOCK'
#!/bin/bash
echo "running"
exit 0
DOCKERMOCK
chmod +x "$MOCK_BIN/docker"
if PATH="$MOCK_BIN:$PATH" require_container_stopped "fake-id" "test-container" > /dev/null 2>&1; then
    fail "require_container_stopped: running state should fail"
else
    pass "require_container_stopped: running state rejected"
fi

# 9ad. Mock docker for exited state → success
cat > "$MOCK_BIN/docker" <<'DOCKERMOCK'
#!/bin/bash
echo "exited"
exit 0
DOCKERMOCK
chmod +x "$MOCK_BIN/docker"
if PATH="$MOCK_BIN:$PATH" require_container_stopped "fake-id" "test-container" > /dev/null 2>&1; then
    pass "require_container_stopped: exited state accepted"
else
    fail "require_container_stopped: exited state should pass"
fi

# 9ae. Mock docker inspect failure → failure
cat > "$MOCK_BIN/docker" <<'DOCKERMOCK'
#!/bin/bash
echo "Error: No such container" >&2
exit 1
DOCKERMOCK
chmod +x "$MOCK_BIN/docker"
if PATH="$MOCK_BIN:$PATH" require_container_stopped "fake-id" "test-container" > /dev/null 2>&1; then
    fail "require_container_stopped: docker failure should fail"
else
    pass "require_container_stopped: docker inspect failure rejected"
fi

# Clean up mock docker to avoid interfering with subsequent tests
rm -f "$MOCK_BIN/docker"

# ══════════════════════════════════════════════════════════════════════
# 10. Release manifest and promotion decisions (production helpers).
if [ "$(compare_semver 999999999999999999999.0.0 999999999999999999998.0.0)" = GT ]; then
    pass "SemVer comparison supports large numeric identifiers"
else
    fail "SemVer comparison overflows"
fi
echo "── Release publication contracts ──"
DIGEST="sha256:$(printf '%064d' 1)"
OTHER="sha256:$(printf '%064d' 2)"
for spec in "1.0.0|NOT_FOUND|NO_CURRENT_LATEST" \
            "1.0.0|EXISTS:$DIGEST|1.0.0|SAME_VERSION_SAME_DIGEST" \
            "1.0.0|EXISTS:$OTHER|1.0.0|SAME_VERSION_DIFFERENT_DIGEST" \
            "1.0.0|EXISTS:$DIGEST|2.0.0|MAINTENANCE_NOOP" \
            "2.0.0|EXISTS:$DIGEST|1.0.0|ALLOW"; do
    version="${spec%%|*}"
    expected="${spec##*|}"
    snapshot="${spec#*|}"
    snapshot="${snapshot%|*}"
    if [ "$(decide_verified_promotion "$version" "$DIGEST" "$snapshot")" = "$expected" ]; then
        pass "Verified promotion: $expected"
    else
        fail "Verified promotion: $expected"
    fi
done
if decide_verified_promotion 1.0.0-rc.1 "$DIGEST" NOT_FOUND >/dev/null 2>&1; then
    fail "Prerelease must not promote latest"
else
    pass "Prerelease cannot promote latest"
fi
if decide_verified_promotion 1.0.0 "$DIGEST" UNKNOWN >/dev/null 2>&1; then
    fail "Unknown latest must block promotion"
else
    pass "Unknown latest blocks promotion"
fi

# ══════════════════════════════════════════════════
if python3 "$SCRIPT_DIR/test-deployment-assessment.py" > /dev/null 2>&1; then
    pass "Deployment assessment identity, grouping and VEX tests"
else
    fail "Deployment assessment regression tests failed"
fi
if python3 "$SCRIPT_DIR/test-oci-layer-inventory.py" > /dev/null 2>&1; then
    pass "OCI inventory lower-layer retention test"
else
    fail "OCI inventory regression test failed"
fi
if bash "$SCRIPT_DIR/test-smoke-flyway.sh" > /dev/null; then
    pass "Flyway smoke log detection handles early matches under pipefail"
else
    fail "Flyway smoke log detection regression"
fi

if python3 "$SCRIPT_DIR/test-publish-release.py"; then
    pass "Production publication scenarios with isolated remote adapters"
else
    fail "Production publication scenarios failed"
fi

# ══════════════════════════════════════════════════
# Summary
# ══════════════════════════════════════════════════
echo "═══════════════════════════════════════════════"
echo " Results: $PASS passed, $FAIL failed, $SKIP skipped"
echo "═══════════════════════════════════════════════"

if [ "$FAIL" -gt 0 ]; then
    exit 1
fi
