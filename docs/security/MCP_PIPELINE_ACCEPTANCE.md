# MCP pipeline hardening — verification record

Status: **implementation in `fix/mcp-pipeline-hardening`; security sign-off pending executable tests.**  
Baseline: `main` at `15bf4483e249f8512e20afc3fa00030d521a1572`.  
Do not merge this branch before completing the gates below.

## Implemented controls

- Tool capability names come from server-authorized injection only; a missing authoritative capability set fails closed on the production dispatcher.
- Model access and provider route are resolved on the backend using user visibility; caller-controlled routing hints are not authoritative.
- Shared MCP group visibility and write-approval rules are rechecked on dispatch; personal trust and approvals bind to a versioned owner/connection fingerprint.
- MCP clients are isolated by tenant, owner type, owner ID, connection ID, configuration version, endpoint and authorization context.
- DNS resolution occurs inside the policy-bound HTTP connector; proxies, redirects and automatic transport retries are disabled. HTTP outside explicitly trusted private deployments is rejected.
- A request-wide execution controller enforces deadline, cancellation, concurrency, estimated cost units, aggregate result size and call-count limits. Built-in read-only calls also consume the aggregate resource budget.
- Side-effect dispatch uses a durable execution ledger: reserved → started → succeeded/unknown, with at-most-once reservation across replicas and repeated equivalent JSON payloads even if provider call IDs change.
- Approvals persist in PostgreSQL with atomic single-use decisions, expiration, cancellation and owner verification. A remote replica's decision is propagated to local futures.
- MCP supports legacy version negotiation (2025-11-25, 2025-06-18, 2025-03-26) and stateless discovery/request metadata for 2026-07-28.
- JSON-RPC response correlation, bounded input streams, multiline SSE, pagination limits, tool metadata complexity and discovery TTL are enforced.
- Structured results and typed MCP blocks are preserved. Provider-native image/PDF parts are emitted only for documented compatible providers; unsafe binary or unsupported modalities use an explicitly labeled text fallback.
- Credentials are AES-256-GCM encrypted with tenant/owner/connection AAD. Boot-time migration prevents a legacy plaintext deployment from silently running without configured keys; OAuth tokens/PKCE state are encrypted and audience-scoped.
- OAuth supports protected resource metadata, authorization-server discovery, PKCE S256, issuer validation, authorization callback, refresh coordination and revocation.
- Dispatch outcomes, denials, approvals, cancellation and uncertainty are persisted as an append-only audit without raw tool arguments or secrets.

## Manual review checkpoints (2026-11-12)

Code reviewed at commit `459a1d8e93e3672e40d56db6b057a5d27cc1e9ac`
(the documentation-only follow-up commit does not change application code).

Three distinct static/manual review disciplines produced no **new findings within
their stated scopes** after the fixes:

1. **Java lexical/structural pass:** all 75 changed Java files scanned for
   matching brackets, string/character/text-block termination and comment
   termination. No violations found. This is **not** Java compilation.
2. **Security/logging pass:** all 49 changed production Java files scanned for
   exception-message propagation, raw provider errors and exposed diagnostic
   payloads; manual inspection of the remaining `getMessage()` use confirmed
   it is internal to protocol fallback classification and not logged or returned.
3. **Cross-component contract pass:** Spring constructor-selection and
   dependency graphs checked manually, Flyway V41–V47 ordering and names
   inspected, MCP OAuth + personal-tool frontend endpoint mappings compared,
   and all 26 modified Java test files checked for JUnit annotations/imports
   (308 declared `@Test` methods). No new defects found in these checks.

These reviews do **not** establish three full executable clean audits. Gradle,
Spring context boot, migration execution, race/fault-injection, TypeScript/Svelte
typecheck, and interoperability against reference SDKs remain unverified in this
environment. Security/release sign-off is therefore explicitly withheld.

Additional corrections in this iteration: exact-refresh-lease OAuth protection;
per-tenant/version SESSION trust; reserved MCP namespace; authorization of only
discovered tools in both protocol eras; strict 2026 tool metadata and
`x-mcp-header` validation; no protocol downgrade after modern JSON-RPC errors;
fail-closed policy loading; sanitized provider/agent exception output; accurate
agent failure state on tool-loop exhaustion.

## Additional targeted audit and fixes (2026-11-12)

Code HEAD reviewed: `d6a5629a1950ef97d305357cdc51dcb1edcb2b84`.
This subsection documents **new static evidence only**, not a release certification.

- **JSON-RPC fail-closed parsing:** response envelopes now require exactly one
  `result` or `error`, and an error must have typed code/message. Previously
  an envelope with neither field could be mistaken for success. Regression
  cases cover JSON and multiline-compatible SSE response processing.
- **Durable side-effect outcome consistency:** a remotely completed command
  whose response exceeds the request's result-byte budget now returns a
  minimal `SideEffectAck` rather than `Failure`. The ledger remains
  `SUCCEEDED`; a response-size rejection must not invite unsafe retries.
- **MCP tool result schema:** legacy and modern `tools/call` replies must
  contain an array of content blocks; `isError` is type-checked; each block
  must have a valid type and text blocks a string payload. Invalid remote
  responses fail closed instead of being recorded as completed actions.
- **HTTP status handling:** RPC success requires HTTP 200. Notifications accept
  only 2xx. Redirects and HTTP 202 for RPC calls are rejected even when their
  body resembles a JSON-RPC success envelope; the production connector
  continues to disable redirect following.
- **Response media types:** only `application/json` and `text/event-stream`
  carry JSON-RPC replies; MIME comparison handles case and parameters. A
  misleading `text/plain` response containing JSON is rejected. Existing
  test expectations were also reconciled with sanitized remote errors.

**New executable test sources:** 14 JUnit tests were added across
`McpTransportTest`, `McpClientTest` and the new
`DefaultToolDispatcherLedgerTest`. These tests **have not been executed**
or confirmed passing. The six changed production/test Java files passed
a targeted lexical/structural and literal-escape scan; 13 static
source-contract invariants were checked, including deduplication of test
method names. These are not substitutes for Java compilation.

The modern-tool regression fixture was subsequently corrected to use an
actual 2026 discovery and tools/list contract, ensuring that it reaches
result validation rather than failing during tool discovery.

**CI evidence:** at code HEAD `f6a83d9`, GitHub reported zero check runs,
zero commit-status checks and zero workflow runs. Therefore neither the
new tests nor the broader regression suite are validated by CI.

Outstanding blockers remain all acceptance Gates A–E below, particularly
Gradle/Spring compilation, PostgreSQL Flyway execution, concurrent/fault
injection and reference MCP SDK interoperability. **Do not merge** to
`main` or grant release/security sign-off based on the static checks.

## Deep cross-component follow-up (2026-11-12, second iteration)

Baseline for this iteration: `3e735bb025735004125ed6fc03be2b0507fd7812`.
Initial five-batch audit code HEAD: `590a16dc4675774a078a9b4dafe582a50d204c2b`.
Final targeted code HEAD: `fd555a863009613944fafe7697341b0e15b0d248`.

**Corrections committed only to `fix/mcp-pipeline-hardening`:**

1. **Legacy session integrity**: accept `Mcp-Session-Id` exclusively from a
   successful, request-ID-correlated `initialize` response. Ignore session
   headers on other methods and all modern MCP requests; reject control,
   non-ASCII and oversized legacy session IDs. Reset version, session and
   tool-header metadata on new negotiation and clear stale sessions between
   rejected legacy initialize attempts.
2. **OAuth callback/revocation race**: a PKCE callback's initial token insert
   now requires the same one-time consumed and unexpired OAuth state still to
   exist *inside the connection-row-locked transaction*. Connection revocation
   takes that row lock before deleting pending states and tokens. Thus a late
   token exchange cannot re-create an access token after a connection revision
   or revocation. Refresh lease CAS remains unchanged.
3. **2025/2026 protocol negotiation**: typed HTTP status and JSON-RPC error
   code metadata replace substring inspection of exception messages. The
   standard `-32601` method-not-found reply from a legacy
   `server/discover` probe now permits the 2025 `initialize` fallback
   (HTTP 200 or 404); unsupported 2026 protocol/header errors,
   authentication failures, transport failures and timeouts do not downgrade.
   Previously the blanket JSON-RPC check incorrectly rejected compliant
   legacy servers.
   A subsequent targeted check strengthened the fallback predicate: even a
   generic `-32601` error may not trigger legacy negotiation when its HTTP
   status is an authentication failure (401/403), a server failure (5xx),
   or otherwise outside the explicit legacy probe range. Two extra tests
   verify HTTP 401/500 remain fail-closed.

**New regression coverage**: eight additional `@Test` cases in the transport
and client tests, plus a new revoked-during-exchange scenario inside the
existing OAuth HTTP integration test. These are source-level test additions,
not executed or passing-test claims.

**Independent manual/static review**: all **77 Java files** differing from
`main` (including modified production and test files) were retrieved and
scanned in five batches, totaling **19,662 lines**. The scan checked Java
quoted literals, comments, delimiter nesting and duplicate zero-argument test
methods; no lexical findings. The seven Flyway SQL files V41–V47 were also
reviewed for ordered versions and expected tables/columns/indexes, with no
missing objects in the reviewed set. Spring Boot 4.1.1, Java 21 and test H2
PostgreSQL-mode configuration were inspected. These checks are NOT Java
compilation, SQL migration execution, concurrency verification or functional
runtime tests.

**Official references** (spec revision matters):
- https://modelcontextprotocol.io/specification/2026-07-28/basic/versioning
- https://ts.sdk.modelcontextprotocol.io/v2/protocol-versions
- https://php.sdk.modelcontextprotocol.io/client/transports/
- https://py.sdk.modelcontextprotocol.io/client/caching/

All acceptance gates A–E below remain mandatory. In particular,
`./gradlew clean test --no-daemon`, Spring context startup, PostgreSQL
Flyway upgrade, OAuth racing across instances, legacy/modern reference SDKs,
and frontend build/type checks still require execution before merge.
The final seven-file targeted lexical and contract review found no violations,
including ten cross-component invariants for session lifecycle, typed
negotiation, revocation synchronization and regression-test coverage.
**Release/security sign-off remains withheld.**

## Third deep audit follow-up (2026-11-12)

Baseline commit: `a1d14d5ada255098f988889d2f66e62bf768c3bf`.
Latest code commit reviewed: `144af7f8cdac76913939ad014fe0ad1854409304`.
Changes are isolated to `fix/mcp-pipeline-hardening`.

### Defects found and corrected

1. **Ledger CAS acknowledgement (P1)** — the dispatcher previously returned
   `Success` / `SideEffectAck` even when the durable `STARTED -> SUCCEEDED`
   state transition lost to concurrent cancellation/reconciliation. The ledger
   now returns the actual CAS result, and the dispatcher emits `UNKNOWN` if
   success was not durably committed. Tests cover both the database transition
   and the dispatcher contract.
2. **OAuth begin-versus-revoke race (P1)** — a slow authorization-server
   metadata discovery could insert an OAuth state after a concurrent
   connection revision had already revoked pending states. Before inserting
   the PKCE state, `begin()` now locks and revalidates the connection's exact
   `updated_at` revision, endpoint, ownership, enabled flag, and OAuth
   strategy. The integration fixture simulates a changed revision during
   metadata retrieval and verifies that no state is inserted.
3. **Legacy structured-only MCP tool results (P1 compatibility)** — the prior
   response hardening incorrectly required `content` on pre-2026 results
   that carry object-shaped `structuredContent` alone. The documented
   legacy case now normalizes to an empty content list while retaining
   structured data; legacy non-object `structuredContent` and all modern
   results lacking the required content array still fail closed.
4. **Malformed tools/list (P2)** — missing or non-array `tools` previously
   mapped to an apparently valid empty catalogue. Discovery now rejects the
   malformed envelope explicitly, while allowing an intentional empty array.

### Verification scope and limits

- Five new `@Test` cases plus a strengthened OAuth HTTP integration scenario.
  They are **committed but not executed**.
- The key 15 Java source/test files were retrieved and structurally checked
  (5,937 lines, 53 existing/new `@Test` annotations): no quote, escape,
  delimiter or comment imbalance was detected. Fifteen static
  cross-component source-contract assertions passed.
- SQL/JPA fields were cross-checked against `V20`, `V41` and the related
  OAuth migration series; the relevant `updated_at`, `auth_strategy`,
  `tool_execution_ledger`, `mcp_oauth_states`, and ownership keys exist.
  This was **not** a PostgreSQL migration execution.
- Current GitHub HEAD has no check runs or commit statuses. No Gradle, Spring
  context, integration, PostgreSQL concurrency, or reference-SDK test was run.

Official protocol references for version-specific behavior:
- https://ts.sdk.modelcontextprotocol.io/v2/migration/upgrade-to-v2
- https://php.sdk.modelcontextprotocol.io/servers/tools/
- https://ts.sdk.modelcontextprotocol.io/v2/protocol-versions

**Release decision:** changes are committed and static checks passed;
no merge or release/security sign-off until Gates A–E below execute.

## Fourth deep audit follow-up (2026-11-12)

Baseline for this iteration: `deac221fbc3e3a227048f72325ab6a494b9d34f8`.
Code HEAD reviewed: `b163bd60aa42ad40d7bc5fdc8be8555ff4d83537`.
All fixes are committed to `fix/mcp-pipeline-hardening` only. No merge to `main`.

### Defects corrected

1. **P1: cross-tenant MCP statistics disclosure** —
   `PersonalToolServerAdminController.stats()` called global
   `PersonalToolServerRepository.count()`, exposing the total connector count
   across tenants to an admin of one tenant. Use the derived,
   tenant-scoped `countByTenantId(claims.tenantId())` query instead.
   Regression tests check that global count is never invoked and disabled
   compliance stats do not touch repositories.
2. **P1: ambiguous remote success after ledger database failure** —
   `DefaultToolDispatcher` already handled an unsuccessful `STARTED -> SUCCEEDED`
   CAS, but an exception thrown by the durability transaction escaped from
   the future handler and could become a generic tool failure. After a remote
   side effect reports success, the dispatcher now emits a safe `UNKNOWN`
   if durable success acknowledgement throws, with an explicit regression.
3. **P1: OAuth Protected Resource Metadata resource omission** —
   RFC 9728 Section 2 defines the `resource` identifier as REQUIRED.
   The previous MCP client check skipped audience verification when the
   metadata omitted the field. The client now requires a nonblank resource
   matching the requested MCP endpoint; the OAuth HTTP integration fixture
   exercises omitted-resource rejection.
4. **P2: incompatible OAuth scope selection** —
   the fallback for advertised `scopes_supported` previously selected only
   the first value, missing write/other basic rights. The MCP authorization
   specification recommends all advertised baseline scopes when no scope
   challenge exists. The client joins unique, ordered, valid RFC 6749 scope
   tokens with explicit length/count limits. It also validates scopes BEFORE
   saving PKCE state; a malformed scope list cannot leave a new pending state.
   The OAuth HTTP fixture covers two scopes and the invalid-scope case.
5. **P2: opaque resource URI leakage in text-only fallbacks** —
   `McpToolOutputLimiter.normalize` copied raw resource URIs (including
   query signatures or local paths) to model-facing textual metadata.
   Fallback text now only states that an URI reference is available.
   The rich MCP content is NOT globally redacted: a separately authorized
   consumer of rich results still receives the original reference. This is a
   bounded text-fallback protection, not a comprehensive privacy filter.
6. **P2: output-budget test expectations contradicted implementation** —
   several tests expected the truncated payload PLUS the truncation marker
   to exceed `MAX_RESULT_CHARS`. Tests now assert the correct overall
   65,536-character limit, including separator, notice and UTF-16 boundary
   handling; no production budget relaxation was made.

### Review evidence and limits

- Six code commits in this iteration, four new `@Test` methods,
  plus stronger scenarios inside the existing OAuth HTTP integration test.
  The new tests are source changes only; **none was executed**.
- Manual review of 19 changed or directly dependent Java files (6,368 lines),
  including 17 selected inter-component contract assertions. Java lexical
  delimiter, quoted-string, character-escape and comment checks found no
  violations. This is NOT Java compilation.
- `PersonalToolServer` has the tenant property backing the new
  Spring Data derived count; no schema migration is required.
  Existing OAuth metadata/OAuth token tables and durable ledger CAS
  structures remain unchanged.
- No Gradle test, PostgreSQL migration, live multi-replica race, Spring
  context, SDK conformance, frontend typecheck or CI assertion was performed.
  All existing acceptance Gates A-E below remain required for merge.

Normative references used:
- RFC 9728: https://www.rfc-editor.org/rfc/rfc9728.html
- MCP Authorization (2025-11-25):
  https://github.com/modelcontextprotocol/modelcontextprotocol/blob/main/docs/specification/2025-11-25/basic/authorization.mdx

**Merge/release sign-off: withheld pending executable verification.**

## Required verification on an environment with Gradle / PostgreSQL

```bash
cd backend
./gradlew clean test --no-daemon
```

Do not interpret the presence of tests in the branch as evidence that they have run or passed. The environment used to prepare this branch has not completed a Java compilation or a real Gradle test run.

### Gate A — boot and migration

1. Boot a fresh PostgreSQL 16 database through Flyway V1–V47, then restart.
2. Upgrade a database with plaintext personal and shared MCP credentials using `NYRAVIO_MCP_MASTER_KEYS`, verify ciphertext-only persistence and key rotation, and test missing/wrong keys.
3. Boot both single-tenant and multi-tenant configurations; inspect every Spring bean and constructor dependency for circular or ambiguous autowiring.

### Gate B — authorization / isolation

1. Exercise cross-tenant and cross-user cache isolation, shared access groups, PRIVATE/GROUP_RESTRICTED/OPERATOR_ONLY model access, deleted models, and untrusted provider routing.
2. Verify rejected and revoked tools perform **zero network calls**; test client-supplied tool definitions and missing authorization context.
3. Reconfigure endpoint, credentials and personal tool metadata while an approval is pending. An old approval or ALWAYS trust must not authorize the replacement.
4. Attempt DNS rebinding, loopback/private/IPv4-mapped addresses, redirects and proxy-originated requests.

### Gate C — cancellation / side effects

1. Cancel during DNS, connect, response body, SSE stream and pending approval.
2. Retry an ambiguous side effect with the same ID and a new ID; verify there is only one dispatch within the execution and the ledger retains UNKNOWN when remote completion cannot be established.
3. Run many calls across ten tool-loop iterations: aggregate calls, concurrency, estimated cost units and result bytes must remain bounded.
4. Verify a timed-out tool does not trigger another LLM/tool turn; confirm audit entries for every outcome.

### Gate D — protocol conformance

Execute against the current reference MCP TypeScript, Python, Go or C# SDK servers for 2026-07-28 and compatible legacy SDKs. Include JSON-RPC malformed IDs, SSE multi-line frames, pagination loops, schema depth, TTL, structuredContent, image, audio, resource links, embedded resources and oversized payloads.

**Deliberate limitation:** Modern MRTR `input_required` is rejected rather than silently accepted or automatically answered. A complete interactive MRTR/elicitation workflow requires a separate client/UI capability contract. The client advertises no such capability.

### Gate E — provider and operational regression

Test chat → model → discovery → tool call → approval → result → model continuation → persisted history with OpenAI-compatible, Anthropic, Gemini and local providers. Measure p50/p95/p99, memory, threads and open connections under load and fault injection. Set performance SLOs from observed baselines only.

## Deployment notes

- Keep `NYRAVIO_MCP_MASTER_KEYS` in secret-managed environment configuration. To rotate, prepend a new key ID and retain old keys until every encrypted row has migrated.
- Configure `NYRAVIO_MCP_OAUTH_CLIENT_ID` and `NYRAVIO_MCP_OAUTH_REDIRECT_URI` for per-user OAuth connections. Register the exact HTTPS callback URI with the authorization server.
- `nyravio.tool-server.allow-private-networks` is a privileged administrative opt-in; combine it with independent network egress firewall controls.
- No merge into `main` and no release/security sign-off until all executable gates pass.
