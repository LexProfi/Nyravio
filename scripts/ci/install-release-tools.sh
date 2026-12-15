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
# Install release tooling into a runner-local directory.
set -euo pipefail
BIN="${RUNNER_TEMP:?}/release-bin"
mkdir -p "$BIN"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
CRANE_VERSION=0.20.2
CRANE_SHA256=af68cfab873c300e09c8e1dc4568905e5a40b3514be3f2eb7a5b5e1326bdc0ea
curl -fsSL "https://github.com/google/go-containerregistry/releases/download/v$CRANE_VERSION/go-containerregistry_Linux_x86_64.tar.gz" -o "$TMP/crane.tar.gz"
printf '%s  %s\n' "$CRANE_SHA256" "$TMP/crane.tar.gz" | sha256sum -c -
tar -xz -C "$BIN" -f "$TMP/crane.tar.gz" crane
if [ "${1:-}" = prepare ]; then
    SYFT_VERSION=1.18.1
    base="https://github.com/anchore/syft/releases/download/v$SYFT_VERSION"
    archive="syft_${SYFT_VERSION}_linux_amd64.tar.gz"
    curl -fsSL "$base/$archive" -o "$TMP/$archive"
    curl -fsSL "$base/syft_${SYFT_VERSION}_checksums.txt" -o "$TMP/checksums"
    expected=$(awk -v f="$archive" '$2 == f {print $1}' "$TMP/checksums")
    [[ "$expected" =~ ^[0-9a-f]{64}$ ]]
    printf '%s  %s\n' "$expected" "$TMP/$archive" | sha256sum -c -
    tar -xz -C "$BIN" -f "$TMP/$archive" syft
    GRYPE_VERSION=0.122.1
    grype_base="https://github.com/anchore/grype/releases/download/v$GRYPE_VERSION"
    grype_archive="grype_${GRYPE_VERSION}_linux_amd64.tar.gz"
    curl -fsSL "$grype_base/$grype_archive" -o "$TMP/$grype_archive"
    curl -fsSL "$grype_base/grype_${GRYPE_VERSION}_checksums.txt" -o "$TMP/grype-checksums"
    grype_expected=$(awk -v f="$grype_archive" '$2 == f {print $1}' "$TMP/grype-checksums")
    [[ "$grype_expected" =~ ^[0-9a-f]{64}$ ]]
    printf '%s  %s\n' "$grype_expected" "$TMP/$grype_archive" | sha256sum -c -
    tar -xz -C "$BIN" -f "$TMP/$grype_archive" grype
fi
python3 -m venv "$RUNNER_TEMP/release-venv"
"$RUNNER_TEMP/release-venv/bin/pip" install --quiet 'check-jsonschema==0.40.0'
printf '%s\n' "$BIN" "$RUNNER_TEMP/release-venv/bin" >> "$GITHUB_PATH"
