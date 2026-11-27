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
set -euo pipefail

# Legitimate tracked files that match glob patterns
ALLOWED_FILES=".env.example"

# Exact paths that must never be tracked
BLOCKED_PATHS=(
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

# Glob patterns for sensitive file types
BLOCKED_GLOBS=( '*.pem' '*.key' '*.p12' '*.jks' '*.local.md' )

# Directory prefixes to sweep
BLOCKED_DIRS=( .internal/ spec/ .claude/ .private/ private_ops/ nyravio-ops/ )

violations=""

# Phase 1: Exact paths
for p in "${BLOCKED_PATHS[@]}"; do
    files=$(git ls-files -- "$p")
    if [ -n "$files" ]; then
        violations="${violations}${files}"$'\n'
    fi
done

# Phase 2: Glob patterns
for g in "${BLOCKED_GLOBS[@]}"; do
    files=$(git ls-files -- "$g")
    if [ -n "$files" ]; then
        violations="${violations}${files}"$'\n'
    fi
done

# Phase 3: .env.* with explicit exceptions
env_files=$(git ls-files -- '.env.*')
if [ -n "$env_files" ]; then
    while IFS= read -r f; do
        is_allowed=false
        for allowed in $ALLOWED_FILES; do
            if [ "$f" = "$allowed" ]; then
                is_allowed=true
                break
            fi
        done
        if [ "$is_allowed" = false ]; then
            violations="${violations}${f}"$'\n'
        fi
    done <<< "$env_files"
fi

# Phase 4: Directory sweeps
for d in "${BLOCKED_DIRS[@]}"; do
    files=$(git ls-files -- "$d")
    if [ -n "$files" ]; then
        violations="${violations}${files}"$'\n'
    fi
done

if [ -n "$violations" ]; then
    echo "FAIL: Private or sensitive paths are tracked in git:"
    echo "$violations" | sort -u
    exit 1
fi

echo "PASS: Repository safety — no private paths in git index"
