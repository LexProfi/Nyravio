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
