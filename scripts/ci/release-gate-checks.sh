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
# FR-18: Shared release gate check manifest and verification.
#
# This file defines the canonical list of validation checks that MUST
# be present in both CI (ci.yml) and the Release Gate (release.yml test job).
# The verify_gate_parity() function is called by test-infrastructure.sh
# to structurally verify both workflows cover all required checks.
#
# Adding a new check? Add its ID and markers here, then add the actual
# step to BOTH ci.yml and release.yml. The parity test will catch drift.
#
set -euo pipefail

# ── Canonical check list ──
# Format: CHECK_ID|CI_MARKER|RELEASE_MARKER
#
# CHECK_ID: human-readable name (used in error messages)
# CI_MARKER: string that MUST appear in ci.yml (step name, script call, etc.)
# RELEASE_MARKER: string that MUST appear in release.yml test/build job steps
#
# Markers are matched as fixed strings (grep -F) in the respective YAML files.
# A marker should be specific enough to avoid false positives.
GATE_CHECKS=(
    "backend-build|./gradlew clean build --no-daemon|./gradlew clean build --no-daemon"
    "postgres-integration|postgresIntegrationTest|postgresIntegrationTest"
    "frontend-typecheck|npm run check|npm run check"
    "frontend-design-audit|npm run check:design|npm run check:design"
    "frontend-lint|npm run lint|npm run lint"
    "frontend-format|npm run format:check|npm run format:check"
    "frontend-unit-tests|npm run test:unit|npm run test:unit"
    "frontend-build|npm run build|npm run build"
    "frontend-e2e|playwright test|playwright test"
    "safety-check|safety-check.sh|safety-check.sh"
    "secret-scanning|gitleaks detect|gitleaks detect"
    "infrastructure-tests|test-infrastructure.sh|test-infrastructure.sh"
    "docker-smoke|smoke-test.sh|smoke-test.sh"
    "sbom-generation|cyclonedxBom|cyclonedxBom"
)

# ── Verify gate parity ──
# Checks that both CI and release workflows contain all required markers.
# Arguments:
#   $1 — path to ci.yml
#   $2 — path to release.yml
# Returns 0 if all checks present in both, 1 otherwise.
verify_gate_parity() {
    local ci_file="$1" release_file="$2"
    local errors=0

    if [ ! -f "$ci_file" ]; then
        echo "FAIL: CI workflow not found: $ci_file"
        return 1
    fi
    if [ ! -f "$release_file" ]; then
        echo "FAIL: Release workflow not found: $release_file"
        return 1
    fi

    for check in "${GATE_CHECKS[@]}"; do
        IFS='|' read -r check_id ci_marker release_marker <<< "$check"

        if ! grep -qF "$ci_marker" "$ci_file"; then
            echo "FAIL: CI workflow missing check '$check_id' (marker: $ci_marker)"
            errors=$((errors + 1))
        fi

        if ! grep -qF "$release_marker" "$release_file"; then
            echo "FAIL: Release workflow missing check '$check_id' (marker: $release_marker)"
            errors=$((errors + 1))
        fi
    done

    if [ "$errors" -gt 0 ]; then
        echo "Gate parity check FAILED: $errors missing check(s)"
        echo "Both CI and Release workflows must cover all ${#GATE_CHECKS[@]} checks"
        return 1
    fi

    echo "Gate parity PASSED: all ${#GATE_CHECKS[@]} checks present in both workflows"
    return 0
}
