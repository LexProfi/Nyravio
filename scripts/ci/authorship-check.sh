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
# Git authorship verification — checks commits for forbidden AI authorship
# and co-authorship patterns. Uses structured git trailer parsing.
# Fail-closed: git errors propagate rather than being silently swallowed.
#
# Usage:
#   authorship-check.sh <commit-range>
#   authorship-check.sh origin/main..HEAD
#   authorship-check.sh HEAD~5..HEAD
#
# For release gate (full history): authorship-check.sh --all
#
set -euo pipefail

RANGE="${1:-}"

if [ -z "$RANGE" ]; then
    echo "Usage: $0 <commit-range|--all>"
    echo "  Example: $0 origin/main..HEAD"
    echo "  Example: $0 --all"
    exit 1
fi

# Forbidden patterns in Co-authored-by trailers and author identities.
# Case-insensitive matching applied below.
FORBIDDEN_PATTERNS=(
    'noreply@anthropic.com'
    'noreply@openai.com'
    'copilot@github.com'
    'claude <'
    'github copilot <'
    'ai assistant <'
    'claude opus'
    'claude sonnet'
    'claude haiku'
    'chatgpt <'
    'gpt-4 <'
)

# Authorized infrastructure bots (documented reference — not used for bypass;
# bots pass naturally because their identities don't match forbidden patterns)
# shellcheck disable=SC2034
AUTHORIZED_BOTS=(
    'dependabot[bot]'
    'github-actions[bot]'
    'renovate[bot]'
)

# ── Collect commits to check (fail-closed) ──
if [ "$RANGE" = "--all" ]; then
    GIT_ERR=$(mktemp)
    if ! COMMITS=$(git log --format='%H' 2>"$GIT_ERR"); then
        echo "FAIL: git log failed:"
        echo "  $(cat "$GIT_ERR")"
        rm -f "$GIT_ERR"
        exit 1
    fi
    rm -f "$GIT_ERR"
    if [ -z "$COMMITS" ]; then
        echo "FAIL: --all produced zero commits (unexpected for non-empty repository)"
        exit 1
    fi
else
    GIT_ERR=$(mktemp)
    if ! COMMITS=$(git log --format='%H' "$RANGE" 2>"$GIT_ERR"); then
        echo "FAIL: git log failed for range: $RANGE"
        echo "  $(cat "$GIT_ERR")"
        rm -f "$GIT_ERR"
        exit 1
    fi
    rm -f "$GIT_ERR"
    if [ -z "$COMMITS" ]; then
        echo "No commits to check in range: $RANGE"
        exit 0
    fi
fi

COMMIT_COUNT=$(echo "$COMMITS" | wc -l)

# ── Helper: check a value against forbidden patterns ──
check_value() {
    local sha="$1"
    local field="$2"
    local value="$3"
    local value_lower
    value_lower=$(echo "$value" | tr '[:upper:]' '[:lower:]')

    # Check forbidden patterns FIRST — no bypass possible.
    # A bot name in the same value does not exempt it from forbidden checks.
    for pattern in "${FORBIDDEN_PATTERNS[@]}"; do
        if [[ "$value_lower" == *"$pattern"* ]]; then
            echo "FAIL: Commit $sha has forbidden $field:"
            echo "  $value"
            return 1
        fi
    done

    # No forbidden match — value passes (authorized bots pass naturally
    # because their identities don't match any forbidden pattern)
    return 0
}

found=false

while IFS= read -r sha; do
    # Extract Co-authored-by trailers (fail-closed per commit)
    if ! trailers=$(git log -1 --format='%(trailers:key=Co-authored-by,valueonly)' "$sha" 2>&1); then
        echo "FAIL: git log failed reading trailers for commit $sha"
        echo "  $trailers"
        exit 1
    fi

    if [ -n "$trailers" ]; then
        while IFS= read -r trailer_value; do
            [ -z "$trailer_value" ] && continue
            if ! check_value "$sha" "Co-authored-by" "$trailer_value"; then
                found=true
            fi
        done <<< "$trailers"
    fi

    # Extract author identity (fail-closed)
    if ! author_info=$(git log -1 --format='%an <%ae>' "$sha" 2>&1); then
        echo "FAIL: git log failed reading author for commit $sha"
        echo "  $author_info"
        exit 1
    fi

    if [ -n "$author_info" ]; then
        if ! check_value "$sha" "Author" "$author_info"; then
            found=true
        fi
    fi

    # Extract committer identity (fail-closed)
    if ! committer_info=$(git log -1 --format='%cn <%ce>' "$sha" 2>&1); then
        echo "FAIL: git log failed reading committer for commit $sha"
        echo "  $committer_info"
        exit 1
    fi

    if [ -n "$committer_info" ]; then
        if ! check_value "$sha" "Committer" "$committer_info"; then
            found=true
        fi
    fi
done <<< "$COMMITS"

if [ "$found" = true ]; then
    echo ""
    echo "Commits must not attribute authorship to AI assistants."
    echo "Remove the forbidden trailer or change the author and recommit."
    exit 1
fi

echo "PASS: Authorship verification — $COMMIT_COUNT commit(s) checked, no forbidden attribution"
