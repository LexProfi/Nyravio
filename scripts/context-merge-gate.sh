#!/usr/bin/env bash
# Nyravio context-pipeline PR: fail-closed local merge readiness gate.
# Read-only with respect to Git refs: never commits, pushes or merges.
set -Eeuo pipefail
ROOT="$(git rev-parse --show-toplevel)"
cd "$ROOT"
[[ "$(git branch --show-current)" == 'fix/context-pipeline-integrity' ]] || { echo 'FAIL: wrong feature branch' >&2; exit 1; }
[[ -z "$(git status --porcelain)" ]] || { echo 'FAIL: dirty working tree' >&2; exit 1; }
[[ -f backend/gradlew && -f frontend/package-lock.json ]] || { echo 'FAIL: incomplete checkout' >&2; exit 1; }
git fetch --quiet origin main
git diff --check origin/main...HEAD
[[ -z "$(git ls-files .internal spec CLAUDE.md)" ]] || { echo 'FAIL: private files tracked' >&2; exit 1; }
if git log --format='%B' origin/main..HEAD | grep -qiE '(^|[[:space:]])Co-authored-by:'; then
    echo 'FAIL: co-author trailer in feature branch' >&2; exit 1
fi
if git diff --name-only origin/main...HEAD | grep -qE '(^|/)(CONTRIBUTORS|AUTHORS)(\.|$)'; then
    echo 'FAIL: author/contributor registry changed' >&2; exit 1
fi
if ! git merge-tree --write-tree origin/main HEAD >/dev/null; then
    echo 'FAIL: conflicts against current main' >&2; exit 1
fi
java -version 2>&1 | grep -qE 'version "21\.' || { echo 'FAIL: Java 21 required' >&2; exit 1; }
node -v | grep -qE '^v22\.' || { echo 'FAIL: Node 22 required' >&2; exit 1; }
(
    cd backend
    bash ./gradlew clean build --no-daemon
)
(
    cd frontend
    npm ci
    npm run check
    npm run lint
    npm run format:check
    npm run test:unit
    npm run build
    npm run test:e2e
)
echo 'PASS: source, conflict, backend, frontend and E2E gates completed.'
echo 'Still required: PostgreSQL 16 migration and concurrency/fault-injection review.'
