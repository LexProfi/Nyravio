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
# Docker smoke test — verifies a running Nyravio instance through its
# actual API contracts including CSRF protection.
#
# Prerequisites:
#   - Application running and reachable at $BASE_URL (default http://127.0.0.1:8080)
#   - jq installed
#   - .env file with NYRAVIO_SETUP_TOKEN (or pass via $SETUP_TOKEN)
#   - docker compose available (for restart/persistence test)
#
# Usage:
#   smoke-test.sh [base_url]
#
set -euo pipefail

BASE_URL="${1:-http://127.0.0.1:8080}"
SETUP_TOKEN="${SETUP_TOKEN:-$(grep '^NYRAVIO_SETUP_TOKEN=' .env | cut -d= -f2-)}"

# Mask tokens in CI
mask() { if [ "${CI:-}" = "true" ]; then echo "::add-mask::$1"; fi; }
mask "$SETUP_TOKEN"

TEST_EMAIL="ci-admin@nyravio.test"
TEST_PASSWORD="CiTest!Pass42x"
TEST_DISPLAY="CI Admin"
WRONG_CSRF="invalid-csrf-value"

pass_count=0
fail_count=0

pass() { pass_count=$((pass_count + 1)); echo "  PASS: $1"; }
fail() { fail_count=$((fail_count + 1)); echo "  FAIL: $1"; }

# ═══════════════════════════════════════════════════════════════
# Phase 1: Infrastructure readiness
# ═══════════════════════════════════════════════════════════════
echo "--- Phase 1: Infrastructure readiness ---"

echo "Liveness probe..."
curl --fail -sS --retry 15 --retry-connrefused --retry-delay 2 "$BASE_URL/health/live" > /dev/null
pass "Liveness probe"

echo "Readiness probe..."
curl --fail -sS --retry 10 --retry-connrefused --retry-delay 2 "$BASE_URL/health/ready" > /dev/null
pass "Readiness probe"

echo "Frontend static assets..."
FE_STATUS=$(curl -sS -o /dev/null -w '%{http_code}' "$BASE_URL/")
if [ "$FE_STATUS" -ge 200 ] && [ "$FE_STATUS" -lt 400 ]; then
    pass "Frontend (HTTP $FE_STATUS)"
else
    fail "Frontend returned HTTP $FE_STATUS"
fi

echo "Flyway migrations..."
# Capture logs into a variable first to avoid SIGPIPE from grep -q
# closing the pipe early (causes exit 141 under pipefail).
FLYWAY_LOGS=$(docker compose logs nyravio 2>&1) || true
if echo "$FLYWAY_LOGS" | grep -qE "Successfully applied|Successfully validated|No migration necessary"; then
    pass "Flyway migrations confirmed"
else
    fail "Flyway migration not confirmed in logs"
    echo "$FLYWAY_LOGS" | grep -i flyway | tail -5
fi

# ═══════════════════════════════════════════════════════════════
# Phase 2: Auth gate and setup status
# ═══════════════════════════════════════════════════════════════
echo ""
echo "--- Phase 2: Auth gate and setup ---"

echo "Auth gate (unauthenticated GET)..."
AUTH_STATUS=$(curl -sS -o /dev/null -w '%{http_code}' "$BASE_URL/api/threads")
if [ "$AUTH_STATUS" = "401" ]; then
    pass "Auth gate (HTTP 401)"
else
    fail "Unauthenticated request returned HTTP $AUTH_STATUS (expected 401)"
fi

echo "Setup status..."
SETUP_STATUS_RESP=$(curl -sS -w '\n%{http_code}' "$BASE_URL/api/setup/status")
SETUP_STATUS_HTTP=$(echo "$SETUP_STATUS_RESP" | tail -1)
if [ "$SETUP_STATUS_HTTP" = "200" ]; then
    pass "Setup status endpoint (HTTP 200)"
else
    fail "Setup status returned HTTP $SETUP_STATUS_HTTP"
fi

echo "Setup wizard..."
SETUP_RESP=$(curl -sS -w '\n%{http_code}' \
    -H "Content-Type: application/json" \
    -H "X-Setup-Token: $SETUP_TOKEN" \
    -d "{\"email\":\"$TEST_EMAIL\",\"displayName\":\"$TEST_DISPLAY\",\"password\":\"$TEST_PASSWORD\"}" \
    "$BASE_URL/api/setup")
SETUP_HTTP=$(echo "$SETUP_RESP" | tail -1)
SETUP_BODY=$(echo "$SETUP_RESP" | sed '$d')

# Mask all tokens from setup response
for key in accessToken refreshToken csrfToken; do
    val=$(echo "$SETUP_BODY" | jq -r ".$key // empty" 2>/dev/null)
    if [ -n "$val" ]; then mask "$val"; fi
done

if [ "$SETUP_HTTP" = "201" ]; then
    pass "Setup wizard (HTTP 201)"
elif [ "$SETUP_HTTP" = "409" ]; then
    # Setup already completed (e.g., persistent volume from prior run)
    pass "Setup wizard already completed (HTTP 409)"
else
    fail "Setup returned HTTP $SETUP_HTTP"
    echo "  Response: $SETUP_BODY"
fi

# ═══════════════════════════════════════════════════════════════
# Phase 3: Login and CSRF validation
# ═══════════════════════════════════════════════════════════════
echo ""
echo "--- Phase 3: Login and CSRF ---"

echo "Login..."
LOGIN_RESP=$(curl -sS -w '\n%{http_code}' \
    -H "Content-Type: application/json" \
    -d "{\"email\":\"$TEST_EMAIL\",\"password\":\"$TEST_PASSWORD\"}" \
    "$BASE_URL/api/auth/login")
LOGIN_HTTP=$(echo "$LOGIN_RESP" | tail -1)
LOGIN_BODY=$(echo "$LOGIN_RESP" | sed '$d')

TOKEN=$(echo "$LOGIN_BODY" | jq -r '.accessToken')
CSRF_TOKEN=$(echo "$LOGIN_BODY" | jq -r '.csrfToken // empty')
mask "$TOKEN"
if [ -n "$CSRF_TOKEN" ]; then mask "$CSRF_TOKEN"; fi

if [ "$LOGIN_HTTP" = "200" ]; then
    pass "Login (HTTP 200)"
else
    fail "Login returned HTTP $LOGIN_HTTP"
fi

if [ -n "$TOKEN" ] && [ "$TOKEN" != "null" ]; then
    pass "Access token present"
else
    fail "No access token in login response"
fi

if [ -n "$CSRF_TOKEN" ] && [ "$CSRF_TOKEN" != "null" ]; then
    pass "CSRF token present in login response"
else
    fail "No CSRF token in login response"
fi

# Negative CSRF test: POST without CSRF token should return 403
echo "CSRF enforcement (negative test)..."
NO_CSRF_STATUS=$(curl -sS -o /dev/null -w '%{http_code}' \
    -X POST \
    -H "Content-Type: application/json" \
    -H "Authorization: Bearer $TOKEN" \
    -d '{"title":"CSRF Test - Should Fail"}' \
    "$BASE_URL/api/threads")
if [ "$NO_CSRF_STATUS" = "403" ]; then
    pass "CSRF enforcement — POST without token rejected (HTTP 403)"
else
    fail "POST without CSRF token returned HTTP $NO_CSRF_STATUS (expected 403)"
fi

# Negative CSRF test: POST with wrong CSRF token should return 403
echo "CSRF enforcement (wrong token)..."
WRONG_CSRF_STATUS=$(curl -sS -o /dev/null -w '%{http_code}' \
    -X POST \
    -H "Content-Type: application/json" \
    -H "Authorization: Bearer $TOKEN" \
    -H "X-CSRF-Token: $WRONG_CSRF" \
    -d '{"title":"CSRF Test - Wrong Token"}' \
    "$BASE_URL/api/threads")
if [ "$WRONG_CSRF_STATUS" = "403" ]; then
    pass "CSRF enforcement — wrong token rejected (HTTP 403)"
else
    fail "POST with wrong CSRF token returned HTTP $WRONG_CSRF_STATUS (expected 403)"
fi

# ═══════════════════════════════════════════════════════════════
# Phase 4: Authenticated API with correct CSRF
# ═══════════════════════════════════════════════════════════════
echo ""
echo "--- Phase 4: Authenticated API operations ---"

echo "Create thread (with CSRF)..."
THREAD_RESP=$(curl -sS -w '\n%{http_code}' \
    -H "Content-Type: application/json" \
    -H "Authorization: Bearer $TOKEN" \
    -H "X-CSRF-Token: $CSRF_TOKEN" \
    -d '{"title":"CI Persistence Test"}' \
    "$BASE_URL/api/threads")
THREAD_HTTP=$(echo "$THREAD_RESP" | tail -1)
THREAD_BODY=$(echo "$THREAD_RESP" | sed '$d')
THREAD_ID=$(echo "$THREAD_BODY" | jq -r '.id')

if [ "$THREAD_HTTP" = "201" ]; then
    pass "Thread creation (HTTP 201)"
else
    fail "Thread creation returned HTTP $THREAD_HTTP"
    echo "  Response: $THREAD_BODY"
fi

if [ -n "$THREAD_ID" ] && [ "$THREAD_ID" != "null" ]; then
    pass "Thread ID returned: $THREAD_ID"
else
    fail "No thread ID in creation response"
fi

echo "Verify thread in listing..."
THREADS_BODY=$(curl --fail -sS \
    -H "Authorization: Bearer $TOKEN" \
    "$BASE_URL/api/threads")
if echo "$THREADS_BODY" | jq -e ".content[] | select(.id == \"$THREAD_ID\")" > /dev/null 2>&1; then
    pass "Thread found in listing"
else
    fail "Thread $THREAD_ID not found in listing"
fi

# ═══════════════════════════════════════════════════════════════
# Phase 5: Restart and persistence
# ═══════════════════════════════════════════════════════════════
echo ""
echo "--- Phase 5: Restart and persistence ---"

echo "Restarting application..."
docker compose restart nyravio
echo "Waiting for readiness..."
# --retry-all-errors: also retry on connection-reset (curl 56) during
# the brief window between container stop and new process readiness.
sleep 3
curl --fail -sS --retry 30 --retry-all-errors --retry-delay 3 --retry-max-time 120 "$BASE_URL/health/ready" > /dev/null
pass "Application restarted"

echo "Re-authenticating..."
LOGIN2_RESP=$(curl -sS -w '\n%{http_code}' \
    -H "Content-Type: application/json" \
    -d "{\"email\":\"$TEST_EMAIL\",\"password\":\"$TEST_PASSWORD\"}" \
    "$BASE_URL/api/auth/login")
LOGIN2_HTTP=$(echo "$LOGIN2_RESP" | tail -1)
LOGIN2_BODY=$(echo "$LOGIN2_RESP" | sed '$d')
TOKEN2=$(echo "$LOGIN2_BODY" | jq -r '.accessToken')
CSRF_TOKEN2=$(echo "$LOGIN2_BODY" | jq -r '.csrfToken // empty')
mask "$TOKEN2"
if [ -n "$CSRF_TOKEN2" ]; then mask "$CSRF_TOKEN2"; fi

if [ "$LOGIN2_HTTP" = "200" ]; then
    pass "Post-restart login (HTTP 200)"
else
    fail "Post-restart login returned HTTP $LOGIN2_HTTP"
fi

echo "Verifying data persistence..."
PERSIST_BODY=$(curl --fail -sS \
    -H "Authorization: Bearer $TOKEN2" \
    "$BASE_URL/api/threads")
if echo "$PERSIST_BODY" \
    | jq -e ".content[] | select(.id == \"$THREAD_ID\" and .title == \"CI Persistence Test\")" > /dev/null 2>&1; then
    pass "Data persistence — thread survived restart"
else
    fail "Thread $THREAD_ID not found after restart"
fi

# ═══════════════════════════════════════════════════════════════
# Phase 6: HTTP security headers (AUD-R16-05, AUD-R17-05, AUD-R18-06)
# ═══════════════════════════════════════════════════════════════
echo ""
echo "--- Phase 6: HTTP security headers ---"

# AUD-R18-06: Verify SPA page returns HTTP 200.
SPA_STATUS=$(curl -sS -o /dev/null -w '%{http_code}' "$BASE_URL/")
if [ "$SPA_STATUS" = "200" ]; then
    pass "SPA page returns HTTP 200"
else
    fail "SPA page returned HTTP $SPA_STATUS (expected 200)"
fi

# Capture response headers from the SPA page
SPA_HEADERS=$(curl -sS -D - -o /dev/null "$BASE_URL/")

# AUD-R17-05: Verify specific CSP directives, not just presence.
echo "Content-Security-Policy directives..."
CSP_LINE=$(echo "$SPA_HEADERS" | grep -i "Content-Security-Policy:" || true)
if [ -z "$CSP_LINE" ]; then
    fail "CSP header missing on SPA page"
else
    pass "CSP header present on SPA page"
    # Verify critical directives exist in the CSP value
    # AUD-R18-06: Verify CSP directive VALUES, not just presence.
    if echo "$CSP_LINE" | grep -q "default-src 'self'"; then
        pass "CSP default-src restricts to 'self'"
    else
        fail "CSP default-src missing or not restricted to 'self'"
    fi
    if echo "$CSP_LINE" | grep -qE "script-src [^;]*'self'"; then
        pass "CSP script-src includes 'self'"
    else
        fail "CSP script-src missing or does not include 'self'"
    fi
fi

echo "X-Content-Type-Options..."
if echo "$SPA_HEADERS" | grep -qi "X-Content-Type-Options: nosniff"; then
    pass "X-Content-Type-Options: nosniff on SPA page"
else
    fail "X-Content-Type-Options header missing or incorrect on SPA page"
fi

# AUD-R17-05: Capture headers from login and verify SPECIFIC cookie names
# and attributes. Auth cookies: nyravio_rt (refresh token), nyravio_tdt
# (trusted device token), both with Path=/api/auth.
LOGIN_HEADERS=$(curl -sS -D - -o /dev/null \
    -H "Content-Type: application/json" \
    -d "{\"email\":\"$TEST_EMAIL\",\"password\":\"$TEST_PASSWORD\"}" \
    "$BASE_URL/api/auth/login")

# Extract Set-Cookie lines for the auth cookies by name
RT_COOKIE=$(echo "$LOGIN_HEADERS" | grep -i "Set-Cookie:.*nyravio_rt=" || true)

echo "Refresh token cookie (nyravio_rt)..."
if [ -z "$RT_COOKIE" ]; then
    fail "nyravio_rt cookie not set by login response"
else
    pass "nyravio_rt cookie present in login response"

    # HttpOnly (AUD-R17-05: verify on specific named cookie)
    if echo "$RT_COOKIE" | grep -qi "HttpOnly"; then
        pass "nyravio_rt has HttpOnly flag"
    else
        fail "nyravio_rt missing HttpOnly flag"
    fi

    # SameSite=Lax
    if echo "$RT_COOKIE" | grep -qi "SameSite=Lax"; then
        pass "nyravio_rt has SameSite=Lax"
    else
        fail "nyravio_rt missing SameSite=Lax"
    fi

    # Path=/api/auth (AUD-R18-06: exact boundary match — rejects Path=/api/auth-admin)
    if echo "$RT_COOKIE" | grep -qE "Path=/api/auth([; ]|$)"; then
        pass "nyravio_rt scoped to Path=/api/auth"
    else
        fail "nyravio_rt not scoped to Path=/api/auth"
    fi

    # Secure flag: check conditionally based on deployment scheme.
    # Docker smoke runs on HTTP (127.0.0.1:8080) — Secure flag depends on
    # the secureCookies config (defaults to true in production, may be false
    # for local HTTP deployment). Check if present but don't fail on HTTP.
    SCHEME=$(echo "$BASE_URL" | grep -oP '^https?' || echo "http")
    if [ "$SCHEME" = "https" ]; then
        if echo "$RT_COOKIE" | grep -qi "Secure"; then
            pass "nyravio_rt has Secure flag (HTTPS deployment)"
        else
            fail "nyravio_rt missing Secure flag on HTTPS deployment"
        fi
    else
        if echo "$RT_COOKIE" | grep -qi "Secure"; then
            pass "nyravio_rt has Secure flag (even on HTTP)"
        else
            echo "  NOTE: nyravio_rt lacks Secure flag (expected for HTTP deployment)"
            pass "nyravio_rt Secure flag check skipped (HTTP deployment)"
        fi
    fi
fi

# Verify API responses include restrictive cache headers
echo "API Cache-Control..."
API_HEADERS=$(curl -sS -D - -o /dev/null \
    -H "Authorization: Bearer $TOKEN2" \
    "$BASE_URL/api/threads")
# AUD-R17-05: Real gate — no-store or no-cache must be present on API responses.
if echo "$API_HEADERS" | grep -qi "Cache-Control:.*no-store\|Cache-Control:.*no-cache"; then
    pass "Cache-Control restrictive on API response"
else
    fail "Cache-Control not restrictive on API response (expected no-store or no-cache)"
fi

echo "Server header disclosure..."
# AUD-R17-05: Broader check — any Server header revealing technology is a disclosure.
if echo "$SPA_HEADERS" | grep -qiE "^Server:.*Tomcat|^Server:.*Spring|^Server:.*Jetty|^Server:.*Undertow|^Server:.*Apache-Coyote"; then
    fail "Server header discloses implementation details"
else
    pass "No server implementation disclosure"
fi

# AUD-R18-06: Verify sandbox runtime CSP (restrictive iframe policy).
echo "Sandbox runtime CSP..."
SANDBOX_HEADERS=$(curl -sS -D - -o /dev/null "$BASE_URL/_sandbox/runtime.html")
SANDBOX_CSP=$(echo "$SANDBOX_HEADERS" | grep -i "Content-Security-Policy:" || true)
if [ -z "$SANDBOX_CSP" ]; then
    fail "CSP header missing on sandbox runtime page"
else
    if echo "$SANDBOX_CSP" | grep -q "sandbox allow-scripts"; then
        pass "Sandbox CSP includes 'sandbox allow-scripts'"
    else
        fail "Sandbox CSP missing 'sandbox allow-scripts'"
    fi
    if echo "$SANDBOX_CSP" | grep -q "default-src 'none'"; then
        pass "Sandbox CSP default-src is 'none'"
    else
        fail "Sandbox CSP default-src not restricted to 'none'"
    fi
    if echo "$SANDBOX_CSP" | grep -q "connect-src 'none'"; then
        pass "Sandbox CSP connect-src is 'none'"
    else
        fail "Sandbox CSP connect-src not restricted to 'none'"
    fi
fi

# ═══════════════════════════════════════════════════════════════
# Summary
# ═══════════════════════════════════════════════════════════════
echo ""
echo "═══════════════════════════════════════════════"
echo "Smoke test: $pass_count passed, $fail_count failed"
echo "═══════════════════════════════════════════════"

if [ "$fail_count" -gt 0 ]; then
    exit 1
fi
