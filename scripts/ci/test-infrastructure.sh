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
  "metadata": {"component": {"name": "test-app", "version": "1.0.0"}},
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

# Helper: create a valid asset set
create_valid_assets() {
    local dir="$1"
    rm -rf "${dir:?}"/*
    for f in backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json; do
        cat > "$dir/$f" <<SBOM
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "metadata": {"component": {"name": "nyravio-${f%%-*}", "version": "1.0.0"}},
  "components": [{"type": "library", "name": "dep-a", "version": "1.0"}]
}
SBOM
    done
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
    sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json release-manifest.json > SHA256SUMS
    cd - > /dev/null
}

# 7e. validate-release-assets.sh: complete asset set passes
create_valid_assets "$ASSETS_TEST_DIR"
if bash "$REPO_ROOT/scripts/ci/validate-release-assets.sh" "$ASSETS_TEST_DIR" > /dev/null 2>&1; then
    pass "validate-release-assets.sh: complete asset set passes"
else
    fail "validate-release-assets.sh: complete asset set should pass"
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
sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json release-manifest.json > SHA256SUMS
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

# 9n6. gh exit 0 with unexpected non-array output → ERROR (FIX-D1)
cat > "$MOCK_BIN/gh" <<'GHMOCK'
#!/bin/bash
echo '{"unexpected":"format"}'
exit 0
GHMOCK
chmod +x "$MOCK_BIN/gh"
RESULT=$(PATH="$MOCK_BIN:$PATH" classify_attestation_state "oci://ghcr.io/test/repo@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" "test/repo")
if [ "$RESULT" = "ERROR" ]; then
    pass "classify_attestation_state: exit 0 with unexpected output → ERROR"
else
    fail "classify_attestation_state: exit 0 with unexpected output should return ERROR (got: $RESULT)"
fi

# 9n7. gh exit 1 with "could not find" (but NOT "no attestations found") → ERROR (FIX-D2)
cat > "$MOCK_BIN/gh" <<'GHMOCK'
#!/bin/bash
echo '{"message":"could not find repository"}' >&2
exit 1
GHMOCK
chmod +x "$MOCK_BIN/gh"
RESULT=$(PATH="$MOCK_BIN:$PATH" classify_attestation_state "oci://ghcr.io/test/repo@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" "test/repo")
if [ "$RESULT" = "ERROR" ]; then
    pass "classify_attestation_state: 'could not find' without 'no attestations found' → ERROR"
else
    fail "classify_attestation_state: 'could not find' should not map to ABSENT (got: $RESULT)"
fi

# ── classify_attestation_state tests ──
echo ""
echo "── classify_attestation_state tests ──"

# 9o. gh exits 0 with valid attestation array → VALID
cat > "$MOCK_BIN/gh" <<'GHMOCK'
#!/bin/bash
echo "Loaded artifact digest" >&2
echo '[{"verificationResult":{"statement":{"predicateType":"https://slsa.dev/provenance/v1"}}}]'
exit 0
GHMOCK
chmod +x "$MOCK_BIN/gh"
RESULT=$(PATH="$MOCK_BIN:$PATH" classify_attestation_state "oci://ghcr.io/test/repo@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" "test/repo")
if [ "$RESULT" = "VALID" ]; then
    pass "classify_attestation_state: gh exit 0 → VALID"
else
    fail "classify_attestation_state: gh exit 0 should return VALID (got: $RESULT)"
fi

# 9p. gh exits 1 with "no attestations found" → ABSENT
cat > "$MOCK_BIN/gh" <<'GHMOCK'
#!/bin/bash
if [ "$1" = api ]; then
    echo '{"attestations":[]}'
    exit 0
fi
echo "verification failed" >&2
exit 1
GHMOCK
chmod +x "$MOCK_BIN/gh"
RESULT=$(PATH="$MOCK_BIN:$PATH" classify_attestation_state "oci://ghcr.io/test/repo@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" "test/repo")
if [ "$RESULT" = "ABSENT" ]; then
    pass "classify_attestation_state: no attestations → ABSENT"
else
    fail "classify_attestation_state: no attestations should return ABSENT (got: $RESULT)"
fi

# 9q. gh exits 1 with error message → ERROR
cat > "$MOCK_BIN/gh" <<'GHMOCK'
#!/bin/bash
echo "verification failed: signature mismatch" >&2
exit 1
GHMOCK
chmod +x "$MOCK_BIN/gh"
RESULT=$(PATH="$MOCK_BIN:$PATH" classify_attestation_state "oci://ghcr.io/test/repo@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" "test/repo")
if [ "$RESULT" = "ERROR" ]; then
    pass "classify_attestation_state: verification failure → ERROR"
else
    fail "classify_attestation_state: verification failure should return ERROR (got: $RESULT)"
fi

# 9r. gh exits 2 → ERROR
cat > "$MOCK_BIN/gh" <<'GHMOCK'
#!/bin/bash
echo "unknown error" >&2
exit 2
GHMOCK
chmod +x "$MOCK_BIN/gh"
RESULT=$(PATH="$MOCK_BIN:$PATH" classify_attestation_state "oci://ghcr.io/test/repo@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" "test/repo")
if [ "$RESULT" = "ERROR" ]; then
    pass "classify_attestation_state: gh exit 2 → ERROR"
else
    fail "classify_attestation_state: gh exit 2 should return ERROR (got: $RESULT)"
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

# Create a minimal valid SBOM fixture
cat > "$SBOM_TEST_DIR/valid.cdx.json" <<'SBOMEOF'
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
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

# 9s. Non-strict mode passes without check-jsonschema
SBOM_EXIT=0
RESULT=$(PATH="/usr/bin:/bin" bash "$SCRIPT_DIR/validate-sbom.sh" "$SBOM_TEST_DIR/valid.cdx.json" 2>&1) || SBOM_EXIT=$?
if [ "$SBOM_EXIT" -eq 0 ] && echo "$RESULT" | grep -q "PASS:"; then
    pass "validate-sbom.sh: non-strict passes structural validation"
else
    fail "validate-sbom.sh: non-strict should pass structural validation (exit=$SBOM_EXIT)"
fi

# 9t. --strict with missing check-jsonschema → failure
if PATH="/usr/bin:/bin" bash "$SCRIPT_DIR/validate-sbom.sh" --strict "$SBOM_TEST_DIR/valid.cdx.json" > /dev/null 2>&1; then
    fail "validate-sbom.sh: --strict should fail without check-jsonschema"
else
    pass "validate-sbom.sh: --strict fails without check-jsonschema"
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

# Use PATH that excludes check-jsonschema
CLEAN_PATH=$(echo "$PATH" | tr ':' '\n' | grep -v "schema-" | tr '\n' ':' | sed 's/:$//')
if PATH="$CLEAN_PATH" \
   bash "$SCHEMA_NO_TOOL_DIR/validate-sbom.sh" --strict \
   "$SCHEMA_NO_TOOL_DIR/test.cdx.json" > /dev/null 2>&1; then
    fail "validate-sbom.sh: --strict without check-jsonschema should fail"
else
    pass "validate-sbom.sh: --strict requires check-jsonschema tool"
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
  "metadata": {"component": {"name": "test", "version": "1.0.0", "type": "application"}},
  "components": [{"type": "library", "name": "dep", "version": "1.0.0"}]
}
SBOMEOF
done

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
sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json release-manifest.json > SHA256SUMS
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

# ── verify_draft_assets tests ──
echo ""
echo "── verify_draft_assets tests ──"

# 9aa. All assets match → all MATCH status
DRAFT_DIR=$(mktemp -d "$TEST_BASE/draft-match-XXXXXX")
cp "$ASSETS_TEST_DIR"/* "$DRAFT_DIR/"
# Mock gh to return matching assets
cat > "$MOCK_BIN/gh" <<GHMOCK
#!/bin/bash
if [[ "\$*" == *"download"* ]]; then
    # Simulate download — files already exist in target dir
    for arg in "\$@"; do
        if [ -d "\$arg" ] 2>/dev/null; then
            TARGET_DIR="\$arg"
        fi
    done
    # Find --dir argument
    NEXT_IS_DIR=false
    for arg in "\$@"; do
        if [ "\$NEXT_IS_DIR" = "true" ]; then
            TARGET_DIR="\$arg"
            break
        fi
        [ "\$arg" = "--dir" ] && NEXT_IS_DIR=true
    done
    if [ -n "\$TARGET_DIR" ]; then
        cp "$DRAFT_DIR"/* "\$TARGET_DIR/" 2>/dev/null || true
    fi
    exit 0
fi
echo '[]'
exit 0
GHMOCK
chmod +x "$MOCK_BIN/gh"
RESULT_DIR=$(mktemp -d "$TEST_BASE/draft-result-XXXXXX")
cp "$ASSETS_TEST_DIR"/* "$RESULT_DIR/"
RESULT=$(PATH="$MOCK_BIN:$PATH" verify_draft_assets "v1.0.0" "$RESULT_DIR" 2>&1) || true
MATCH_COUNT=$(echo "$RESULT" | grep -c "^MATCH:" || true)
if [ "$MATCH_COUNT" -gt 0 ]; then
    pass "verify_draft_assets: matching assets report MATCH status"
else
    fail "verify_draft_assets: should report MATCH for matching assets (output: $RESULT)"
fi

# 9aa2. Download failure → DOWNLOAD_ERROR
cat > "$MOCK_BIN/gh" <<'GHMOCK'
#!/bin/bash
echo "download failed" >&2
exit 1
GHMOCK
chmod +x "$MOCK_BIN/gh"
RESULT_DIR2=$(mktemp -d "$TEST_BASE/draft-fail-XXXXXX")
cp "$ASSETS_TEST_DIR"/* "$RESULT_DIR2/"
RESULT=$(PATH="$MOCK_BIN:$PATH" verify_draft_assets "v1.0.0" "$RESULT_DIR2" 2>&1) || true
if echo "$RESULT" | grep -q "DOWNLOAD_ERROR"; then
    pass "verify_draft_assets: download failure → DOWNLOAD_ERROR"
else
    fail "verify_draft_assets: download failure should return DOWNLOAD_ERROR (got: $RESULT)"
fi

# 9aa3. Modified asset → CONFLICT status
CONFLICT_DIR=$(mktemp -d "$TEST_BASE/draft-conflict-XXXXXX")
cp "$ASSETS_TEST_DIR"/* "$CONFLICT_DIR/"
# Modify one file to create a checksum mismatch
echo '{"bomFormat":"CycloneDX","specVersion":"1.5","metadata":{"component":{"name":"MODIFIED","version":"9.9.9","type":"application"}},"components":[]}' > "$CONFLICT_DIR/backend-sbom.cdx.json"
# Mock gh to return the modified files
cat > "$MOCK_BIN/gh" <<GHMOCK
#!/bin/bash
if [[ "\$*" == *"download"* ]]; then
    NEXT_IS_DIR=false
    for arg in "\$@"; do
        if [ "\$NEXT_IS_DIR" = "true" ]; then
            TARGET_DIR="\$arg"
            break
        fi
        [ "\$arg" = "--dir" ] && NEXT_IS_DIR=true
    done
    if [ -n "\$TARGET_DIR" ]; then
        cp "$CONFLICT_DIR"/* "\$TARGET_DIR/" 2>/dev/null || true
    fi
    exit 0
fi
echo '[]'
exit 0
GHMOCK
chmod +x "$MOCK_BIN/gh"
RESULT_DIR3=$(mktemp -d "$TEST_BASE/draft-conflict-local-XXXXXX")
cp "$ASSETS_TEST_DIR"/* "$RESULT_DIR3/"
RESULT=$(PATH="$MOCK_BIN:$PATH" verify_draft_assets "v1.0.0" "$RESULT_DIR3" 2>&1) || true
if echo "$RESULT" | grep -q "^CONFLICT:"; then
    pass "verify_draft_assets: modified asset → CONFLICT"
else
    fail "verify_draft_assets: modified asset should return CONFLICT (got: $RESULT)"
fi

# ── require_container_stopped tests ──
echo ""
echo "── require_container_stopped tests ──"

source "$SCRIPT_DIR/lib-test-helpers.sh"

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
# Section 10: End-to-end release lifecycle tests (DEF-12)
#
# Simulates the full release pipeline locally using real validation
# scripts and controlled data. Verifies:
#   - Candidate record → manifest promotion chain
#   - Prepublication checksum integrity enforcement
#   - Recovery detection and asset reuse
#   - Cross-verification of manifest fields
#   - AUD-R01 regression guard (candidate record in allowlist)
# ══════════════════════════════════════════════════════════════════════
echo ""
echo "── End-to-end release lifecycle tests (DEF-12) ──"

# Shared constants for lifecycle tests
E2E_VERSION="1.2.3"
E2E_SHA="a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2"
E2E_ORCH_SHA="f6e5d4c3b2a1f6e5d4c3b2a1f6e5d4c3b2a1f6e5"
E2E_IMAGE_ID="sha256:1111111111111111111111111111111111111111111111111111111111111111"
E2E_DIGEST="sha256:2222222222222222222222222222222222222222222222222222222222222222"
E2E_PREPUSH_DIGEST="sha256:2222222222222222222222222222222222222222222222222222222222222222"
E2E_REGISTRY="ghcr.io"
E2E_IMAGE_NAME="testowner/nyravio"
E2E_RUN_ID="99887766"
E2E_RUN_ATTEMPT="1"

# Helper: create valid SBOM fixture
create_test_sbom() {
    local path="$1" name="${2:-test}"
    cat > "$path" <<SBOMEOF
{
  "bomFormat": "CycloneDX",
  "specVersion": "1.5",
  "metadata": {"component": {"name": "$name", "version": "$E2E_VERSION", "type": "application"}},
  "components": [{"type": "library", "name": "dep-$name", "version": "1.0.0"}]
}
SBOMEOF
}

# ── 10a. Full fresh release lifecycle (happy path) ──
# Simulates: SBOMs → prepub checksums → candidate → "publish" → promote → validate
E2E_DIR=$(mktemp -d "$TEST_BASE/e2e-fresh-XXXXXX")
E2E_ARTIFACTS="$E2E_DIR/release-artifacts"
mkdir -p "$E2E_ARTIFACTS"

# Step 1: Create SBOMs
create_test_sbom "$E2E_ARTIFACTS/backend-sbom.cdx.json" "backend"
create_test_sbom "$E2E_ARTIFACTS/frontend-sbom.cdx.json" "frontend"
create_test_sbom "$E2E_ARTIFACTS/container-sbom.cdx.json" "container"

# Step 2: Pre-publication SBOM validation and checksums
E2E_SBOM_EXIT=0
bash "$SCRIPT_DIR/validate-sbom.sh" \
    "$E2E_ARTIFACTS/backend-sbom.cdx.json" \
    "$E2E_ARTIFACTS/frontend-sbom.cdx.json" \
    "$E2E_ARTIFACTS/container-sbom.cdx.json" > /dev/null 2>&1 || E2E_SBOM_EXIT=$?

if [ "$E2E_SBOM_EXIT" -ne 0 ]; then
    fail "E2E lifecycle: SBOM validation should pass"
else
    # Create prepub checksums
    (cd "$E2E_ARTIFACTS" && sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json > SHA256SUMS.prepub)

    # Step 3: Create candidate identity record
    cat > "$E2E_ARTIFACTS/candidate-record.json" <<CANDIDATE
{
  "schema_version": "1",
  "version": "${E2E_VERSION}",
  "source_sha": "${E2E_SHA}",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "workflow_run_id": "${E2E_RUN_ID}",
  "run_attempt": "${E2E_RUN_ATTEMPT}",
  "candidate_image_id": "${E2E_IMAGE_ID}",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_REGISTRY}/${E2E_IMAGE_NAME}:${E2E_VERSION}",
  "registry_digest": "PENDING",
  "workflow_url": "https://github.com/testowner/nyravio/actions/runs/${E2E_RUN_ID}"
}
CANDIDATE

    # Step 4: Verify candidate fields pre-promotion
    CAND_DIGEST=$(jq -r '.registry_digest' "$E2E_ARTIFACTS/candidate-record.json")
    CAND_VERSION=$(jq -r '.version' "$E2E_ARTIFACTS/candidate-record.json")
    CAND_SHA=$(jq -r '.source_sha' "$E2E_ARTIFACTS/candidate-record.json")
    CAND_IMAGE_ID=$(jq -r '.candidate_image_id' "$E2E_ARTIFACTS/candidate-record.json")

    E2E_STEP4_OK=true
    if [ "$CAND_DIGEST" != "PENDING" ]; then E2E_STEP4_OK=false; fi
    if [ "$CAND_VERSION" != "$E2E_VERSION" ]; then E2E_STEP4_OK=false; fi
    if [ "$CAND_SHA" != "$E2E_SHA" ]; then E2E_STEP4_OK=false; fi
    if [ "$CAND_IMAGE_ID" != "$E2E_IMAGE_ID" ]; then E2E_STEP4_OK=false; fi

    if [ "$E2E_STEP4_OK" = "false" ]; then
        fail "E2E lifecycle: candidate record fields incorrect before promotion"
    else
        # Step 5: Promote candidate → manifest (simulate post-push)
        jq --arg digest "$E2E_DIGEST" '.registry_digest = $digest' \
            "$E2E_ARTIFACTS/candidate-record.json" > "$E2E_ARTIFACTS/release-manifest.json"

        # AUD-R01: Remove candidate record BEFORE asset validation
        rm -f "$E2E_ARTIFACTS/candidate-record.json"

        # Step 6: Verify prepub checksums (SBOMs unchanged)
        (cd "$E2E_ARTIFACTS" && sha256sum -c SHA256SUMS.prepub > /dev/null 2>&1) && PREPUB_OK=true || PREPUB_OK=false

        if [ "$PREPUB_OK" = "false" ]; then
            fail "E2E lifecycle: prepub checksum verification failed"
        else
            # Step 7: Build final SHA256SUMS
            (cd "$E2E_ARTIFACTS" && cp SHA256SUMS.prepub SHA256SUMS && sha256sum release-manifest.json >> SHA256SUMS && rm -f SHA256SUMS.prepub)

            # Step 8: Full asset validation
            if bash "$SCRIPT_DIR/validate-release-assets.sh" "$E2E_ARTIFACTS" > /dev/null 2>&1; then
                # Step 9: Verify manifest fields via shared validator
                if validate_release_manifest_fields "$E2E_ARTIFACTS/release-manifest.json" > /dev/null 2>&1; then
                    # Step 10: Cross-verify manifest against "trusted context"
                    M_VERSION=$(jq -r '.version' "$E2E_ARTIFACTS/release-manifest.json")
                    M_SHA=$(jq -r '.source_sha' "$E2E_ARTIFACTS/release-manifest.json")
                    M_DIGEST=$(jq -r '.registry_digest' "$E2E_ARTIFACTS/release-manifest.json")
                    M_IMAGE_ID=$(jq -r '.candidate_image_id' "$E2E_ARTIFACTS/release-manifest.json")
                    M_IMAGE=$(jq -r '.registry_image' "$E2E_ARTIFACTS/release-manifest.json")
                    M_ORCH=$(jq -r '.orchestration_sha' "$E2E_ARTIFACTS/release-manifest.json")

                    E2E_CROSS_OK=true
                    [ "$M_VERSION" = "$E2E_VERSION" ] || E2E_CROSS_OK=false
                    [ "$M_SHA" = "$E2E_SHA" ] || E2E_CROSS_OK=false
                    [ "$M_DIGEST" = "$E2E_DIGEST" ] || E2E_CROSS_OK=false
                    [ "$M_IMAGE_ID" = "$E2E_IMAGE_ID" ] || E2E_CROSS_OK=false
                    [ "$M_IMAGE" = "${E2E_REGISTRY}/${E2E_IMAGE_NAME}:${E2E_VERSION}" ] || E2E_CROSS_OK=false
                    [ "$M_ORCH" = "$E2E_ORCH_SHA" ] || E2E_CROSS_OK=false

                    if [ "$E2E_CROSS_OK" = "true" ]; then
                        pass "E2E lifecycle: fresh release — full pipeline passes"
                    else
                        fail "E2E lifecycle: manifest cross-verification mismatch"
                    fi
                else
                    fail "E2E lifecycle: manifest field validation failed"
                fi
            else
                fail "E2E lifecycle: asset validation failed"
            fi
        fi
    fi
fi

# ── 10b. AUD-R01 regression: candidate-record.json breaks asset validation ──
# Verifies that leaving candidate-record.json in release-artifacts/ causes failure
E2E_R01_DIR=$(mktemp -d "$TEST_BASE/e2e-r01-XXXXXX")
E2E_R01_ARTIFACTS="$E2E_R01_DIR/release-artifacts"
mkdir -p "$E2E_R01_ARTIFACTS"

create_test_sbom "$E2E_R01_ARTIFACTS/backend-sbom.cdx.json" "backend"
create_test_sbom "$E2E_R01_ARTIFACTS/frontend-sbom.cdx.json" "frontend"
create_test_sbom "$E2E_R01_ARTIFACTS/container-sbom.cdx.json" "container"

cat > "$E2E_R01_ARTIFACTS/release-manifest.json" <<MANIFEST
{
  "version": "${E2E_VERSION}",
  "source_sha": "${E2E_SHA}",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "candidate_image_id": "${E2E_IMAGE_ID}",
  "registry_digest": "${E2E_DIGEST}",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_REGISTRY}/${E2E_IMAGE_NAME}:${E2E_VERSION}",
  "workflow_run_id": "${E2E_RUN_ID}",
  "run_attempt": "${E2E_RUN_ATTEMPT}"
}
MANIFEST

# Create valid SHA256SUMS (without candidate-record.json)
(cd "$E2E_R01_ARTIFACTS" && sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json release-manifest.json > SHA256SUMS)

# Now inject the leftover candidate record (the AUD-R01 regression)
echo '{"test": true}' > "$E2E_R01_ARTIFACTS/candidate-record.json"

if bash "$SCRIPT_DIR/validate-release-assets.sh" "$E2E_R01_ARTIFACTS" > /dev/null 2>&1; then
    fail "E2E AUD-R01: candidate-record.json should cause asset validation failure"
else
    pass "E2E AUD-R01: leftover candidate-record.json correctly rejected"
fi

# ── 10c. Prepublication checksum integrity — SBOM modified after prepub ──
E2E_PREPUB_DIR=$(mktemp -d "$TEST_BASE/e2e-prepub-XXXXXX")
mkdir -p "$E2E_PREPUB_DIR"

create_test_sbom "$E2E_PREPUB_DIR/backend-sbom.cdx.json" "backend"
create_test_sbom "$E2E_PREPUB_DIR/frontend-sbom.cdx.json" "frontend"
create_test_sbom "$E2E_PREPUB_DIR/container-sbom.cdx.json" "container"

# Create prepub checksums
(cd "$E2E_PREPUB_DIR" && sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json > SHA256SUMS.prepub)

# Tamper with an SBOM after prepub
echo '{"bomFormat":"CycloneDX","specVersion":"1.5","metadata":{"component":{"name":"TAMPERED","type":"application"}},"components":[{"type":"library","name":"x","version":"1"}]}' \
    > "$E2E_PREPUB_DIR/backend-sbom.cdx.json"

# Verify prepub checksum detects tampering
if (cd "$E2E_PREPUB_DIR" && sha256sum -c SHA256SUMS.prepub > /dev/null 2>&1); then
    fail "E2E prepub integrity: tampered SBOM should fail checksum verification"
else
    pass "E2E prepub integrity: tampered SBOM detected by prepub checksums"
fi

# ── 10d. Manifest cross-verification via production function: wrong source_sha ──
# Uses the production cross_verify_manifest function — removing the check from
# release.yml would cause this test to fail.
E2E_XVER_DIR=$(mktemp -d "$TEST_BASE/e2e-xver-XXXXXX")
E2E_EXPECTED_IMAGE="${E2E_REGISTRY}/${E2E_IMAGE_NAME}:${E2E_VERSION}"

cat > "$E2E_XVER_DIR/manifest.json" <<MANIFEST
{
  "version": "${E2E_VERSION}",
  "source_sha": "0000000000000000000000000000000000000000",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "candidate_image_id": "${E2E_IMAGE_ID}",
  "registry_digest": "${E2E_DIGEST}",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_EXPECTED_IMAGE}",
  "workflow_run_id": "${E2E_RUN_ID}",
  "run_attempt": "${E2E_RUN_ATTEMPT}"
}
MANIFEST

if cross_verify_manifest "$E2E_XVER_DIR/manifest.json" \
    "$E2E_SHA" "$E2E_VERSION" "$E2E_DIGEST" "$E2E_IMAGE_ID" "$E2E_EXPECTED_IMAGE" \
    "$E2E_ORCH_SHA" > /dev/null 2>&1; then
    fail "E2E cross-verify: wrong source_sha should be rejected by production validator"
else
    pass "E2E cross-verify: wrong source_sha rejected by cross_verify_manifest"
fi

# ── 10e. Manifest cross-verification via production function: wrong digest ──
cat > "$E2E_XVER_DIR/manifest-bad-digest.json" <<MANIFEST
{
  "version": "${E2E_VERSION}",
  "source_sha": "${E2E_SHA}",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "candidate_image_id": "${E2E_IMAGE_ID}",
  "registry_digest": "sha256:9999999999999999999999999999999999999999999999999999999999999999",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_EXPECTED_IMAGE}",
  "workflow_run_id": "${E2E_RUN_ID}",
  "run_attempt": "${E2E_RUN_ATTEMPT}"
}
MANIFEST

if cross_verify_manifest "$E2E_XVER_DIR/manifest-bad-digest.json" \
    "$E2E_SHA" "$E2E_VERSION" "$E2E_DIGEST" "$E2E_IMAGE_ID" "$E2E_EXPECTED_IMAGE" \
    "$E2E_ORCH_SHA" > /dev/null 2>&1; then
    fail "E2E cross-verify: wrong digest should be rejected by production validator"
else
    pass "E2E cross-verify: wrong digest rejected by cross_verify_manifest"
fi

# ── 10f. Manifest cross-verification via production function: wrong image_id ──
cat > "$E2E_XVER_DIR/manifest-bad-id.json" <<MANIFEST
{
  "version": "${E2E_VERSION}",
  "source_sha": "${E2E_SHA}",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "candidate_image_id": "sha256:8888888888888888888888888888888888888888888888888888888888888888",
  "registry_digest": "${E2E_DIGEST}",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_EXPECTED_IMAGE}",
  "workflow_run_id": "${E2E_RUN_ID}",
  "run_attempt": "${E2E_RUN_ATTEMPT}"
}
MANIFEST

if cross_verify_manifest "$E2E_XVER_DIR/manifest-bad-id.json" \
    "$E2E_SHA" "$E2E_VERSION" "$E2E_DIGEST" "$E2E_IMAGE_ID" "$E2E_EXPECTED_IMAGE" \
    "$E2E_ORCH_SHA" > /dev/null 2>&1; then
    fail "E2E cross-verify: wrong image_id should be rejected by production validator"
else
    pass "E2E cross-verify: wrong image_id rejected by cross_verify_manifest"
fi

# ── 10f2. Manifest cross-verification via production function: valid manifest passes ──
cat > "$E2E_XVER_DIR/manifest-valid.json" <<MANIFEST
{
  "version": "${E2E_VERSION}",
  "source_sha": "${E2E_SHA}",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "candidate_image_id": "${E2E_IMAGE_ID}",
  "registry_digest": "${E2E_DIGEST}",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_EXPECTED_IMAGE}",
  "workflow_run_id": "${E2E_RUN_ID}",
  "run_attempt": "${E2E_RUN_ATTEMPT}"
}
MANIFEST

if cross_verify_manifest "$E2E_XVER_DIR/manifest-valid.json" \
    "$E2E_SHA" "$E2E_VERSION" "$E2E_DIGEST" "$E2E_IMAGE_ID" "$E2E_EXPECTED_IMAGE" \
    "$E2E_ORCH_SHA" > /dev/null 2>&1; then
    pass "E2E cross-verify: valid manifest passes production validator"
else
    fail "E2E cross-verify: valid manifest should pass cross_verify_manifest"
fi

# ── 10f3. cross_verify_manifest: missing orchestration_sha (7th arg) rejected ──
# AUD-R06: 7th parameter is mandatory — omitting it must fail.
if cross_verify_manifest "$E2E_XVER_DIR/manifest-valid.json" \
    "$E2E_SHA" "$E2E_VERSION" "$E2E_DIGEST" "$E2E_IMAGE_ID" "$E2E_EXPECTED_IMAGE" \
    "" > /dev/null 2>&1; then
    fail "E2E cross-verify: empty orchestration_sha should be rejected"
else
    pass "E2E cross-verify: empty orchestration_sha rejected (mandatory parameter)"
fi

# ── 10f4. cross_verify_manifest: wrong orchestration_sha (7th arg) rejected ──
if cross_verify_manifest "$E2E_XVER_DIR/manifest-valid.json" \
    "$E2E_SHA" "$E2E_VERSION" "$E2E_DIGEST" "$E2E_IMAGE_ID" "$E2E_EXPECTED_IMAGE" \
    "0000000000000000000000000000000000000000" > /dev/null 2>&1; then
    fail "E2E cross-verify: wrong orchestration_sha should be rejected"
else
    pass "E2E cross-verify: wrong orchestration_sha rejected via 7th parameter"
fi

# ── 10g. Recovery lifecycle: complete original candidate package ──
# NEXT-02: Recovery downloads the ENTIRE original package (manifest, SBOMs,
# checksums) and verifies integrity via sha256sum -c, NOT by regenerating
# SBOMs and comparing byte-for-byte.
E2E_RECOVERY_DIR=$(mktemp -d "$TEST_BASE/e2e-recovery-XXXXXX")
E2E_REC_ARTIFACTS="$E2E_RECOVERY_DIR/release-artifacts"
mkdir -p "$E2E_REC_ARTIFACTS"

# Simulate the complete original candidate package (as if downloaded from draft)
create_test_sbom "$E2E_REC_ARTIFACTS/backend-sbom.cdx.json" "backend"
create_test_sbom "$E2E_REC_ARTIFACTS/frontend-sbom.cdx.json" "frontend"
create_test_sbom "$E2E_REC_ARTIFACTS/container-sbom.cdx.json" "container"

cat > "$E2E_REC_ARTIFACTS/release-manifest.json" <<MANIFEST
{
  "schema_version": "1",
  "version": "${E2E_VERSION}",
  "source_sha": "${E2E_SHA}",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "candidate_image_id": "${E2E_IMAGE_ID}",
  "registry_digest": "${E2E_DIGEST}",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_REGISTRY}/${E2E_IMAGE_NAME}:${E2E_VERSION}",
  "workflow_run_id": "88887777",
  "run_attempt": "1"
}
MANIFEST

# Create SHA256SUMS covering all assets (as original publish job would)
(cd "$E2E_REC_ARTIFACTS" && sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json release-manifest.json > SHA256SUMS)

# Recovery verification: use sha256sum -c (same as release.yml recovery path)
REC_CHECKSUM_OK=true
if ! (cd "$E2E_REC_ARTIFACTS" && sha256sum -c SHA256SUMS > /dev/null 2>&1); then
    REC_CHECKSUM_OK=false
fi

# Verify manifest fields match expected context
ORIG_SHA=$(jq -r '.source_sha' "$E2E_REC_ARTIFACTS/release-manifest.json")
REC_RUN_ID=$(jq -r '.workflow_run_id' "$E2E_REC_ARTIFACTS/release-manifest.json")
REC_MANIFEST_DIGEST=$(jq -r '.registry_digest' "$E2E_REC_ARTIFACTS/release-manifest.json")

REC_OK=true
[ "$REC_CHECKSUM_OK" = "true" ] || REC_OK=false
[ "$ORIG_SHA" = "$E2E_SHA" ] || REC_OK=false
[ "$REC_RUN_ID" = "88887777" ] || REC_OK=false  # Original run, not current
[ "$REC_MANIFEST_DIGEST" = "$E2E_DIGEST" ] || REC_OK=false

# Cross-verify using shared production function
if [ "$REC_OK" = "true" ] \
    && cross_verify_manifest "$E2E_REC_ARTIFACTS/release-manifest.json" \
         "$E2E_SHA" "$E2E_VERSION" "$E2E_DIGEST" "$E2E_IMAGE_ID" "$E2E_EXPECTED_IMAGE" \
         "$E2E_ORCH_SHA" > /dev/null 2>&1 \
    && bash "$SCRIPT_DIR/validate-release-assets.sh" "$E2E_REC_ARTIFACTS" > /dev/null 2>&1; then
    pass "E2E recovery: complete original package verified via sha256sum -c"
else
    fail "E2E recovery: complete original package should verify"
fi

# ── 10h. Recovery rejection: tampered asset detected by sha256sum -c ──
# NEXT-02: When an original asset is tampered after download, sha256sum -c
# detects the mismatch and blocks recovery. The pipeline must NOT fall
# through to fresh creation.
E2E_REC_DIFF_DIR=$(mktemp -d "$TEST_BASE/e2e-rec-diff-XXXXXX")
E2E_REC_DIFF_ARTIFACTS="$E2E_REC_DIFF_DIR/release-artifacts"
mkdir -p "$E2E_REC_DIFF_ARTIFACTS"

# Start with valid package
create_test_sbom "$E2E_REC_DIFF_ARTIFACTS/backend-sbom.cdx.json" "backend"
create_test_sbom "$E2E_REC_DIFF_ARTIFACTS/frontend-sbom.cdx.json" "frontend"
create_test_sbom "$E2E_REC_DIFF_ARTIFACTS/container-sbom.cdx.json" "container"

cat > "$E2E_REC_DIFF_ARTIFACTS/release-manifest.json" <<MANIFEST
{
  "schema_version": "1",
  "version": "${E2E_VERSION}",
  "source_sha": "${E2E_SHA}",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "candidate_image_id": "${E2E_IMAGE_ID}",
  "registry_digest": "${E2E_DIGEST}",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_REGISTRY}/${E2E_IMAGE_NAME}:${E2E_VERSION}",
  "workflow_run_id": "88887777",
  "run_attempt": "1"
}
MANIFEST

# Create checksums from valid state
(cd "$E2E_REC_DIFF_ARTIFACTS" && sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json release-manifest.json > SHA256SUMS)

# Tamper with backend SBOM AFTER checksum creation (simulates corruption)
create_test_sbom "$E2E_REC_DIFF_ARTIFACTS/backend-sbom.cdx.json" "backend-tampered"

# sha256sum -c should detect the mismatch
if (cd "$E2E_REC_DIFF_ARTIFACTS" && sha256sum -c SHA256SUMS > /dev/null 2>&1); then
    fail "E2E recovery rejection: tampered asset should be detected by sha256sum -c"
else
    pass "E2E recovery rejection: tampered asset detected by sha256sum -c"
fi

# ── 10i. Candidate and final identity contracts ──
# (Before promotion, the registry_digest is "PENDING" — not a valid sha256 hash)
E2E_PENDING_DIR=$(mktemp -d "$TEST_BASE/e2e-pending-XXXXXX")
cat > "$E2E_PENDING_DIR/candidate.json" <<CANDIDATE
{
  "version": "${E2E_VERSION}",
  "source_sha": "${E2E_SHA}",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "candidate_image_id": "${E2E_IMAGE_ID}",
  "registry_digest": "PENDING",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_REGISTRY}/${E2E_IMAGE_NAME}:${E2E_VERSION}",
  "workflow_run_id": "${E2E_RUN_ID}",
  "run_attempt": "${E2E_RUN_ATTEMPT}"
}
CANDIDATE

# PENDING is NOT a valid sha256 digest — field validation should reject it
if validate_release_manifest_fields "$E2E_PENDING_DIR/candidate.json" > /dev/null 2>&1; then
    fail "E2E pending digest: candidate with PENDING digest should fail field validation"
else
    pass "E2E pending digest: PENDING correctly rejected by field validator"
fi

# Candidate-mode validation must accept the same prepublication record.
if validate_candidate_record_fields "$E2E_PENDING_DIR/candidate.json" > /dev/null 2>&1; then
    pass "Candidate identity: PENDING accepted only in candidate mode"
else
    fail "Candidate identity: valid prepublication record rejected"
fi

CAND_TEST_DIR=$(mktemp -d "$TEST_BASE/candidate-package-XXXXXX")
cp "$E2E_PENDING_DIR/candidate.json" "$CAND_TEST_DIR/candidate-record.json"
create_test_sbom "$CAND_TEST_DIR/backend-sbom.cdx.json" backend
create_test_sbom "$CAND_TEST_DIR/frontend-sbom.cdx.json" frontend
create_test_sbom "$CAND_TEST_DIR/container-sbom.cdx.json" container
printf '%064d\n' 0 > "$CAND_TEST_DIR/image-archive.sha256"
(cd "$CAND_TEST_DIR" && sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json candidate-record.json image-archive.sha256 > SHA256SUMS.prepub)
if bash "$SCRIPT_DIR/validate-release-assets.sh" --candidate "$CAND_TEST_DIR" >/dev/null 2>&1; then
    pass "Candidate package: production validator accepts complete candidate"
else
    fail "Candidate package: complete candidate rejected"
fi
if finalize_candidate_assets "$CAND_TEST_DIR" "$CAND_TEST_DIR-final" "$E2E_DIGEST" \
     "$E2E_SHA" "$E2E_VERSION" "$E2E_IMAGE_ID" "$E2E_REGISTRY/$E2E_IMAGE_NAME:$E2E_VERSION" "$E2E_ORCH_SHA" >/dev/null 2>&1 &&
   bash "$SCRIPT_DIR/validate-release-assets.sh" "$CAND_TEST_DIR-final" >/dev/null 2>&1 &&
   cmp <(grep -E '  (backend|frontend|container)-sbom\.cdx\.json$' "$CAND_TEST_DIR/SHA256SUMS.prepub") \
       <(grep -E '  (backend|frontend|container)-sbom\.cdx\.json$' "$CAND_TEST_DIR-final/SHA256SUMS") >/dev/null; then
    pass "Candidate package: production finalization preserves original SBOM hashes"
else
    fail "Candidate package: production finalization failed"
fi
cp "$CAND_TEST_DIR/SHA256SUMS.prepub" "$TEST_BASE/candidate-sums"
printf '%064d  ../outside.txt' 0 >> "$CAND_TEST_DIR/SHA256SUMS.prepub"
if bash "$SCRIPT_DIR/validate-release-assets.sh" --candidate "$CAND_TEST_DIR" >/dev/null 2>&1; then
    fail "Candidate package: unsafe unterminated checksum accepted"
else
    pass "Candidate package: unsafe unterminated checksum rejected"
fi
cp "$TEST_BASE/candidate-sums" "$CAND_TEST_DIR/SHA256SUMS.prepub"
echo extra > "$CAND_TEST_DIR/.extra"
if bash "$SCRIPT_DIR/validate-release-assets.sh" --candidate "$CAND_TEST_DIR" >/dev/null 2>&1; then
    fail "Candidate package: hidden extra asset accepted"
else
    pass "Candidate package: hidden extra asset rejected"
fi

# ── 10j. Promoted manifest passes field validation ──
# After promotion, the registry_digest is a real sha256 hash
cat > "$E2E_PENDING_DIR/promoted.json" <<MANIFEST
{
  "version": "${E2E_VERSION}",
  "source_sha": "${E2E_SHA}",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "candidate_image_id": "${E2E_IMAGE_ID}",
  "registry_digest": "${E2E_DIGEST}",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_REGISTRY}/${E2E_IMAGE_NAME}:${E2E_VERSION}",
  "workflow_run_id": "${E2E_RUN_ID}",
  "run_attempt": "${E2E_RUN_ATTEMPT}"
}
MANIFEST

if validate_release_manifest_fields "$E2E_PENDING_DIR/promoted.json" > /dev/null 2>&1; then
    pass "E2E promoted manifest: field validation passes after digest fill"
else
    fail "E2E promoted manifest: should pass field validation"
fi

# Use the production decision function for idempotent and maintenance releases.
for spec in "1.0.0|NOT_FOUND|NO_CURRENT_LATEST" \
            "1.0.0|EXISTS:$E2E_DIGEST|1.0.0|SAME_VERSION_SAME_DIGEST" \
            "1.0.0|EXISTS:$E2E_DIGEST|2.0.0|MAINTENANCE_NOOP" \
            "2.0.0|EXISTS:$E2E_DIGEST|1.0.0|ALLOW"; do
    decision_version="${spec%%|*}"
    decision_expected="${spec##*|}"
    decision_state="${spec#*|}"
    decision_state="${decision_state%|*}"
    if [ "$(decide_verified_promotion "$decision_version" "$E2E_DIGEST" "$decision_state")" = "$decision_expected" ]; then
        pass "Verified stable promotion: $decision_expected"
    else
        fail "Verified stable promotion: expected $decision_expected"
    fi
done

# ── 10k. Downgrade guard integration: no current latest → NO_CURRENT_LATEST ──
# Uses setup_curl_mock (defined in section 9) to mock check_tag_via_api
setup_curl_mock "200" '{"token":"test-token-value"}' "404" \
    '{"errors":[{"code":"MANIFEST_UNKNOWN","message":"manifest unknown"}]}' \
    ""
export GH_ACTOR="test" GH_TOKEN="test-token"
DG_RESULT=$(PATH="$MOCK_BIN:$PATH" check_downgrade_guard "1.0.0" "$E2E_REGISTRY" "$E2E_IMAGE_NAME" "$E2E_DIGEST" 2>/dev/null) || true
if [ "$DG_RESULT" = "NO_CURRENT_LATEST" ]; then
    pass "E2E downgrade guard: no current latest → NO_CURRENT_LATEST"
else
    fail "E2E downgrade guard: expected NO_CURRENT_LATEST, got '$DG_RESULT'"
fi

# ── 10l. Downgrade guard: registry error → REGISTRY_ERROR (fail-closed) ──
# Token exchange succeeds but manifest request fails with curl exit 7 (connect failure)
cat > "$MOCK_BIN/curl" <<'CURLMOCK'
#!/bin/bash
CALL_FILE="$(dirname "$0")/.curl_call_count"
if [ ! -f "$CALL_FILE" ]; then echo "0" > "$CALL_FILE"; fi
CALL=$(cat "$CALL_FILE")
CALL=$((CALL + 1))
echo "$CALL" > "$CALL_FILE"
OUTPUT_FILE=""
for i in "$@"; do
    case "$prev" in
        -o) OUTPUT_FILE="$i" ;;
    esac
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
DG_RESULT2=$(PATH="$MOCK_BIN:$PATH" check_downgrade_guard "1.0.0" "$E2E_REGISTRY" "$E2E_IMAGE_NAME" "$E2E_DIGEST" 2>/dev/null) || true
if [[ "$DG_RESULT2" == REGISTRY_ERROR* ]] || [[ "$DG_RESULT2" == UNKNOWN* ]]; then
    pass "E2E downgrade guard: registry error → fail-closed"
else
    fail "E2E downgrade guard: expected fail-closed on registry error, got '$DG_RESULT2'"
fi

# ── 10m. Downgrade guard: prerelease candidate → BLOCK_PRERELEASE ──
# No mock needed — prerelease check happens before registry call
DG_RESULT3=$(check_downgrade_guard "1.0.0-rc.1" "$E2E_REGISTRY" "$E2E_IMAGE_NAME" "$E2E_DIGEST" 2>/dev/null) || true
if [ "$DG_RESULT3" = "BLOCK_PRERELEASE" ]; then
    pass "E2E downgrade guard: prerelease candidate correctly blocked"
else
    fail "E2E downgrade guard: expected BLOCK_PRERELEASE, got '$DG_RESULT3'"
fi

# ── 10n. SHA256SUMS final integrity: manifest checksum included ──
E2E_SUMS_DIR=$(mktemp -d "$TEST_BASE/e2e-sums-XXXXXX")

create_test_sbom "$E2E_SUMS_DIR/backend-sbom.cdx.json" "backend"
create_test_sbom "$E2E_SUMS_DIR/frontend-sbom.cdx.json" "frontend"
create_test_sbom "$E2E_SUMS_DIR/container-sbom.cdx.json" "container"

# Prepub checksums (SBOMs only)
(cd "$E2E_SUMS_DIR" && sha256sum backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json > SHA256SUMS.prepub)

# Create manifest and extend checksums
cat > "$E2E_SUMS_DIR/release-manifest.json" <<MANIFEST
{
  "version": "${E2E_VERSION}",
  "source_sha": "${E2E_SHA}",
  "orchestration_sha": "${E2E_ORCH_SHA}",
  "candidate_image_id": "${E2E_IMAGE_ID}",
  "registry_digest": "${E2E_DIGEST}",
  "expected_digest": "${E2E_PREPUSH_DIGEST}",
  "registry_image": "${E2E_REGISTRY}/${E2E_IMAGE_NAME}:${E2E_VERSION}",
  "workflow_run_id": "${E2E_RUN_ID}",
  "run_attempt": "${E2E_RUN_ATTEMPT}"
}
MANIFEST

(cd "$E2E_SUMS_DIR" && cp SHA256SUMS.prepub SHA256SUMS && sha256sum release-manifest.json >> SHA256SUMS && rm -f SHA256SUMS.prepub)

# Verify SHA256SUMS covers all 4 files
SUMS_LINE_COUNT=$(wc -l < "$E2E_SUMS_DIR/SHA256SUMS")
if [ "$SUMS_LINE_COUNT" -eq 4 ]; then
    # Verify all checksums pass
    if (cd "$E2E_SUMS_DIR" && sha256sum -c SHA256SUMS > /dev/null 2>&1); then
        pass "E2E SHA256SUMS: covers all 4 assets with valid checksums"
    else
        fail "E2E SHA256SUMS: checksum verification failed"
    fi
else
    fail "E2E SHA256SUMS: expected 4 entries, got $SUMS_LINE_COUNT"
fi

# ── verify_original_run_identity tests (FINAL-03) ──
# Uses PATH-override mock gh to test the shared run identity verification function.
echo ""
echo "── verify_original_run_identity tests ──"

VORI_DIR=$(mktemp -d "$TEST_BASE/vori-XXXXXX")
VORI_MOCK_BIN=$(mktemp -d "$TEST_BASE/vori-mock-XXXXXX")

# Create a valid manifest for testing
cat > "$VORI_DIR/manifest.json" <<VMANIFEST
{
  "version": "1.0.0",
  "source_sha": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "orchestration_sha": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
  "candidate_image_id": "sha256:cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc",
  "registry_digest": "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd",
  "expected_digest": "sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd",
  "registry_image": "ghcr.io/test/nyravio:1.0.0",
  "workflow_run_id": "12345",
  "run_attempt": "1"
}
VMANIFEST

# Helper to create mock gh that returns specific API response
create_mock_gh() {
    local exit_code="$1"
    local response="$2"
    cat > "$VORI_MOCK_BIN/gh" <<GHMOCK
#!/bin/bash
[ "\$1" = api ] && [ "\$2" = repos/test/repo/actions/runs/12345/attempts/1 ] || exit 99
echo '$response'
exit $exit_code
GHMOCK
    chmod +x "$VORI_MOCK_BIN/gh"
}

# 11a. Valid run — matching head_sha, correct workflow, correct attempt
create_mock_gh 0 '{"id":12345,"head_branch":"main","event":"workflow_dispatch","head_repository":{"full_name":"test/repo"},"head_sha":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","path":".github/workflows/release.yml","run_attempt":"1"}'
if PATH="$VORI_MOCK_BIN:$PATH" verify_original_run_identity "$VORI_DIR/manifest.json" \
     "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" "test/repo" > /dev/null 2>&1; then
    pass "verify_original_run_identity: valid run accepted"
else
    fail "verify_original_run_identity: valid run should be accepted"
fi

# 11b. Valid run with @ref suffix in workflow path
create_mock_gh 0 '{"id":12345,"head_branch":"main","event":"workflow_dispatch","head_repository":{"full_name":"test/repo"},"head_sha":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","path":".github/workflows/release.yml@refs/heads/main","run_attempt":"1"}'
if PATH="$VORI_MOCK_BIN:$PATH" verify_original_run_identity "$VORI_DIR/manifest.json" \
     "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" "test/repo" > /dev/null 2>&1; then
    pass "verify_original_run_identity: workflow path with @ref suffix accepted"
else
    fail "verify_original_run_identity: workflow path with @ref suffix should be accepted"
fi

# Reject a release workflow from an unauthorized branch.
create_mock_gh 0 '{"id":12345,"head_branch":"feature/test","event":"workflow_dispatch","head_repository":{"full_name":"test/repo"},"head_sha":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","path":".github/workflows/release.yml@refs/heads/feature/test","run_attempt":1}'
if PATH="$VORI_MOCK_BIN:$PATH" verify_original_run_identity "$VORI_DIR/manifest.json" \
     "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" "test/repo" >/dev/null 2>&1; then
    fail "Original run identity: unauthorized branch accepted"
else
    pass "Original run identity: unauthorized branch rejected"
fi

# 11c. Wrong head_sha → rejected
create_mock_gh 0 '{"id":12345,"head_branch":"main","event":"workflow_dispatch","head_repository":{"full_name":"test/repo"},"head_sha":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee","path":".github/workflows/release.yml","run_attempt":"1"}'
if PATH="$VORI_MOCK_BIN:$PATH" verify_original_run_identity "$VORI_DIR/manifest.json" \
     "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" "test/repo" > /dev/null 2>&1; then
    fail "verify_original_run_identity: wrong head_sha should be rejected"
else
    pass "verify_original_run_identity: wrong head_sha rejected"
fi

# 11d. Wrong workflow path → rejected
create_mock_gh 0 '{"id":12345,"head_branch":"main","event":"workflow_dispatch","head_repository":{"full_name":"test/repo"},"head_sha":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","path":".github/workflows/ci.yml","run_attempt":"1"}'
if PATH="$VORI_MOCK_BIN:$PATH" verify_original_run_identity "$VORI_DIR/manifest.json" \
     "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" "test/repo" > /dev/null 2>&1; then
    fail "verify_original_run_identity: wrong workflow should be rejected"
else
    pass "verify_original_run_identity: wrong workflow path rejected"
fi

# 11e. Wrong run_attempt → rejected
create_mock_gh 0 '{"id":12345,"head_branch":"main","event":"workflow_dispatch","head_repository":{"full_name":"test/repo"},"head_sha":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","path":".github/workflows/release.yml","run_attempt":"2"}'
if PATH="$VORI_MOCK_BIN:$PATH" verify_original_run_identity "$VORI_DIR/manifest.json" \
     "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" "test/repo" > /dev/null 2>&1; then
    fail "verify_original_run_identity: wrong attempt should be rejected"
else
    pass "verify_original_run_identity: wrong run_attempt rejected"
fi

# 11f. API failure (gh exits non-zero) → rejected
create_mock_gh 1 ''
if PATH="$VORI_MOCK_BIN:$PATH" verify_original_run_identity "$VORI_DIR/manifest.json" \
     "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" "test/repo" > /dev/null 2>&1; then
    fail "verify_original_run_identity: API failure should be rejected"
else
    pass "verify_original_run_identity: API failure rejected"
fi

# 11g. Missing manifest file → rejected
if PATH="$VORI_MOCK_BIN:$PATH" verify_original_run_identity "$VORI_DIR/nonexistent.json" \
     "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" "test/repo" > /dev/null 2>&1; then
    fail "verify_original_run_identity: missing manifest should be rejected"
else
    pass "verify_original_run_identity: missing manifest rejected"
fi

# 11h. Empty expected_orch_sha → rejected
create_mock_gh 0 '{"id":12345,"head_branch":"main","event":"workflow_dispatch","head_repository":{"full_name":"test/repo"},"head_sha":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","path":".github/workflows/release.yml","run_attempt":"1"}'
if PATH="$VORI_MOCK_BIN:$PATH" verify_original_run_identity "$VORI_DIR/manifest.json" \
     "" "test/repo" > /dev/null 2>&1; then
    fail "verify_original_run_identity: empty orch_sha should be rejected"
else
    pass "verify_original_run_identity: empty expected_orch_sha rejected"
fi

# 11i. Manifest missing run fields → rejected
cat > "$VORI_DIR/manifest-no-run.json" <<VMANIFEST
{
  "version": "1.0.0",
  "source_sha": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "orchestration_sha": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
}
VMANIFEST
create_mock_gh 0 '{"id":12345,"head_branch":"main","event":"workflow_dispatch","head_repository":{"full_name":"test/repo"},"head_sha":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","path":".github/workflows/release.yml","run_attempt":"1"}'
if PATH="$VORI_MOCK_BIN:$PATH" verify_original_run_identity "$VORI_DIR/manifest-no-run.json" \
     "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" "test/repo" > /dev/null 2>&1; then
    fail "verify_original_run_identity: missing run fields should be rejected"
else
    pass "verify_original_run_identity: missing run fields rejected"
fi

# ── verify_attestation_provenance tests (FIX-05) ──
# Uses PATH-override mock gh to test provenance source commit binding.
echo ""
echo "── verify_attestation_provenance tests ──"

VAP_MOCK_BIN=$(mktemp -d "$TEST_BASE/vap-mock-XXXXXX")

VAP_SHA="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
VAP_IMAGE="oci://ghcr.io/test/nyravio@sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
VAP_REPO="test/repo"
VAP_WORKFLOW="https://github.com/test/repo/.github/workflows/release.yml@refs/heads/main"

# Helper to create mock gh for attestation verify
create_mock_att_gh() {
    local exit_code="$1"
    local output="$2"
    cat > "$VAP_MOCK_BIN/gh" <<MOCK
#!/bin/bash
[ "\$1" = attestation ] && [ "\$2" = verify ] || exit 99
case " \$* " in
    *" --signer-repo "*|*" --signer-workflow "*) exit 99 ;;
esac
case " \$* " in
    *" --cert-identity $VAP_WORKFLOW "*) ;;
    *) exit 99 ;;
esac
echo "Loaded artifact digest" >&2
echo '$output'
exit $exit_code
MOCK
    chmod +x "$VAP_MOCK_BIN/gh"
}

# 12a. Valid attestation with matching source commit
VALID_ATT_OUTPUT='[{"verificationResult":{"statement":{"predicate":{"buildDefinition":{"resolvedDependencies":[{"uri":"git+https://github.com/test/repo","digest":{"gitCommit":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}]}}}}}]'
create_mock_att_gh 0 "$VALID_ATT_OUTPUT"
if PATH="$VAP_MOCK_BIN:$PATH" verify_attestation_provenance "$VAP_IMAGE" "$VAP_REPO" \
     "$VAP_WORKFLOW" "$VAP_SHA" > /dev/null 2>&1; then
    pass "verify_attestation_provenance: valid attestation with matching source"
else
    fail "verify_attestation_provenance: valid attestation should succeed"
fi

# 12b. Valid attestation with wrong source commit
WRONG_SHA_ATT='[{"verificationResult":{"statement":{"predicate":{"buildDefinition":{"resolvedDependencies":[{"uri":"git+https://github.com/test/repo","digest":{"gitCommit":"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"}}]}}}}}]'
create_mock_att_gh 0 "$WRONG_SHA_ATT"
if PATH="$VAP_MOCK_BIN:$PATH" verify_attestation_provenance "$VAP_IMAGE" "$VAP_REPO" \
     "$VAP_WORKFLOW" "$VAP_SHA" > /dev/null 2>&1; then
    fail "verify_attestation_provenance: wrong source commit should be rejected"
else
    pass "verify_attestation_provenance: wrong source commit rejected"
fi

# 12c. Attestation verification failure (exit 1)
create_mock_att_gh 1 '{"message":"verification failed"}'
if PATH="$VAP_MOCK_BIN:$PATH" verify_attestation_provenance "$VAP_IMAGE" "$VAP_REPO" \
     "$VAP_WORKFLOW" "$VAP_SHA" > /dev/null 2>&1; then
    fail "verify_attestation_provenance: gh failure should be rejected"
else
    pass "verify_attestation_provenance: gh failure rejected"
fi

# 12d. Valid attestation but no source commit in provenance (warn, pass)
NO_SOURCE_ATT='[{"verificationResult":{"statement":{"predicate":{"buildDefinition":{"resolvedDependencies":[]}}}}}]'
create_mock_att_gh 0 "$NO_SOURCE_ATT"
if PATH="$VAP_MOCK_BIN:$PATH" verify_attestation_provenance "$VAP_IMAGE" "$VAP_REPO" \
     "$VAP_WORKFLOW" "$VAP_SHA" > /dev/null 2>&1; then
    fail "verify_attestation_provenance: missing source should be rejected (AUD-R23 fail-closed)"
else
    pass "verify_attestation_provenance: missing source commit correctly rejected"
fi

# 12e. Missing arguments
if verify_attestation_provenance "" "$VAP_REPO" "$VAP_WORKFLOW" "$VAP_SHA" > /dev/null 2>&1; then
    fail "verify_attestation_provenance: empty image_ref should be rejected"
else
    pass "verify_attestation_provenance: empty image_ref rejected"
fi

# 12f. AUD-R10: Wrong repository URI in provenance
WRONG_REPO_ATT='[{"verificationResult":{"statement":{"predicate":{"buildDefinition":{"resolvedDependencies":[{"uri":"git+https://github.com/evil/repo","digest":{"gitCommit":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}]}}}}}]'
create_mock_att_gh 0 "$WRONG_REPO_ATT"
if PATH="$VAP_MOCK_BIN:$PATH" verify_attestation_provenance "$VAP_IMAGE" "$VAP_REPO" \
     "$VAP_WORKFLOW" "$VAP_SHA" > /dev/null 2>&1; then
    fail "verify_attestation_provenance: wrong repository URI should be rejected"
else
    pass "verify_attestation_provenance: wrong repository URI rejected (AUD-R10)"
fi

# 12g. AUD-R16: Valid provenance with workflow path in predicate
VALID_WF_ATT='[{"verificationResult":{"statement":{"predicate":{"buildDefinition":{"externalParameters":{"workflow":{"path":".github/workflows/release.yml"}},"resolvedDependencies":[{"uri":"git+https://github.com/test/repo","digest":{"gitCommit":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}]}}}}}]'
create_mock_att_gh 0 "$VALID_WF_ATT"
if PATH="$VAP_MOCK_BIN:$PATH" verify_attestation_provenance "$VAP_IMAGE" "$VAP_REPO" \
     "$VAP_WORKFLOW" "$VAP_SHA" > /dev/null 2>&1; then
    pass "verify_attestation_provenance: workflow path verified (AUD-R16)"
else
    fail "verify_attestation_provenance: valid workflow path should pass"
fi

# 12h. AUD-R16: Wrong workflow path in provenance
WRONG_WF_ATT='[{"verificationResult":{"statement":{"predicate":{"buildDefinition":{"externalParameters":{"workflow":{"path":".github/workflows/ci.yml"}},"resolvedDependencies":[{"uri":"git+https://github.com/test/repo","digest":{"gitCommit":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}]}}}}}]'
create_mock_att_gh 0 "$WRONG_WF_ATT"
if PATH="$VAP_MOCK_BIN:$PATH" verify_attestation_provenance "$VAP_IMAGE" "$VAP_REPO" \
     "$VAP_WORKFLOW" "$VAP_SHA" > /dev/null 2>&1; then
    fail "verify_attestation_provenance: wrong workflow path should be rejected"
else
    pass "verify_attestation_provenance: wrong workflow path rejected (AUD-R16)"
fi

echo ""

# ══════════════════════════════════════════════════
# 13. FR-18: CI / Release Gate parity (structural)
# ══════════════════════════════════════════════════
echo "── 13. FR-18: CI / Release Gate parity ──"

# Source the gate check manifest
GATE_CHECK_SCRIPT="$SCRIPT_DIR/release-gate-checks.sh"
CI_WORKFLOW=".github/workflows/ci.yml"
RELEASE_WORKFLOW=".github/workflows/release.yml"

if [ ! -f "$GATE_CHECK_SCRIPT" ]; then
    fail "FR-18 gate check manifest not found: $GATE_CHECK_SCRIPT"
elif [ ! -f "$CI_WORKFLOW" ]; then
    fail "CI workflow not found: $CI_WORKFLOW"
elif [ ! -f "$RELEASE_WORKFLOW" ]; then
    fail "Release workflow not found: $RELEASE_WORKFLOW"
else
    # 13a. Source the manifest and run parity check
    # shellcheck source=release-gate-checks.sh
    source "$GATE_CHECK_SCRIPT"
    if verify_gate_parity "$CI_WORKFLOW" "$RELEASE_WORKFLOW" > /dev/null 2>&1; then
        pass "FR-18: all ${#GATE_CHECKS[@]} gate checks present in both CI and Release workflows"
    else
        fail "FR-18: gate parity check failed — CI and Release workflows have diverged"
        verify_gate_parity "$CI_WORKFLOW" "$RELEASE_WORKFLOW" 2>&1 | head -20
    fi

    # 13b. Verify CI Quality Gate lists all expected CI job names
    CI_QG_JOBS="backend frontend postgres-integration sbom safety secret-scanning infrastructure docker-smoke"
    for job in $CI_QG_JOBS; do
        if ! grep -qF "$job" "$CI_WORKFLOW"; then
            fail "FR-18: CI workflow missing expected job reference: $job"
        fi
    done
    pass "FR-18: CI Quality Gate references all expected job names"

    # 13c. Verify release SEC-04 required job list matches CI job display names
    RELEASE_REQUIRED_JOBS=(
        "Backend"
        "Frontend"
        "PostgreSQL Integration Tests"
        "SBOM Generation"
        "Repository safety"
        "Secret scanning"
        "Infrastructure regression tests"
        "Docker smoke test"
        "Quality Gate"
    )
    for job_name in "${RELEASE_REQUIRED_JOBS[@]}"; do
        if ! grep -qF "\"$job_name\"" "$RELEASE_WORKFLOW"; then
            fail "FR-18: Release workflow SEC-04 missing required job: $job_name"
        fi
    done
    pass "FR-18: Release SEC-04 lists all ${#RELEASE_REQUIRED_JOBS[@]} required CI job names"

    # 13d. Verify release integration job runs infrastructure tests
    if extract_job_section "$RELEASE_WORKFLOW" "release-integration" | grep -qF "test-infrastructure.sh"; then
        pass "FR-18: Release integration job includes infrastructure regression tests"
    else
        fail "FR-18: Release integration job missing infrastructure regression tests"
    fi

    # 13e. AUD-R27: Verify extract_job_section correctly scopes to job boundaries
    # Create synthetic workflows to confirm markers in the wrong job are rejected.
    PARITY_TMP=$(mktemp -d)
    cat > "$PARITY_TMP/ci.yml" <<'SYNTH_CI'
name: CI
on: push
jobs:
  backend:
    name: Backend
    runs-on: ubuntu-latest
    steps:
      - run: ./gradlew clean build --no-daemon
  frontend:
    name: Frontend
    runs-on: ubuntu-latest
    steps:
      - run: npm run check
SYNTH_CI
    cat > "$PARITY_TMP/release.yml" <<'SYNTH_REL'
name: Release
on: workflow_dispatch
jobs:
  test:
    name: Test
    runs-on: ubuntu-latest
    steps:
      - run: ./gradlew clean build --no-daemon
      - run: npm run check
SYNTH_REL

    # Positive: marker in correct job section → found
    if extract_job_section "$PARITY_TMP/ci.yml" "backend" | grep -qF "./gradlew clean build --no-daemon"; then
        pass "FR-18/AUD-R27: extract_job_section finds marker in correct CI job"
    else
        fail "FR-18/AUD-R27: extract_job_section missed marker in correct CI job"
    fi

    # Negative: marker NOT in wrong job section → rejected
    if extract_job_section "$PARITY_TMP/ci.yml" "frontend" | grep -qF "./gradlew clean build --no-daemon" 2>/dev/null; then
        fail "FR-18/AUD-R27: extract_job_section found marker in wrong CI job (should be scoped)"
    else
        pass "FR-18/AUD-R27: extract_job_section correctly rejects marker from wrong CI job"
    fi

    # Negative: nonexistent job → extract returns failure
    if extract_job_section "$PARITY_TMP/ci.yml" "nonexistent" > /dev/null 2>&1; then
        fail "FR-18/AUD-R27: extract_job_section should fail for nonexistent job"
    else
        pass "FR-18/AUD-R27: extract_job_section correctly rejects nonexistent job"
    fi

    rm -rf "$PARITY_TMP"
fi

echo ""

# ══════════════════════════════════════════════════
# Summary
# ══════════════════════════════════════════════════
echo "═══════════════════════════════════════════════"
echo " Results: $PASS passed, $FAIL failed, $SKIP skipped"
echo "═══════════════════════════════════════════════"

if [ "$FAIL" -gt 0 ]; then
    exit 1
fi
