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
# Uses NUL-delimited git output (git ls-files -z) for safe handling of
# filenames containing spaces, Unicode, quotes, backslashes, or newlines.
#
# Git exit code is preserved via temp file (not process substitution)
# to prevent silent failure when git ls-files errors (REG-01).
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

# ── Obtain tracked file list with guaranteed exit code (REG-01) ──
# Process substitution <(cmd) loses the producer's exit code.
# Using a temp file preserves set -e behavior: if git ls-files fails,
# the script exits immediately before reading any partial output.
TMPFILE=$(mktemp)
trap 'rm -f "$TMPFILE"' EXIT

git ls-files -z > "$TMPFILE"

if [ ! -s "$TMPFILE" ]; then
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

# Single-pass check: iterate over all tracked files using NUL-delimited input.
while IFS= read -r -d '' filepath; do
    # Skip explicitly allowed files
    is_allowed "$filepath" && continue

    basename="${filepath##*/}"

    # Phase 1: Exact root paths (as files or as directory prefixes)
    for p in "${BLOCKED_ROOT_PATHS[@]}"; do
        if [[ "$filepath" == "$p" || "$filepath" == "$p/"* ]]; then
            add_violation "$filepath"
            continue 2
        fi
    done

    # Phase 2: Blocked file extensions at any depth
    for ext in "${BLOCKED_EXTENSIONS[@]}"; do
        if [[ "$filepath" == *"$ext" ]]; then
            add_violation "$filepath"
            continue 2
        fi
    done

    # Phase 3: .env and .env.* at any depth
    if [[ "$basename" == ".env" || "$basename" == .env.* ]]; then
        add_violation "$filepath"
        continue
    fi

    # Phase 4: Blocked directory names at any depth
    for dirname in "${BLOCKED_DIRNAMES[@]}"; do
        if [[ "$filepath" == "$dirname/"* || "$filepath" == *"/$dirname/"* ]]; then
            add_violation "$filepath"
            continue 2
        fi
    done

    # Phase 5: Blocked filenames at any depth
    for fname in "${BLOCKED_FILENAMES[@]}"; do
        if [[ "$basename" == "$fname" ]]; then
            add_violation "$filepath"
            continue 2
        fi
    done

    # Phase 6: *.local.md at any depth
    if [[ "$filepath" == *.local.md ]]; then
        add_violation "$filepath"
        continue
    fi

done < "$TMPFILE"

# Deduplicate and report
if [ -n "$violations" ]; then
    echo "FAIL: Private or sensitive paths are tracked in git:"
    echo "$violations" | sort -u | grep -v '^$'
    exit 1
fi

echo "PASS: Repository safety — no private paths in git index"
