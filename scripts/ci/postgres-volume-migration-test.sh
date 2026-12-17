#!/usr/bin/env bash
# Verify the supported logical migration from the prior Debian deployment image.
set -euo pipefail

old_image='pgvector/pgvector:1.0.0-pg16@sha256:e6d8e5e37ceb25639628e11ca011b90ff6f2b7beb9c2698b2575f3b0038a4c30'
new_image=${NYRAVIO_DB_IMAGE:-nyravio-pgvector:local}
suffix="${GITHUB_RUN_ID:-$$}-$$"
old_volume="nyravio-migration-old-$suffix"
new_volume="nyravio-migration-new-$suffix"
old_container="nyravio-migration-old-$suffix"
blocked_container="nyravio-migration-blocked-$suffix"
new_container="nyravio-migration-new-$suffix"
dump=$(mktemp)
cleanup() {
    docker rm -f "$old_container" "$blocked_container" "$new_container" >/dev/null 2>&1 || true
    docker volume rm "$old_volume" "$new_volume" >/dev/null 2>&1 || true
    rm -f "$dump"
}
trap cleanup EXIT

wait_for_db() {
    local container=$1
    for _ in $(seq 1 60); do
        if docker exec "$container" pg_isready -U postgres >/dev/null 2>&1; then return 0; fi
        sleep 2
    done
    docker logs "$container" >&2
    return 1
}

docker volume create "$old_volume" >/dev/null
docker volume create "$new_volume" >/dev/null
docker run -d --name "$old_container" -e POSTGRES_PASSWORD=test \
    -v "$old_volume:/var/lib/postgresql/data" "$old_image" >/dev/null
wait_for_db "$old_container"
docker exec "$old_container" psql -U postgres -v ON_ERROR_STOP=1 -c \
    "CREATE EXTENSION vector; CREATE TABLE migration_probe (name text PRIMARY KEY, embedding vector(3)); INSERT INTO migration_probe VALUES ('zebra','[1,2,3]'), ('äpfel','[3,2,1]');" >/dev/null
docker exec "$old_container" pg_dump -U postgres -Fc > "$dump"
docker stop "$old_container" >/dev/null
docker rm "$old_container" >/dev/null

# The old volume records glibc collation semantics that Alpine cannot verify.
docker run -d --name "$blocked_container" -e POSTGRES_PASSWORD=test \
    -v "$old_volume:/var/lib/postgresql/data" "$new_image" >/dev/null
blocked_code=$(docker wait "$blocked_container")
[ "$blocked_code" != 0 ] || { echo 'FAIL: direct Debian volume reuse was accepted' >&2; exit 1; }
blocked_log=$(docker logs "$blocked_container" 2>&1)
[[ "$blocked_log" == *'requires logical migration'* ]] || {
    echo 'FAIL: old volume was not rejected by the migration guard' >&2; exit 1;
}

docker run -d --name "$new_container" -e POSTGRES_PASSWORD=test \
    -v "$new_volume:/var/lib/postgresql/data" "$new_image" >/dev/null
wait_for_db "$new_container"
docker exec -i "$new_container" pg_restore -U postgres --no-owner --no-acl \
    --exit-on-error -d postgres < "$dump"
[ "$(docker exec "$new_container" psql -At -U postgres -c 'SELECT count(*) FROM migration_probe')" = 2 ]
[ "$(docker exec "$new_container" psql -At -U postgres -c "SELECT extversion FROM pg_extension WHERE extname='vector'")" = 1.0.0 ]
docker exec "$new_container" psql -At -U postgres -c \
    'SELECT datcollversion IS NOT DISTINCT FROM pg_database_collation_actual_version(oid) FROM pg_database WHERE datname=current_database()' | grep -qx t
[ "$(docker exec "$new_container" stat -c '%u' /var/lib/postgresql/data)" = \
  "$(docker exec "$new_container" id -u postgres)" ]
echo 'PASS: old volume rejected; logical restore preserves data and pgvector with valid collation and volume ownership'
