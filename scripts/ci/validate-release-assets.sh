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
# Validate the exact public release asset set and checksums.
# Usage: validate-release-assets.sh [--strict] DIR
set -euo pipefail

STRICT=()
while [ "$#" -gt 0 ]; do
    case "$1" in
        --strict) STRICT=(--strict); shift ;;
        --*) echo "FAIL: unknown argument $1"; exit 1 ;;
        *) break ;;
    esac
done
if [ "$#" -ne 1 ]; then
    echo "Usage: $0 [--strict] DIR"
    exit 1
fi
DIR="$1"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

# Parse all entries and validate their names before reading any payload file.
# Use bytes to reject NUL/control characters rather than shell read semantics.
python3 - "$DIR" <<'PYEOF'
import hashlib
import re
import stat
import sys
from pathlib import Path

directory = Path(sys.argv[1])
sboms = {"backend-sbom.cdx.json", "frontend-sbom.cdx.json", "container-sbom.cdx.json"}
sums = "SHA256SUMS"
scans = {"grype-nyravio.json", "grype-tika.json", "grype-db.json", "grype-metadata.json"}
payload = sboms | scans | {"release-manifest.json"}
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
except (OSError, ValueError) as exc:
    print(f"FAIL: {exc}", file=sys.stderr)
    sys.exit(1)
print("PASS: exact regular-file set and checksums verified")
PYEOF

python3 - "$DIR" <<'PYEOF'
import json, sys
from pathlib import Path

directory = Path(sys.argv[1])
for service in ("nyravio", "tika", "db"):
    report = json.loads((directory / f"grype-{service}.json").read_text())
    matches = report.get("matches")
    if not isinstance(matches, list):
        raise SystemExit(f"FAIL: invalid Grype report for {service}")
    blocking = [m for m in matches if m.get("vulnerability", {}).get("severity") in ("High", "Critical")]
    if blocking:
        raise SystemExit(f"FAIL: {len(blocking)} release-blocking findings for {service}")
metadata = json.loads((directory / "grype-metadata.json").read_text())
if not isinstance(metadata.get("scanner"), str) or "Version:" not in metadata["scanner"]:
    raise SystemExit("FAIL: missing scanner version")
if not isinstance(metadata.get("database"), str) or "Built:" not in metadata["database"]:
    raise SystemExit("FAIL: missing advisory database build time")
images = metadata.get("images")
if not isinstance(images, list) or {item.get("service") for item in images} != {"nyravio", "tika", "db"}:
    raise SystemExit("FAIL: incomplete deployment image identities")
print("PASS: deployment image scan reports verified")
PYEOF

bash "$SCRIPT_DIR/validate-sbom.sh" "${STRICT[@]}" \
    "$DIR/backend-sbom.cdx.json" "$DIR/frontend-sbom.cdx.json" "$DIR/container-sbom.cdx.json"
# shellcheck source=lib-release.sh
source "$SCRIPT_DIR/lib-release.sh"
validate_release_manifest_fields "$DIR/release-manifest.json"
echo "Asset validation PASSED"
