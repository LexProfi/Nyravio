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
# Release assets validation — verifies completeness, checksums, and SBOM integrity.
#
# Validates:
#   - Exact expected asset set (no extra, no missing files)
#   - SHA256SUMS format, completeness, uniqueness, path safety
#   - Each SBOM via validate-sbom.sh
#   - Checksum verification
#
# Usage:
#   validate-release-assets.sh <assets-directory>
#
# Exit codes:
#   0 — all assets valid
#   1 — validation failure
#
set -euo pipefail

if [ $# -eq 0 ]; then
    echo "Usage: $0 <assets-directory>"
    exit 1
fi

DIR="$1"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

if [ ! -d "$DIR" ]; then
    echo "FAIL: Assets directory does not exist: $DIR"
    exit 1
fi

# Expected asset set (exact — no more, no fewer)
REQUIRED_FILES="backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json SHA256SUMS release-manifest.json"
CHECKSUMMED_FILES="backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json release-manifest.json"

errors=0
fail() { errors=$((errors + 1)); echo "  FAIL: $1"; }
pass_msg() { echo "  PASS: $1"; }

echo "Validating release assets in $DIR"
echo ""

# ── Verify all required files present ──
for f in $REQUIRED_FILES; do
    if [ ! -f "$DIR/$f" ]; then
        fail "Missing required file: $f"
    fi
done

# ── Verify no unexpected files ──
EXPECTED_COUNT=0
for _ in $REQUIRED_FILES; do
    EXPECTED_COUNT=$((EXPECTED_COUNT + 1))
done
ACTUAL_COUNT=$(find "$DIR" -maxdepth 1 -type f | wc -l)
if [ "$ACTUAL_COUNT" -ne "$EXPECTED_COUNT" ]; then
    fail "Expected $EXPECTED_COUNT files, found $ACTUAL_COUNT"
    echo "    Expected: $REQUIRED_FILES"
    echo "    Actual:"
    find "$DIR" -maxdepth 1 -type f -exec basename {} \; | sort | sed 's/^/      /'
else
    pass_msg "File count correct ($ACTUAL_COUNT files)"
fi

# ── Verify no symlinks or special file types ──
SYMLINK_COUNT=$(find "$DIR" -maxdepth 1 -type l | wc -l)
if [ "$SYMLINK_COUNT" -gt 0 ]; then
    fail "Found $SYMLINK_COUNT symlink(s) in assets directory"
fi

# Stop if required files are missing (checksum validation needs them)
if [ "$errors" -gt 0 ]; then
    echo ""
    echo "Asset validation FAILED with $errors error(s)"
    exit 1
fi

# ── Validate SHA256SUMS format and completeness ──
echo ""
echo "Validating SHA256SUMS..."

SUMS_FILE="$DIR/SHA256SUMS"

# Check format of every line
LINE_NUM=0
while IFS= read -r line; do
    LINE_NUM=$((LINE_NUM + 1))
    # Valid format: 64 hex chars, two spaces (or space+asterisk), then filename
    if ! echo "$line" | grep -qE '^[a-f0-9]{64}  [^ ]'; then
        fail "SHA256SUMS line $LINE_NUM: invalid format: $line"
    fi

    # Extract filename (second field)
    file=$(echo "$line" | awk '{print $2}')

    # Path safety: no traversal
    if echo "$file" | grep -qF '..'; then
        fail "SHA256SUMS line $LINE_NUM: path traversal: $file"
    fi

    # Path safety: no absolute paths
    if [[ "$file" == /* ]]; then
        fail "SHA256SUMS line $LINE_NUM: absolute path: $file"
    fi
done < "$SUMS_FILE"
pass_msg "SHA256SUMS format valid ($LINE_NUM entries)"

# Check: every required checksummed file has exactly one entry
for f in $CHECKSUMMED_FILES; do
    # Match with or without ./ prefix
    COUNT=$(grep -cE " ${f}$| \./${f}$" "$SUMS_FILE" || true)
    if [ "$COUNT" -eq 0 ]; then
        fail "No checksum entry for: $f"
    elif [ "$COUNT" -gt 1 ]; then
        fail "Duplicate checksum entry for: $f ($COUNT entries)"
    fi
done

# Check: no unrecognized entries
ENTRY_COUNT=$(wc -l < "$SUMS_FILE")
CHECKSUMMED_COUNT=0
for _ in $CHECKSUMMED_FILES; do
    CHECKSUMMED_COUNT=$((CHECKSUMMED_COUNT + 1))
done
if [ "$ENTRY_COUNT" -ne "$CHECKSUMMED_COUNT" ]; then
    fail "SHA256SUMS has $ENTRY_COUNT entries but expected $CHECKSUMMED_COUNT"
fi

# Check: no duplicate filenames
UNIQUE_FILES=$(awk '{print $2}' "$SUMS_FILE" | sort -u | wc -l)
if [ "$ENTRY_COUNT" -ne "$UNIQUE_FILES" ]; then
    fail "Duplicate filenames in SHA256SUMS ($ENTRY_COUNT entries, $UNIQUE_FILES unique)"
fi

pass_msg "SHA256SUMS completeness verified"

# ── Verify checksums ──
echo ""
echo "Verifying checksums..."
cd "$DIR"
if sha256sum -c SHA256SUMS; then
    pass_msg "All checksums match"
else
    fail "Checksum verification failed"
fi

# ── Validate SBOMs ──
echo ""
echo "Validating SBOMs..."
if bash "$SCRIPT_DIR/validate-sbom.sh" \
    backend-sbom.cdx.json frontend-sbom.cdx.json container-sbom.cdx.json; then
    pass_msg "All SBOMs structurally valid"
else
    fail "SBOM validation failed"
fi

# ── Validate release manifest ──
echo ""
echo "Validating release manifest..."
if ! python3 -c "
import json, sys
with open('release-manifest.json') as f:
    m = json.load(f)
required = ['version', 'source_sha', 'registry_digest', 'registry_image', 'workflow_run_id']
for k in required:
    if not isinstance(m.get(k), str) or not m[k]:
        print(f'FAIL: release-manifest.json missing or empty field: {k}', file=sys.stderr)
        sys.exit(1)
print(f'PASS: release-manifest.json (version={m[\"version\"]}, sha={m[\"source_sha\"][:12]}...)')
"; then
    fail "Release manifest validation failed"
fi

echo ""
if [ "$errors" -gt 0 ]; then
    echo "Asset validation FAILED with $errors error(s)"
    exit 1
else
    echo "Asset validation PASSED"
fi
