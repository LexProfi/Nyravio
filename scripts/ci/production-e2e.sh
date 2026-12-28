#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Run against the same images as docker-smoke, with a disposable database.
set -euo pipefail
cd "$(dirname "$0")/../.."
stack="nyravio-e2e-$(openssl rand -hex 6)"
export E2E_DB="$stack-db"
docker network create "$stack" >/dev/null
cleanup() {
    local containers ids
    containers=$(docker ps -aq --filter "network=$stack")
    if [[ -n "$containers" ]]; then
        mapfile -t ids <<< "$containers"
        docker rm -fv "${ids[@]}" >/dev/null
    fi
    docker network rm "$stack" >/dev/null
}
trap cleanup EXIT
trap 'exit 1' INT TERM
run() {
    docker run -d --restart=no --network "$stack" --name "$stack-$1" --network-alias "$1" "${@:2}" >/dev/null
}
endpoint() {
    echo "http://$(docker port "$stack-$1" "$2/tcp")"
}
ready() {
    curl -fs --retry-max-time 100 --retry 90 --retry-delay 1 --retry-all-errors --max-time 3 "$1" >/dev/null ||
        { echo "Readiness failed for $1" >&2; docker ps -a --filter "network=$stack"; return 1; }
}
export POSTGRES_PASSWORD NYRAVIO_SIGNING_SECRET NYRAVIO_ADMIN_ENCRYPTION_KEY NYRAVIO_SETUP_TOKEN TEST_PASSWORD
POSTGRES_PASSWORD=$(openssl rand -hex 24)
NYRAVIO_SIGNING_SECRET=$(openssl rand -hex 48)
NYRAVIO_ADMIN_ENCRYPTION_KEY=$(openssl rand -base64 32)
NYRAVIO_SETUP_TOKEN=$(openssl rand -hex 32)
TEST_PASSWORD="Test!4$(openssl rand -hex 16)"
run db --tmpfs /var/lib/postgresql/data:rw,size=512m -e POSTGRES_USER=e2e -e POSTGRES_PASSWORD "${NYRAVIO_DB_IMAGE:-nyravio-pgvector:local}"
run tika -p 127.0.0.1::9998 "${NYRAVIO_TIKA_IMAGE:-nyravio-tika:local}"
start_provider() {
    run "$1" -p 127.0.0.1::11434 --user node --read-only \
        --mount "type=bind,src=$PWD/scripts/ci/provider.mjs,dst=/provider.mjs,readonly" \
        node:22-alpine@sha256:1314fb30ec37592d5845e5a160d522c0e680972aa534549940b8d73bde88481a node /provider.mjs
}
start_provider provider
export E2E_PROVIDER PRODUCTION_URL
E2E_PROVIDER=$(endpoint provider 11434)
ready "$E2E_PROVIDER/v1/models"
ready "$(endpoint tika 9998)/tika"
deadline=$((SECONDS + 60))
until docker exec "$E2E_DB" pg_isready -h 127.0.0.1 -U e2e >/dev/null; do
    if ((SECONDS >= deadline)); then echo "PostgreSQL readiness failed" >&2; exit 1; fi
    sleep 1
done
SPRING_DATASOURCE_PASSWORD=$POSTGRES_PASSWORD
export SPRING_DATASOURCE_PASSWORD
run app -p 127.0.0.1::8080 -e SPRING_DATASOURCE_URL=jdbc:postgresql://db:5432/e2e \
    -e SPRING_DATASOURCE_USERNAME=e2e -e SPRING_DATASOURCE_PASSWORD \
    -e NYRAVIO_SIGNING_SECRET -e NYRAVIO_IDENTITY_SIGNING_SECRET=env:NYRAVIO_SIGNING_SECRET \
    -e NYRAVIO_SETUP_TOKEN -e NYRAVIO_ADMIN_ENCRYPTION_KEY -e NYRAVIO_SPA_ENABLED=true \
    -e NYRAVIO_SERVICES_EXTRACTOR_URL=http://tika:9998 -e NYRAVIO_SERVICES_ALLOW_PRIVATE_NETWORKS=true \
    "${NYRAVIO_IMAGE:-nyravio:local}"
PRODUCTION_URL=$(endpoint app 8080)
ready "$PRODUCTION_URL/health/ready"
unset POSTGRES_PASSWORD SPRING_DATASOURCE_PASSWORD NYRAVIO_SIGNING_SECRET NYRAVIO_ADMIN_ENCRYPTION_KEY
if [[ ${1:-} == --setup-only ]]; then
    shift
    cd frontend
    E2E_SETUP=1 npx playwright test --config=playwright.production.config.ts "$@"
    exit
fi
start_provider alternate
export E2E_ALTERNATE E2E_APP="$stack-app"
E2E_ALTERNATE=$(endpoint alternate 11434)
ready "$E2E_ALTERNATE/v1/models"
node scripts/ci/configure-e2e.mjs
unset NYRAVIO_SETUP_TOKEN
cd frontend
npx playwright test --config=playwright.production.config.ts "$@"
