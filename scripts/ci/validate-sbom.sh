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
# CycloneDX SBOM validation — type-safe structural validation using Python.
#
# Validates each SBOM against CycloneDX structural requirements with strict
# type checking. This catches bypasses that jq spot-checks miss:
#   - "components": "not-an-array" (jq length works on strings)
#   - "name": true (jq coerces booleans)
#   - Missing required nested objects
#
# For full official CycloneDX JSON Schema validation, install
# check-jsonschema and store schemas in scripts/ci/schemas/.
#
# Usage:
#   validate-sbom.sh <sbom-file> [<sbom-file> ...]
#
# Exit codes:
#   0 — all SBOMs valid
#   1 — validation failure (details on stderr/stdout)
#
set -euo pipefail

if [ $# -eq 0 ]; then
    echo "Usage: $0 <sbom-file> [<sbom-file> ...]"
    exit 1
fi

if ! command -v python3 > /dev/null 2>&1; then
    echo "FAIL: python3 is required for SBOM validation"
    exit 1
fi

# Type-safe CycloneDX structural validation.
# Uses only Python stdlib (json module) — no pip dependencies.
python3 - "$@" <<'PYEOF'
import json
import sys
import os

def validate_sbom(path):
    """Validate a CycloneDX SBOM with strict type checking."""
    basename = os.path.basename(path)

    try:
        with open(path) as f:
            data = json.load(f)
    except json.JSONDecodeError as e:
        return f"{basename}: Invalid JSON: {e}"
    except OSError as e:
        return f"{basename}: Cannot read file: {e}"

    if not isinstance(data, dict):
        return f"{basename}: Root must be object, got {type(data).__name__}"

    # bomFormat — must be exact string "CycloneDX"
    bom_format = data.get("bomFormat")
    if not isinstance(bom_format, str):
        return f"{basename}: bomFormat must be string, got {type(bom_format).__name__}: {bom_format!r}"
    if bom_format != "CycloneDX":
        return f"{basename}: bomFormat must be 'CycloneDX', got {bom_format!r}"

    # specVersion — must be string matching supported versions
    spec_ver = data.get("specVersion")
    if not isinstance(spec_ver, str):
        return f"{basename}: specVersion must be string, got {type(spec_ver).__name__}: {spec_ver!r}"
    if spec_ver not in ("1.4", "1.5", "1.6"):
        return f"{basename}: specVersion must be 1.4, 1.5, or 1.6, got {spec_ver!r}"

    # components — must be non-empty array of objects
    components = data.get("components")
    if not isinstance(components, list):
        return f"{basename}: components must be array, got {type(components).__name__}"
    if len(components) == 0:
        return f"{basename}: components array is empty"
    for i, comp in enumerate(components):
        if not isinstance(comp, dict):
            return f"{basename}: components[{i}] must be object, got {type(comp).__name__}"

    # metadata — must be object with component.name as non-empty string
    metadata = data.get("metadata")
    if not isinstance(metadata, dict):
        return f"{basename}: metadata must be object, got {type(metadata).__name__}"

    component = metadata.get("component")
    if not isinstance(component, dict):
        return f"{basename}: metadata.component must be object, got {type(component).__name__}"

    name = component.get("name")
    if not isinstance(name, str):
        return f"{basename}: metadata.component.name must be string, got {type(name).__name__}: {name!r}"
    if not name.strip():
        return f"{basename}: metadata.component.name must be non-empty"

    # version in metadata.component — should be string if present
    version = component.get("version")
    if version is not None and not isinstance(version, str):
        return f"{basename}: metadata.component.version must be string, got {type(version).__name__}"

    return None  # Valid

errors = []
for path in sys.argv[1:]:
    err = validate_sbom(path)
    if err:
        print(f"FAIL: {err}", file=sys.stderr)
        errors.append(err)
    else:
        with open(path) as f:
            d = json.load(f)
        n_comp = len(d.get("components", []))
        root = d.get("metadata", {}).get("component", {}).get("name", "?")
        sv = d.get("specVersion", "?")
        print(f"PASS: {os.path.basename(path)} (CycloneDX {sv}, {n_comp} components, root={root})")

if errors:
    sys.exit(1)
PYEOF
