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
# Validate candidate and final release asset packages using one exact-file
# and checksum contract. Candidate metadata is never a public release asset.
# Usage: validate-release-assets.sh [--strict] [--candidate] DIR
set -euo pipefail

STRICT=()
MODE=final
while [ "$#" -gt 0 ]; do
    case "$1" in
        --strict) STRICT=(--strict); shift ;;
        --candidate) MODE=candidate; shift ;;
        --*) echo "FAIL: unknown argument $1"; exit 1 ;;
        *) break ;;
    esac
done
if [ "$#" -ne 1 ]; then
    echo "Usage: $0 [--strict] [--candidate] DIR"
    exit 1
fi
DIR="$1"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

# Parse all entries and validate their names before reading any payload file.
# Use bytes to reject NUL/control characters rather than shell read semantics.
python3 - "$DIR" "$MODE" <<'PYEOF'
import hashlib
import re
import stat
import sys
from pathlib import Path

directory = Path(sys.argv[1])
candidate = sys.argv[2] == "candidate"
sboms = {"backend-sbom.cdx.json", "frontend-sbom.cdx.json", "container-sbom.cdx.json"}
record = "candidate-record.json" if candidate else "release-manifest.json"
sums = "SHA256SUMS.prepub" if candidate else "SHA256SUMS"
payload = sboms | {record}
if candidate:
    payload.add("image-archive.sha256")
allowed = payload | {sums}

def digest(path):
    with path.open("rb") as stream:
        hasher = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            hasher.update(chunk)
        return hasher.hexdigest()

try:
    if not stat.S_ISDIR(directory.lstat().st_mode):
        raise ValueError("asset directory must be a real directory")
    entries = {entry.name: entry for entry in directory.iterdir()}
    if entries.keys() != allowed:
        raise ValueError(f"incorrect file set: missing={sorted(allowed - entries.keys())!r}, extra={sorted(entries.keys() - allowed)!r}")
    for entry in entries.values():
        if not stat.S_ISREG(entry.lstat().st_mode):
            raise ValueError(f"non-regular asset: {entry.name!r}")
    lines = entries[sums].read_bytes().split(b"\n")
    if lines[-1] == b"":
        lines.pop()
    expected = {}
    for line in lines:
        match = re.fullmatch(rb"([0-9a-f]{64})  ([a-zA-Z0-9_.-]+)", line)
        if not match:
            raise ValueError("invalid checksum entry")
        name = match[2].decode("ascii")
        if name not in payload or name in expected:
            raise ValueError(f"unexpected or duplicate checksum entry: {name!r}")
        expected[name] = match[1].decode("ascii")
    if expected.keys() != payload:
        raise ValueError("incomplete checksum set")
    for name, checksum in expected.items():
        if digest(entries[name]) != checksum:
            raise ValueError(f"checksum mismatch: {name}")
    if candidate and not re.fullmatch(rb"[0-9a-f]{64}\n?", entries["image-archive.sha256"].read_bytes()):
        raise ValueError("invalid archive checksum")
except (OSError, ValueError) as exc:
    print(f"FAIL: {exc}", file=sys.stderr)
    sys.exit(1)
print("PASS: exact regular-file set and checksums verified")
PYEOF

bash "$SCRIPT_DIR/validate-sbom.sh" "${STRICT[@]}" \
    "$DIR/backend-sbom.cdx.json" "$DIR/frontend-sbom.cdx.json" "$DIR/container-sbom.cdx.json"
# shellcheck source=lib-release.sh
source "$SCRIPT_DIR/lib-release.sh"
if [ "$MODE" = candidate ]; then
    validate_candidate_record_fields "$DIR/candidate-record.json"
else
    validate_release_manifest_fields "$DIR/release-manifest.json"
fi
echo "Asset validation PASSED"
