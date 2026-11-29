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
# Format: CHECK_ID|CI_JOB|CI_MARKER|RELEASE_JOB|RELEASE_MARKER
#
# CHECK_ID: human-readable name (used in error messages)
# CI_JOB: job key in ci.yml where the marker MUST appear (e.g., "backend")
# CI_MARKER: string that MUST appear within that CI job section
# RELEASE_JOB: job key in release.yml where the marker MUST appear
# RELEASE_MARKER: string that MUST appear within that Release job section
#
# Markers are matched as fixed strings (grep -F) WITHIN the specified job
# section. This prevents false positives from markers in comments, unrelated
# jobs, or disabled blocks.
GATE_CHECKS=(
    "backend-build|backend|./gradlew clean build --no-daemon|test|./gradlew clean build --no-daemon"
    "postgres-integration|postgres-integration|postgresIntegrationTest|test|postgresIntegrationTest"
    "frontend-typecheck|frontend|npm run check|test|npm run check"
    "frontend-design-audit|frontend|npm run check:design|test|npm run check:design"
    "frontend-lint|frontend|npm run lint|test|npm run lint"
    "frontend-format|frontend|npm run format:check|test|npm run format:check"
    "frontend-unit-tests|frontend|npm run test:unit|test|npm run test:unit"
    "frontend-build|frontend|npm run build|test|npm run build"
    "frontend-e2e|frontend|playwright test|test|playwright test"
    "safety-check|safety|safety-check.sh|test|safety-check.sh"
    "secret-scanning|secret-scanning|gitleaks detect|test|gitleaks detect"
    "infrastructure-tests|infrastructure|test-infrastructure.sh|release-integration|test-infrastructure.sh"
    "docker-smoke|docker-smoke|smoke-test.sh|build|smoke-test.sh"
    "sbom-generation|sbom|cyclonedxBom|sbom|cyclonedxBom"
)

# ── Extract YAML job section ──
# Extracts the content of a specific job from a GitHub Actions workflow YAML.
# Job sections start at "^  <job_key>:" and end at the next "^  <key>:" at
# the same indentation level (2-space indent for top-level job keys).
#
# Arguments:
#   $1 — path to workflow YAML
#   $2 — job key (e.g., "backend", "test", "release-integration")
# Output: the job section content (stdout)
# Returns 0 if job found, 1 if not found.
extract_job_section() {
    local file="$1" job_key="$2"
    local content
    # Match from "^  <job_key>:" to the next top-level job key "^  [a-z]"
    # or end of file. The awk pattern uses exact string match for the job key.
    content=$(awk -v job="  ${job_key}:" '
        BEGIN { found=0 }
        $0 == job || $0 ~ "^" job " " || $0 ~ "^" job "$" {
            found=1; print; next
        }
        found && /^  [a-zA-Z][a-zA-Z0-9_-]*:/ { exit }
        found { print }
    ' "$file")

    if [ -z "$content" ]; then
        return 1
    fi
    echo "$content"
    return 0
}

# ── Verify gate parity ──
# Checks that both CI and release workflows contain all required markers
# within the correct job sections — not just anywhere in the file.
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
        IFS='|' read -r check_id ci_job ci_marker release_job release_marker <<< "$check"

        # Verify marker within CI job section
        local ci_section
        if ! ci_section=$(extract_job_section "$ci_file" "$ci_job"); then
            echo "FAIL: CI job '$ci_job' not found for check '$check_id'"
            errors=$((errors + 1))
        elif ! echo "$ci_section" | grep -qF "$ci_marker"; then
            echo "FAIL: CI job '$ci_job' missing check '$check_id' (marker: $ci_marker)"
            errors=$((errors + 1))
        fi

        # Verify marker within Release job section
        local release_section
        if ! release_section=$(extract_job_section "$release_file" "$release_job"); then
            echo "FAIL: Release job '$release_job' not found for check '$check_id'"
            errors=$((errors + 1))
        elif ! echo "$release_section" | grep -qF "$release_marker"; then
            echo "FAIL: Release job '$release_job' missing check '$check_id' (marker: $release_marker)"
            errors=$((errors + 1))
        fi
    done

    if [ "$errors" -gt 0 ]; then
        echo "Gate parity check FAILED: $errors missing check(s)"
        echo "Both CI and Release workflows must cover all ${#GATE_CHECKS[@]} checks in their designated jobs"
        return 1
    fi

    echo "Gate parity PASSED: all ${#GATE_CHECKS[@]} checks present in correct job sections of both workflows"
    return 0
}
