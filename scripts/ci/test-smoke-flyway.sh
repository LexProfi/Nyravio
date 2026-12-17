#!/usr/bin/env bash
# Verify Flyway log detection under pipefail with an early match and large tail.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib-smoke.sh
source "$SCRIPT_DIR/lib-smoke.sh"

printf -v padding '%*s' 131072 ''
logs=$'Successfully applied 1 migration\n'
logs+="${padding// /x}"
flyway_migrations_confirmed "$logs"
flyway_migrations_confirmed 'Successfully validated 4 migrations'
flyway_migrations_confirmed 'No migration necessary'
if flyway_migrations_confirmed 'Flyway started, but migration failed'; then
    echo 'FAIL: unsuccessful Flyway logs were accepted' >&2
    exit 1
fi
echo 'PASS: Flyway log detection under pipefail'
