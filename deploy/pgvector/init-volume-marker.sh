#!/bin/sh
set -eu

touch "${PGDATA:-/var/lib/postgresql/data}/.nyravio-alpine-pg16"
