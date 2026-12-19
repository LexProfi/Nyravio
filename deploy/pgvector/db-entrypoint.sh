#!/bin/sh
set -eu

data_dir=${PGDATA:-/var/lib/postgresql/data}
if [ -s "$data_dir/PG_VERSION" ] && [ ! -f "$data_dir/.nyravio-alpine-pg16" ]; then
    echo "Existing PostgreSQL volume requires logical migration to a fresh Alpine volume; see docs/INSTALL.md" >&2
    exit 1
fi

exec docker-entrypoint.sh "$@"
