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
#   - Exact expected asset set (no extra, no missing; rejects directories, FIFOs, symlinks)
#   - SHA256SUMS format, completeness, uniqueness, path safety (single canonical parser)
#   - Each SBOM via validate-sbom.sh
#   - Checksum verification (skipped if format errors found — fail-closed)
#   - Release manifest field format validation (strict digest/SHA patterns)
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

# ── Verify no unexpected entries (count ALL entries, not just regular files) ──
EXPECTED_COUNT=0
for _ in $REQUIRED_FILES; do
    EXPECTED_COUNT=$((EXPECTED_COUNT + 1))
done

# Count every filesystem entry that is not '.' or '..' — includes directories,
# symlinks, FIFOs, sockets, device nodes, and regular files.
# shellcheck disable=SC2012
ACTUAL_COUNT=$(ls -1A "$DIR" | wc -l)
if [ "$ACTUAL_COUNT" -ne "$EXPECTED_COUNT" ]; then
    fail "Expected $EXPECTED_COUNT entries, found $ACTUAL_COUNT"
    echo "    Expected: $REQUIRED_FILES"
    echo "    Actual:"
    ls -1A "$DIR" | sort | sed 's/^/      /'
fi

# ── Verify no symlinks, directories, or special file types inside assets ──
SYMLINK_COUNT=$(find "$DIR" -maxdepth 1 -type l 2>/dev/null | wc -l)
if [ "$SYMLINK_COUNT" -gt 0 ]; then
    fail "Found $SYMLINK_COUNT symlink(s) in assets directory"
fi
DIR_COUNT=$(find "$DIR" -maxdepth 1 -mindepth 1 -type d 2>/dev/null | wc -l)
if [ "$DIR_COUNT" -gt 0 ]; then
    fail "Found $DIR_COUNT subdirectory(ies) in assets directory"
fi
SPECIAL_COUNT=$(find "$DIR" -maxdepth 1 \( -type p -o -type s -o -type b -o -type c \) 2>/dev/null | wc -l)
if [ "$SPECIAL_COUNT" -gt 0 ]; then
    fail "Found $SPECIAL_COUNT special file(s) (FIFO/socket/device) in assets directory"
fi

# Stop if required files are missing (checksum validation needs them)
if [ "$errors" -gt 0 ]; then
    echo ""
    echo "Asset validation FAILED with $errors error(s)"
    exit 1
fi

pass_msg "File set correct ($ACTUAL_COUNT regular files, no special entries)"

# ── Validate SHA256SUMS format and completeness ──
# Single canonical parser: extract checksum and filename from each line using
# a consistent method. Format: 64 hex chars, two spaces, then filename.
echo ""
echo "Validating SHA256SUMS..."

SUMS_FILE="$DIR/SHA256SUMS"
FORMAT_ERRORS=0

LINE_NUM=0
while IFS= read -r line; do
    LINE_NUM=$((LINE_NUM + 1))

    # Single canonical parser: validate format and extract filename in one pass.
    # Expected format: <64 hex chars><two spaces><filename>
    if ! [[ "$line" =~ ^([a-f0-9]{64})\ \ (.+)$ ]]; then
        fail "SHA256SUMS line $LINE_NUM: invalid format: $line"
        FORMAT_ERRORS=$((FORMAT_ERRORS + 1))
        continue
    fi

    # Filename extracted from the same regex match (not a separate awk call)
    file="${BASH_REMATCH[2]}"

    # Path safety: no traversal
    if [[ "$file" == *..* ]]; then
        fail "SHA256SUMS line $LINE_NUM: path traversal: $file"
        FORMAT_ERRORS=$((FORMAT_ERRORS + 1))
    fi

    # Path safety: no absolute paths
    if [[ "$file" == /* ]]; then
        fail "SHA256SUMS line $LINE_NUM: absolute path: $file"
        FORMAT_ERRORS=$((FORMAT_ERRORS + 1))
    fi
done < "$SUMS_FILE"

# Stop before sha256sum -c if format errors found (fail-closed)
if [ "$FORMAT_ERRORS" -gt 0 ]; then
    echo ""
    echo "Asset validation FAILED with $errors error(s) ($FORMAT_ERRORS SHA256SUMS format error(s))"
    exit 1
fi
pass_msg "SHA256SUMS format valid ($LINE_NUM entries)"

# Check: every required checksummed file has exactly one entry
for f in $CHECKSUMMED_FILES; do
    # Match with or without ./ prefix
    COUNT=$(grep -cE "  ${f}$|  \./${f}$" "$SUMS_FILE" || true)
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

# Check: no duplicate filenames (using same extraction as format check)
UNIQUE_FILES=$(grep -oP '(?<=  ).+$' "$SUMS_FILE" | sort -u | wc -l)
if [ "$ENTRY_COUNT" -ne "$UNIQUE_FILES" ]; then
    fail "Duplicate filenames in SHA256SUMS ($ENTRY_COUNT entries, $UNIQUE_FILES unique)"
fi

# Stop before sha256sum if completeness errors found
if [ "$errors" -gt 0 ]; then
    echo ""
    echo "Asset validation FAILED with $errors error(s)"
    exit 1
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

# Source lib-release.sh for validate_release_manifest_fields if available
if [ -f "$SCRIPT_DIR/lib-release.sh" ]; then
    # shellcheck source=lib-release.sh
    source "$SCRIPT_DIR/lib-release.sh"
    if validate_release_manifest_fields release-manifest.json; then
        pass_msg "Release manifest field formats valid"
    else
        fail "Release manifest field format validation failed"
    fi
else
    # Fallback: basic presence check with strict field format validation
    if ! python3 -c "
import json, sys, re

with open('release-manifest.json') as f:
    m = json.load(f)

errors = []

# Required fields must be non-empty strings
required = ['version', 'source_sha', 'registry_digest', 'registry_image', 'workflow_run_id']
for k in required:
    if not isinstance(m.get(k), str) or not m[k]:
        errors.append(f'missing or empty field: {k}')

# Strict format validation
sha = m.get('source_sha', '')
if not re.fullmatch(r'[0-9a-f]{40}', sha):
    errors.append(f'source_sha must be 40 hex chars, got: {sha!r}')

digest = m.get('registry_digest', '')
if not re.fullmatch(r'sha256:[0-9a-f]{64}', digest):
    errors.append(f'registry_digest must match sha256:<64 hex>, got: {digest!r}')

image_id = m.get('candidate_image_id', '')
if image_id and not re.fullmatch(r'sha256:[0-9a-f]{64}', image_id):
    errors.append(f'candidate_image_id must match sha256:<64 hex>, got: {image_id!r}')

run_id = m.get('workflow_run_id', '')
if not re.fullmatch(r'[0-9]+', run_id):
    errors.append(f'workflow_run_id must be numeric, got: {run_id!r}')

if errors:
    for e in errors:
        print(f'FAIL: release-manifest.json: {e}', file=sys.stderr)
    sys.exit(1)
print(f'PASS: release-manifest.json (version={m[\"version\"]}, sha={m[\"source_sha\"][:12]}...)')
"; then
        fail "Release manifest validation failed"
    fi
fi

echo ""
if [ "$errors" -gt 0 ]; then
    echo "Asset validation FAILED with $errors error(s)"
    exit 1
else
    echo "Asset validation PASSED"
fi
