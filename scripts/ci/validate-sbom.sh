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
# CycloneDX SBOM validation — type-safe structural validation using Python,
# with optional official JSON Schema validation via check-jsonschema.
#
# Two validation layers:
#   1. Structural type checks (always runs) — catches jq bypasses:
#      "components": "not-an-array", "name": true, missing type field
#   2. Official CycloneDX JSON Schema (runs if check-jsonschema + schemas available)
#
# Schemas stored in scripts/ci/schemas/bom-{1.4,1.5,1.6}.schema.json.
# Download official schemas from:
#   https://raw.githubusercontent.com/CycloneDX/specification/master/schema/bom-1.5.schema.json
#
# Usage:
#   validate-sbom.sh [--strict] <sbom-file> [<sbom-file> ...]
#
# In --strict mode (CI/release gate):
#   - check-jsonschema must be available
#   - CycloneDX schemas must exist in scripts/ci/schemas/
#   - Missing tool or schema is a hard failure
#
# Exit codes:
#   0 — all SBOMs valid
#   1 — validation failure (details on stderr/stdout)
#
set -euo pipefail

STRICT="false"
SBOM_FILES=()
for arg in "$@"; do
    case "$arg" in
        --strict) STRICT="true" ;;
        *) SBOM_FILES+=("$arg") ;;
    esac
done

if [ ${#SBOM_FILES[@]} -eq 0 ]; then
    echo "Usage: $0 [--strict] <sbom-file> [<sbom-file> ...]"
    exit 1
fi
# Reset positional parameters to SBOM files only
set -- "${SBOM_FILES[@]}"

if ! command -v python3 > /dev/null 2>&1; then
    echo "FAIL: python3 is required for SBOM validation"
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
SCHEMA_DIR="$SCRIPT_DIR/schemas"

# ── Layer 1: Type-safe structural validation (always runs) ──
python3 - "$@" <<'PYEOF'
import json
import sys
import os

# Valid CycloneDX component types (spec 1.4-1.6)
VALID_COMPONENT_TYPES = frozenset({
    "application", "framework", "library", "container",
    "platform", "device", "firmware", "file",
    "operating-system", "device-driver", "machine-learning-model", "data",
})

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

    # components — must be non-empty array of objects with valid type field
    components = data.get("components")
    if not isinstance(components, list):
        return f"{basename}: components must be array, got {type(components).__name__}"
    if len(components) == 0:
        return f"{basename}: components array is empty"
    for i, comp in enumerate(components):
        if not isinstance(comp, dict):
            return f"{basename}: components[{i}] must be object, got {type(comp).__name__}"
        # type field — required in CycloneDX
        comp_type = comp.get("type")
        if not isinstance(comp_type, str):
            return f"{basename}: components[{i}].type must be string, got {type(comp_type).__name__}"
        if comp_type not in VALID_COMPONENT_TYPES:
            return f"{basename}: components[{i}].type must be a valid CycloneDX type, got {comp_type!r}"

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

# ── Layer 2: Official CycloneDX JSON Schema validation ──
# In --strict mode: validator and schemas are mandatory (failure if absent).
# In non-strict mode: validation is best-effort (skipped if unavailable).

HAS_VALIDATOR=false
if command -v check-jsonschema > /dev/null 2>&1; then
    HAS_VALIDATOR=true
fi

HAS_SCHEMAS=false
if [ -d "$SCHEMA_DIR" ]; then
    HAS_SCHEMAS=true
fi

if [ "$HAS_VALIDATOR" = "true" ] && [ "$HAS_SCHEMAS" = "true" ]; then
    SCHEMA_ERRORS=0

    # FIX-01: Verify schema file integrity before using for validation.
    # A corrupted or tampered schema could silently weaken validation.
    # Checks ALL schema files: bom-*.schema.json AND transitive $ref
    # dependencies (spdx.schema.json, jsf-0.82.schema.json).
    INTEGRITY_OK=true
    for schema_file in "$SCHEMA_DIR"/*.schema.json; do
        [ -f "$schema_file" ] || continue
        local_sidecar="${schema_file}.sha256"
        if [ ! -f "$local_sidecar" ]; then
            if [ "$STRICT" = "true" ]; then
                echo "FAIL: Missing integrity sidecar for $(basename "$schema_file")"
                INTEGRITY_OK=false
            else
                echo "WARN: No SHA256 sidecar for $(basename "$schema_file") — integrity check skipped"
            fi
            continue
        fi
        # Verify: sidecar format is "<sha256>  <filename>"
        EXPECTED_HASH=$(awk '{print $1}' < "$local_sidecar")
        ACTUAL_HASH=$(sha256sum "$schema_file" | awk '{print $1}')
        if [ "$EXPECTED_HASH" != "$ACTUAL_HASH" ]; then
            echo "FAIL: Schema integrity check failed for $(basename "$schema_file")"
            echo "  Expected: $EXPECTED_HASH"
            echo "  Actual:   $ACTUAL_HASH"
            INTEGRITY_OK=false
        fi
    done

    # In --strict mode, verify transitive $ref dependencies are present.
    # Without them, check-jsonschema will silently skip cross-schema validation.
    if [ "$STRICT" = "true" ]; then
        for dep in spdx.schema.json jsf-0.82.schema.json; do
            if [ ! -f "$SCHEMA_DIR/$dep" ]; then
                echo "FAIL: Missing transitive schema dependency: $dep"
                INTEGRITY_OK=false
            fi
        done
    fi

    if [ "$INTEGRITY_OK" = "false" ]; then
        echo "FAIL: Schema integrity verification failed — cannot trust schema files"
        exit 1
    fi

    for f in "$@"; do
        SPEC_VER=$(python3 -c "import json,sys; print(json.load(open(sys.argv[1])).get('specVersion',''))" "$f" 2>/dev/null)
        SCHEMA="$SCHEMA_DIR/bom-${SPEC_VER}.schema.json"
        if [ ! -f "$SCHEMA" ]; then
            if [ "$STRICT" = "true" ]; then
                echo "FAIL: No schema for specVersion $SPEC_VER (required in --strict mode)"
                SCHEMA_ERRORS=$((SCHEMA_ERRORS + 1))
            else
                echo "WARN: No local schema for specVersion $SPEC_VER — schema validation skipped for $(basename "$f")"
            fi
            continue
        fi
        # AUD-01: --base-uri forces local resolution of $ref dependencies
        # (spdx.schema.json, jsf-0.82.schema.json) from SCHEMA_DIR instead
        # of fetching via the $id HTTP URL. This ensures offline validation
        # using the integrity-verified local schema files.
        if check-jsonschema --schemafile "$SCHEMA" --base-uri "file://${SCHEMA_DIR}/" "$f" > /dev/null 2>&1; then
            echo "SCHEMA: $(basename "$f") validates against CycloneDX $SPEC_VER schema"
        else
            echo "FAIL: $(basename "$f") does not validate against CycloneDX $SPEC_VER schema"
            check-jsonschema --schemafile "$SCHEMA" --base-uri "file://${SCHEMA_DIR}/" "$f" 2>&1 | head -20
            SCHEMA_ERRORS=$((SCHEMA_ERRORS + 1))
        fi
    done
    if [ "$SCHEMA_ERRORS" -gt 0 ]; then
        echo "FAIL: $SCHEMA_ERRORS SBOM(s) failed official schema validation"
        exit 1
    fi
elif [ "$STRICT" = "true" ]; then
    if [ "$HAS_VALIDATOR" = "false" ]; then
        echo "FAIL: check-jsonschema not installed (required in --strict mode)"
        echo "FAIL: Install with: pip install check-jsonschema"
        exit 1
    fi
    if [ "$HAS_SCHEMAS" = "false" ]; then
        echo "FAIL: Schema directory $SCHEMA_DIR not found (required in --strict mode)"
        exit 1
    fi
else
    echo "NOTE: check-jsonschema or local schemas not available — Layer 2 (official schema) validation skipped"
fi
