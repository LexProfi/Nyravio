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
# Git authorship verification — checks commit trailers for forbidden
# AI co-authorship patterns. Uses structured git trailer parsing.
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

# Collect commits to check
if [ "$RANGE" = "--all" ]; then
    COMMITS=$(git log --format='%H')
else
    COMMITS=$(git log --format='%H' "$RANGE" 2>/dev/null || true)
fi

if [ -z "$COMMITS" ]; then
    echo "No commits to check in range: $RANGE"
    exit 0
fi

# Forbidden patterns in Co-authored-by trailers
# These match AI assistant attribution, not human names
FORBIDDEN_TRAILER_VALUES=(
    'noreply@anthropic.com'
    'noreply@openai.com'
    'copilot@github.com'
    'Claude <'
    'GitHub Copilot <'
    'AI Assistant <'
)

found=false

while IFS= read -r sha; do
    # Use git interpret-trailers to extract structured trailers
    trailers=$(git log -1 --format='%(trailers:key=Co-authored-by,valueonly)' "$sha" 2>/dev/null || true)

    if [ -n "$trailers" ]; then
        while IFS= read -r trailer_value; do
            [ -z "$trailer_value" ] && continue
            for pattern in "${FORBIDDEN_TRAILER_VALUES[@]}"; do
                if [[ "$trailer_value" == *"$pattern"* ]]; then
                    echo "FAIL: Commit $sha has forbidden Co-authored-by trailer:"
                    echo "  $trailer_value"
                    found=true
                    break
                fi
            done
        done <<< "$trailers"
    fi
done <<< "$COMMITS"

if [ "$found" = true ]; then
    echo ""
    echo "Commits must not attribute authorship to AI assistants."
    echo "Remove the Co-authored-by trailer and recommit."
    exit 1
fi

echo "PASS: Authorship verification — no forbidden co-authorship trailers"
