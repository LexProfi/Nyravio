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
# Repository safety check — verifies that no private or sensitive files
# are tracked in the git index. Fail-closed: any git error propagates.
#
# Checks all tracked paths at any depth — not just root-level files.
#
set -euo pipefail

# Legitimate tracked files that match sensitive patterns.
# Only exact root-level paths are allowed; nested matches are always blocked.
ALLOWED_FILES=( ".env.example" )

# Exact root-level paths that must never be tracked
BLOCKED_ROOT_PATHS=(
    .internal
    spec
    CLAUDE.md
    CLAUDE.local.md
    AGENTS.md
    .env
    .claude
    .private
    private_ops
    nyravio-ops
    .release-work
    release-output
    .artifacts
    tools
    backend/tools
    credentials.json
    secrets.yaml
)

# File extensions blocked at any depth
BLOCKED_EXTENSIONS=( '.pem' '.key' '.p12' '.jks' )

# Filenames blocked at any depth
BLOCKED_FILENAMES=( 'CLAUDE.md' 'CLAUDE.local.md' 'AGENTS.md' 'credentials.json' 'secrets.yaml' )

# Directory names blocked at any depth (match /dirname/ anywhere in path)
BLOCKED_DIRNAMES=( '.internal' 'spec' '.claude' '.private' 'private_ops' 'nyravio-ops' '.release-work' 'release-output' '.artifacts' )

# Get full tracked file list (single git call — fail-closed via set -e)
ALL_FILES=$(git ls-files)

if [ -z "$ALL_FILES" ]; then
    echo "PASS: Repository safety — no files tracked"
    exit 0
fi

violations=""

add_violation() {
    violations="${violations}${1}"$'\n'
}

is_allowed() {
    local path="$1"
    for allowed in "${ALLOWED_FILES[@]}"; do
        if [ "$path" = "$allowed" ]; then
            return 0
        fi
    done
    return 1
}

# Phase 1: Exact root paths (as files or as directory prefixes)
for p in "${BLOCKED_ROOT_PATHS[@]}"; do
    # Match exact file OR anything under this path as a directory
    matched=$(echo "$ALL_FILES" | grep -E "^$(printf '%s' "$p" | sed 's/\./\\./g')(/|$)" || true)
    if [ -n "$matched" ]; then
        while IFS= read -r f; do
            is_allowed "$f" || add_violation "$f"
        done <<< "$matched"
    fi
done

# Phase 2: Blocked file extensions at any depth
for ext in "${BLOCKED_EXTENSIONS[@]}"; do
    # Escape dots for regex, match at end of line
    ext_re=$(printf '%s' "$ext" | sed 's/\./\\./g')
    matched=$(echo "$ALL_FILES" | grep -E "${ext_re}$" || true)
    if [ -n "$matched" ]; then
        while IFS= read -r f; do
            is_allowed "$f" || add_violation "$f"
        done <<< "$matched"
    fi
done

# Phase 3: .env and .env.* at any depth
env_files=$(echo "$ALL_FILES" | grep -E '(^|/)\.env($|\.)' || true)
if [ -n "$env_files" ]; then
    while IFS= read -r f; do
        is_allowed "$f" || add_violation "$f"
    done <<< "$env_files"
fi

# Phase 4: Blocked directory names at any depth
for dirname in "${BLOCKED_DIRNAMES[@]}"; do
    # Match dirname as a directory component: dirname/ at start or /dirname/ in middle
    dirname_re=$(printf '%s' "$dirname" | sed 's/\./\\./g')
    matched=$(echo "$ALL_FILES" | grep -E "(^|/)${dirname_re}/" || true)
    if [ -n "$matched" ]; then
        while IFS= read -r f; do
            is_allowed "$f" || add_violation "$f"
        done <<< "$matched"
    fi
done

# Phase 5: Blocked filenames at any depth
for fname in "${BLOCKED_FILENAMES[@]}"; do
    fname_re=$(printf '%s' "$fname" | sed 's/\./\\./g')
    matched=$(echo "$ALL_FILES" | grep -E "(^|/)${fname_re}$" || true)
    if [ -n "$matched" ]; then
        while IFS= read -r f; do
            is_allowed "$f" || add_violation "$f"
        done <<< "$matched"
    fi
done

# Phase 6: *.local.md at any depth
local_md=$(echo "$ALL_FILES" | grep -E '\.local\.md$' || true)
if [ -n "$local_md" ]; then
    while IFS= read -r f; do
        is_allowed "$f" || add_violation "$f"
    done <<< "$local_md"
fi

# Deduplicate and report
if [ -n "$violations" ]; then
    echo "FAIL: Private or sensitive paths are tracked in git:"
    echo "$violations" | sort -u | grep -v '^$'
    exit 1
fi

echo "PASS: Repository safety — no private paths in git index"
