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
# Bootstrap script — generates .env with cryptographically secure secrets.
# Safe to re-run: existing values are never overwritten.
#
set -euo pipefail

ENV_FILE=".env"
ENV_EXAMPLE=".env.example"

# ---------- Helpers ----------

has_command() { command -v "$1" >/dev/null 2>&1; }

generate_secret() {
    local bytes="${1:-32}"
    if has_command openssl; then
        openssl rand -base64 "$bytes"
    elif has_command python3; then
        python3 -c "import secrets,base64;print(base64.b64encode(secrets.token_bytes($bytes)).decode())"
    elif [ -r /dev/urandom ]; then
        dd if=/dev/urandom bs=1 count="$bytes" 2>/dev/null | base64 | tr -d '\n'
    else
        echo "ERROR: No secure random source found (need openssl, python3, or /dev/urandom)." >&2
        exit 1
    fi
}

# Read the current value of a key from the .env file, or return empty.
get_env_value() {
    local key="$1"
    if [ -f "$ENV_FILE" ]; then
        # Match KEY=VALUE (non-commented), capture VALUE
        grep -E "^${key}=" "$ENV_FILE" 2>/dev/null | head -1 | sed "s/^${key}=//" || true
    fi
}

# Set a key in the .env file only if it is currently empty or missing.
set_env_if_empty() {
    local key="$1"
    local value="$2"
    local current
    current="$(get_env_value "$key")"
    if [ -n "$current" ]; then
        echo "  $key — already set, keeping existing value."
        return
    fi
    if [ -f "$ENV_FILE" ] && grep -qE "^${key}=" "$ENV_FILE" 2>/dev/null; then
        # Key exists but is empty — fill it in
        if [[ "$OSTYPE" == "darwin"* ]]; then
            sed -i '' "s|^${key}=.*|${key}=${value}|" "$ENV_FILE"
        else
            sed -i "s|^${key}=.*|${key}=${value}|" "$ENV_FILE"
        fi
    elif [ -f "$ENV_FILE" ]; then
        echo "${key}=${value}" >> "$ENV_FILE"
    fi
    echo "  $key — generated."
}

# ---------- Main ----------

echo "Nyravio — bootstrap"
echo ""

# Step 1: Create .env from template if missing
if [ ! -f "$ENV_FILE" ]; then
    if [ -f "$ENV_EXAMPLE" ]; then
        cp "$ENV_EXAMPLE" "$ENV_FILE"
        echo "Created $ENV_FILE from $ENV_EXAMPLE."
    else
        echo "ERROR: $ENV_EXAMPLE not found." >&2
        exit 1
    fi
else
    echo "$ENV_FILE already exists — preserving all values."
fi

echo ""
echo "Generating secrets..."

# Step 2: Generate required secrets
set_env_if_empty "NYRAVIO_SIGNING_SECRET"       "$(generate_secret 48)"
set_env_if_empty "NYRAVIO_ADMIN_ENCRYPTION_KEY"  "$(generate_secret 32)"
set_env_if_empty "POSTGRES_PASSWORD"             "$(generate_secret 24)"
set_env_if_empty "NYRAVIO_SETUP_TOKEN"           "$(generate_secret 24)"

# Step 3: Restrict file permissions (best-effort)
chmod 600 "$ENV_FILE" 2>/dev/null || true

echo ""
echo "Done. Your $ENV_FILE is ready."
echo ""
echo "Next steps:"
echo "  1. docker compose up -d --build"
echo "  2. Open http://localhost:8080"
echo "  3. Complete the setup wizard"
echo "     (enter the setup token shown above if prompted)"
echo ""
echo "IMPORTANT: Keep your .env file safe — losing it means losing"
echo "access to encrypted credentials stored in the database."
