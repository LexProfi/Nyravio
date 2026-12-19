# Changelog

All notable user-visible changes to Nyravio will be documented here.

The format follows [Keep a Changelog](https://keepachangelog.com/), and versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.0.1-alpha]

- Interrupted chat generations are reconciled after an application restart, allowing another response in the same conversation without leaving an active request behind.
- Streaming completion and background maintenance retain the correct tenant database context, including user revocation and scheduled cleanup in multi-tenant installations.

- Default deployment images are pinned to immutable digests. Apache Tika is updated to the supported 3.4.0 line, and release verification now scans every default Compose image and checks PDF extraction.

- PostgreSQL chat messages now bind embeddings using the column-compatible JDBC type, and failed managed turns restore their active head while excluding committed intermediate responses.

- Managed completions now require a durable assistant response; oversized streamed fragments fail explicitly. Agent intermediate history and final task state respect cancellation, branch restoration and execution ownership.

### Known limitations

- Initial setup creates the first administrator; adding further local accounts is not yet supported. [Issue #46](https://github.com/LexProfi/Nyravio/issues/46) tracks the local provisioning flow.
- Operational validation covers a single application instance. Horizontal scaling has not been validated for this alpha.
- External LLM integrations have not received live validation. Complex answer quality depends on the selected model.

### Added

- **Document citations**: Chat answers can link to document passages that were sent to the model. Opening a link checks current document and project access. Re-ingest existing documents to enable citations for their indexed passages.

- **Backend foundation**: Java 21, Spring Boot 4.1.3, Gradle 9.8.1, Flyway, PostgreSQL 16 (production), H2 (dev).
- **Frontend foundation**: TypeScript, Svelte 5, SvelteKit 3 (static adapter), Tailwind CSS 4, Vite.
- **Identity and access**: JWT authentication with token rotation, account lockout, MFA/TOTP with recovery codes, trusted devices, password reset with rate limiting, session management with FIFO eviction, API key lifecycle.
- **Federated identity**: OIDC authorization code flow with PKCE, SAML 2.0 SP-initiated SSO, JIT user provisioning, SSO-only mode.
- **Groups and permissions**: Fine-grained permission model (8 permissions), role defaults, group grants, SpEL enforcement, permission caching.
- **Chat domain**: Thread and message CRUD, paginated responses, thread ownership isolation.
- **Model registry**: Registered model entity, visibility filtering, soft-delete/restore, default model management, capability flags.
- **LLM provider abstraction**: Stateless adapter routing, streaming events (10 typed subtypes), 4 provider adapters (OpenAI-compatible, Anthropic, Google, Local/Ollama).
- **SSE streaming**: POST completion endpoint (4 path aliases), keep-alive pings, stream timeout, error events.
- **Prompt pipeline**: Priority-ordered preprocessing stages, reasoning model adaptation, tool injection, user preferences, context engine.
- **Tool execution**: Built-in tool handlers (remember, forget), MCP 2025-03-26 Streamable HTTP client, tool loop orchestration with safety limits.
- **Context engine**: Budget-aware prompt window assembly, pressure-mode compression, telemetry ring buffer.
- **Personal memory**: Keyword-scored fact retrieval, project-scoped memory, 500-fact cap, soft-delete forgetting.
- **Projects**: Project workspaces with membership, scoped memory and context binding.
- **Folders**: Nestable per-user folder hierarchy with depth limits and item management.
- **User preferences**: Custom instructions, response style (verbosity, formality, code style), preferred language.
- **File storage**: Local filesystem with atomic writes, content-type detection (magic bytes + extension), path traversal protection.
- **File upload API**: Multipart upload (100 MB limit), paginated listing, binary download, soft-delete, message attachments.
- **Background tasks**: Six LLM-backed task types — auto-titling, follow-up suggestions, emoji reaction, autocomplete, image prompt generation, voice mode system prompt — with configurable prompts, model selection priority, and per-task output parsing.
- **Chat completion handler**: Message persistence, auto-title trigger, attachment wiring.
- **Realtime events**: SSE-based server-to-client push, tenant-partitioned connections, event buffering with replay, heartbeat.
- **Health and observability**: Liveness/readiness probes, Prometheus metrics with cardinality control, structured logging, lifecycle webhooks, startup validation.
- **Frontend auth**: Access token in memory, refresh via HttpOnly cookie, proactive refresh, 401 replay, CSRF header, MFA/TOTP verification step on login (6-digit code, recovery code fallback, trusted device), MFA enrollment in account settings (QR code, recovery codes), trusted device management.
- **Frontend chat**: SSE streaming client, markdown rendering, conversation list with search/pin/archive, model picker with keyboard nav, message actions (copy, rate, regenerate, edit), tool call display, context usage indicator.
- **Frontend file upload**: Drag-and-drop, paste, progress tracking, inline image preview, attachment cards.
- **Frontend realtime**: Event stream client with reconnection, heartbeat watchdog, notification bridge, toast integration.
- **Frontend notifications**: Session-scoped store, bell with unread badge, dropdown/bottom-sheet panel, connection indicator.
- **Frontend error handling**: Centralized error store, heartbeat service, API auto-retry, rate-limit detection, session expired modal, streaming error display.
- **Frontend settings**: Chat preferences, display settings (theme, timestamps, sidebar), accessibility (reduced motion, font scale).
- **Frontend shortcuts**: Type-safe shortcut registry (9 shortcuts), platform-aware display, discovery panel, key event listener.
- **Frontend command palette**: Fuzzy search, 3 modes (search/command/navigation), 5 built-in commands, recent items.
- **Frontend in-chat search**: Entity-safe HTML highlighting, cumulative match navigation, scroll-to-active-match.
- **RAG pipeline hardening**: Spec gap closure, knowledge retrieval mode-aware tool injection, shared resolver with project-scope search, Hibernate DDL-auto switched to none (Flyway-only schema management).
- **Document ingestion enhancements**: Ingestion spec gap closure, file deletion with soft-delete cascade cleanup, collection statistics (total size, chunk count).
- **Knowledge base frontend**: Collection CRUD, two-group layout (personal + organization), file upload with drag-and-drop, ingestion status polling, re-ingest action, semantic search with recent queries, document preview (text + image), chunk visualization with pagination.
- **Project collections**: Project-private collection tab with create/navigate, cross-scope collection binding (link shared collections to projects), knowledge sources indicator on new-chat page.
- **Knowledge sources bar**: Collapsible bar in chat and new-chat views showing which collections the AI draws on, with scope indicators and navigation links.
- **Hybrid conversational search**: Keyword search pipeline with RRF fusion and snippet generation, dedicated frontend search modal with result display.
- **Web search integration**: Configurable provider adapters (backend), admin configuration panel, per-chat toggle in chat composer.
- **Image generation**: Provider adapter abstraction, tool handler with tool-loop integration, admin configuration panel, inline thumbnail display in chat, prompt auto-enhancement via background task.
- **Autocomplete ghost-text**: Background task for continuation suggestions, inline ghost-text overlay in chat composer.
- **Historical tool result hydration**: Persistent tool loop iterations with hydration on thread load.
- **Docker deployment**: Multi-stage Dockerfile (frontend build + backend build + runtime), compose.yaml with PostgreSQL, `.env.example`.
- **Licensing**: Third-party notice inventory, license text bundle (`licenses/third-party/`).
- **CI**: GitHub Actions workflow for backend, frontend, and repository safety checks.
- **Documentation**: README with Quick Start, CONTRIBUTING.md, SECURITY.md, TRADEMARKS.md.
- **Database-per-tenant infrastructure**: Physical database isolation with `TenantRoutingDataSource`, per-tenant HikariCP connection pool management (`TenantDataSourceRegistry`), tenant provisioning with Flyway migration (`TenantProvisioningService`), content migration service, transaction-level tenant identity enforcement (`TenantAwareTransactionManager`).
- **Async context propagation**: `AsyncContextSnapshot` captures tenant context, MDC, and security context at call sites and restores them in continuations. `ContextPropagatingTaskDecorator` wraps executor-submitted tasks. Explicit snapshot instrumentation applied at `ToolLoopOrchestrator`, `DefaultToolDispatcher`, `ChatCompletionHandler`, `AgentTaskOrchestrator`, and both managed executor tiers.
- **Tool execution ledger**: CAS-protected state machine (`ToolExecutionLedger`) tracking tool call lifecycle (RESERVED → STARTED → SUCCEEDED/FAILED/DENIED/UNKNOWN/CANCELLED) with durable per-tenant persistence.
- **Tool dispatch port abstraction**: `ExternalToolDispatchPort` interface decouples LLM orchestration from MCP transport implementation, enabling independent evolution of tool dispatch and provider integration.

### Changed

- Completion and tool execution deadlines now remain effective during continuous streaming. Explicit cancellation stops active execution, agent tasks start on subscription, and provider response bodies are released when cancellation races with HTTP completion.

- Provider streams now reject incomplete or malformed responses before tool execution. Token usage is normalized once per provider turn and aggregated across tool continuations, including reasoning and cache counts when available.

- **Document retrieval**: Chat, the knowledge tool, and collection search combine lexical matches and compatible embeddings using reciprocal rank fusion. Text remains searchable when embedding is unconfigured, unavailable, or incompatible. Collection search reports availability and can return a null similarity for text-only matches. A fusion score is present when both branches contribute and rank fusion runs.
- **Embedding upgrades**: Existing document vectors lack an embedding-space identity and require re-ingestion for dense search. Set `nyravio.embedding.space-revision` to the deployed encoder revision, including preprocessing or pooling changes that affect the vector space. A tenant `embedding.endpoint` JSON value may specify `url`, `model`, `dimensions`, and `spaceRevision`. URL-only tenant overrides and encoders without a revision provide text retrieval. Endpoint-only changes preserve the key when the explicitly declared revision and vector-space parameters match. Re-ingest documents to replace earlier compatibility keys.
- **Dense relevance settings**: The new default is 0.65 on the normalized scale. Existing explicit pgvector settings retain their legacy raw-cosine interpretation unless `nyravio.knowledge-retrieval.dense-score-profile` is set to `normalized-v1`. For example, legacy pgvector 0.30 is equivalent to normalized 0.65. Existing embedded settings already use the normalized scale. Setting `min-relevance` to 0 disables dense filtering. Lexical ranking is independent of this setting.

- **Auth tokens**: `refreshToken` and `trustedDeviceToken` are no longer returned in login/refresh JSON response bodies. They are now set as `HttpOnly`, `Secure`, `SameSite=Lax` cookies by the backend. Frontend clients should not store or manage these tokens — the browser handles them automatically.
- **CSRF token**: Login, MFA verify, and setup responses now include a `csrfToken` field. The frontend must send this as the `X-CSRF-Token` header on authenticated state-changing requests (the existing `X-Requested-With: Nyravio` header remains a valid fallback).
- **Setup wizard**: Setup now creates a full session record and returns a CSRF token, enabling immediate authenticated use after initial setup without re-login.
- **Admin configuration**: Tri-state config resolution (`ConfigResult` sealed interface: `Loaded`/`Absent`/`Unavailable`) with fail-closed policy — `Unavailable` (infrastructure failure) must not be silently treated as `Absent`, preventing infrastructure failures from producing permissive defaults.
- **Tool dispatch lifecycle**: Approval chain failure recovery uses ordered CAS transitions (markFailedBeforeDispatch → markUnknown fallback) instead of unconditional state overwrites. Pipeline validation requires `ValidatedToolsEvent` before tool dispatch.
- **Module boundaries**: Four dependency cycles eliminated via consumer-side interface extraction — `identity` no longer imports from `admin` or `event`, `llm` no longer imports from `task` or `toolserver`.
- **Background task execution**: Spring-managed `SimpleAsyncTaskExecutor` with virtual threads, concurrency limits (256 tenant-scoped / 128 infrastructure), and task rejection policy (`setRejectTasksWhenLimitReached`) replaces static thread pools.

### Security

- Runtime and PostgreSQL deployment images now use BusyBox 1.37.0-r35, which resolves the High findings in the previous pinned revision. An obsolete Tika scan exception was removed after the advisory disappeared from the current scanner database.

- Chat and tool retrieval limit explicit collection filters to the current search scope. Collection management search honors collection read permissions.
- Search verifies current document and collection access against the database before returning indexed content. Deleting a document from either the upload API or its collection removes its search chunks and ingestion jobs. Scheduled ingestion and recovery run in each active tenant's database.

- Cross-tab auth state uses a shared monotonic revision (`nyravio_auth_rev` in localStorage), updated under the Web Lock, instead of tab-local counters — prevents a tab with a high local counter from rejecting legitimate credentials from a newer session in another tab.
- Cross-tab credential broadcast includes absolute `tokenExpiresAt` from the sender — prevents artificially extending token lifetime when broadcast delivery is delayed.
- Session identity changes (user or session ID) via any source (login, broadcast, auth failure) consistently abort in-flight requests and clear session-scoped stores — prevents data from a previous session leaking into a new one.
- Storage event logout handler checks session identity — a logout intent for a different session does not clear the current one.
- Queued silent refresh checks post-lock freshness: if another tab already updated credentials while waiting for the auth lock, the redundant server call is skipped (eliminates refresh ping-pong).
- Auth failure callback (401 after refresh retry) clears local state without advancing the shared revision — does not broadcast an authoritative logout to other tabs that may still have valid sessions.
- Stale logout broadcasts (revision ≤ applied) are rejected before checking session identity — prevents out-of-order message delivery from clearing a valid session.
- Cross-tab revision tracking split into applied and observed: storage events update only the observed revision, not the applied revision — prevents a storage event that arrives before the BroadcastChannel message from causing the corresponding credentials or logout to be rejected as stale.
- Logout retry on initialize classifies server responses: 401/403 (permanent rejection) clears the intent to prevent infinite retry of an operation that can never be authorized; transient errors (network, 5xx) preserve the intent for future retry.
- Logout captures pre-queue session identity: if the session changes while the logout is waiting for the auth lock (another tab logs in as a different user), the stale logout is skipped to avoid destroying the new session.
- Backend logout no longer revokes the Bearer JTI when it belongs to a different session than the logout target — prevents collateral damage to an unrelated session when the cookie authorizes the logout.
- Broadcast credentials from a new session clear a stale logout intent — prevents a failed logout retry from blocking session restoration on page reload when another tab established a valid session.
- Sandbox handshake binds the ready message to the specific iframe document via the URL render key — prevents a stale ready from a previous document (racing with a renderKey change) from triggering content delivery to the wrong iframe.
- Multi-file artifact preview tracks file path changes (rename, add, remove) in addition to content — prevents stale rendering after file rename without content change.
- Math tokenizer resets `lastIndex` after skipping an escaped `\$` delimiter — prevents the regex from consuming a span that includes a subsequent valid `$...$` token (regression: `\$5 and $x$`).
- Jsoup updated from 1.19.1 to 1.24.1 — includes defense-in-depth improvements for redirect credential handling, DOM cycle rejection, and URL host validation.
- Backend logout now always revokes the Bearer-identified session (user intent) rather than the cookie session when the two differ, and preserves cookies belonging to the other session.
- Logout request body `sessionId` declares the target session for revocation; the server enforces that at least one credential (Bearer or refresh cookie) references that session before authorizing the operation. Session ID alone is not a credential — unauthenticated or mismatched requests return 403.
- Logout retry on page load is now protected by the cross-tab auth lock, preventing duplicate revocation across tabs. Retries succeed when the refresh cookie is still present (browser sends it automatically); retries without any credential return 403 and the session expires naturally.
- Sandbox runtime re-registers `message` and `pagehide` event listeners after `document.open()`/`document.close()` — `document.open()` removes all previously registered listeners per the HTML Standard.
- Sandbox handshake uses a one-time `initSent` guard in parent components, preventing duplicate initialization from replayed `sandbox-ready` messages.
- Removed unused `resolveFileReferences()` from `file-tree-utils.ts` — HTML resource resolution is handled by the sandbox runtime.
- Math tokenizer uses backslash parity counting instead of single-character negative lookbehind — correctly handles sequences like `\\$x$` where the dollar sign is not escaped.
- Jsoup updated from 1.18.3 to 1.19.1 for dependency hygiene.
- Refresh token and trusted device token moved from localStorage to HttpOnly cookies — eliminates XSS token theft vector.
- Added Origin/Referer validation on cookie-authenticated refresh endpoint as CSRF defense-in-depth alongside SameSite=Lax.
- Logout now sends CSRF headers via `api.post()` instead of raw `fetch`, preventing CSRF filter rejection.
- Trusted device cookie is preserved across logout (only session cookie is cleared).
- Centralized cookie management via `AuthCookieService` with configurable `Secure` flag for HTTP-only deployments.
- Artifact sandbox uses HTTP-served runtime document (`/_sandbox/runtime.html`) with its own Content-Security-Policy header (`connect-src 'none'; form-action 'none'; frame-src 'none'`) — policy is enforced by the server, cannot be relaxed by user content, and persists through `document.open/write/close`.
- Multi-tab session coordination via BroadcastChannel — logout in one tab immediately clears session in all tabs.
- Legacy localStorage tokens (`nyravio_rt`, `nyravio_tdt`) are cleaned up on initialization.
- Cookie-based logout fallback: logout now works even when the JWT access token has expired, using the refresh cookie for session identification.
- Logout intent flag prevents automatic session restore on page reload after a failed server-side logout.
- Concurrent silent refresh calls are deduplicated via a shared promise, preventing token rotation races.
- SPA CSP inline script hashes now computed via Jsoup HTML parsing instead of regex — eliminates confirmed extraction failures (src after type, `>` in quoted attributes, empty external scripts).
- Sandbox artifact CSP delivered as HTTP header on the sandbox runtime document, enforced by a dedicated Spring Security filter chain (`@Order(-1)`). CSP now includes `sandbox allow-scripts` directive — the runtime is sandboxed even when navigated to directly (outside an iframe), preventing same-origin access to cookies, storage, and DOM. `frame-ancestors 'self'` restricts embedding to the application origin. Security chain restricted to the exact runtime endpoint (`/_sandbox/runtime.html`), preventing other resources under `/_sandbox/` from receiving the relaxed CSP.
- Sandbox message protocol hardened: origin validation on incoming messages, one-time initialization with generation binding, stale message rejection, intra-sandbox clipboard forwarding separated from parent messages, pagehide cleanup. Runtime documents self-navigation limitations and network isolation boundaries explicitly documented.
- Sandbox multi-file resource resolver enhanced with `../` path normalization, stylesheet `media` attribute preservation, module script `type` attribute preservation, and empty file handling.
- Unified auth coordinator: all auth-state-changing operations (login, MFA verify, refresh, logout, setup) are serialized via Web Locks (`nyravio-auth`) with Promise-based fallback mutex — prevents concurrent token rotation races across tabs.
- Refresh ping-pong eliminated: tabs now share credentials directly via BroadcastChannel (`session-credentials` message) instead of triggering redundant refresh calls.
- Session-bound logout intent: logout intent flag stores the session's non-secret UUID (`sessionId`) instead of the CSRF HMAC token — no secrets in `localStorage`.
- Stale logout prevention (backend): when both Bearer token and refresh cookie are present in a logout request, their session IDs are cross-validated. A stale Bearer from a previous session cannot revoke the current session — the refresh cookie is authoritative.
- SAML ACS CSRF exemption: the SAML Assertion Consumer Service endpoint (`/api/auth/sso/saml/acs`) is exempt from Origin header validation, as it receives cross-origin POST from the Identity Provider. The SAMLResponse is validated cryptographically, which is stronger than Origin checks.
- SPA CSP startup contract: `nyravio.spa.enabled=true` now requires a readable `index.html` at the configured frontend directory — startup fails fast with a clear error rather than silently serving a broken CSP. Frontend directory configurable via `nyravio.spa.frontend-dir`.
- Clipboard copy from sandboxed artifacts is size-limited to prevent flooding.
- Markdown inline formatting rebuilt with proper delimiter pairing: flanking rules prevent literal `*` (e.g. `2 * 3`) from becoming emphasis; per-key index map matching ensures unclosed delimiters render as literal text; inline math `$...$` tokenized as structural tokens to protect content from formatting. Backslash escaping for formatting delimiters (`\*`, `\~`, `\\`, `\$`) — escaped delimiters render as literal characters. Delimiter matching uses O(n) per-key index map instead of O(n²) backward stack scan.
- Search highlighting uses DOM TreeWalker for structural text node processing instead of regex-based HTML splitting.
- Artifact HTML processing uses standard DOM `outerHTML` serialization instead of manual attribute escaping.
- Inlined scripts no longer carry meaningless `async`/`defer` attributes that falsely imply external-script loading semantics.
- MCP proxy now explicitly excludes `Content-Type` header from inbound request forwarding.
- Improved CodeQL suppression comments with precise justification of alternative CSRF mechanisms.
- Origin validation now compares scheme, host, and effective port using `URI.create()` for robust parsing, rejecting cross-scheme attacks (e.g., `http` vs `https` on the same host).
- Artifact sandbox iframes migrated from blob URLs to HTTP-served runtime document — HTTP CSP headers are authoritative and cannot be relaxed by user content (unlike blob: CSP inheritance or meta tags).
- SPA CSP `frame-src` narrowed from `'self' blob:` to `'self'` — sandbox is now same-origin via HTTP, blob: no longer needed.
- Multi-file resource resolution (DOMParser inlining) moved from parent context into the sandbox where `connect-src 'none'` blocks any network side-effects.
- Logout intent persisted in localStorage (cross-tab visible) with retry on next initialize, preventing session restore after partial logout.
- Cross-tab refresh serialized via Web Locks API (`navigator.locks`) to prevent concurrent token rotation.
- Markdown inline formatting state machine now tracks bold/italic/strikethrough across structural token boundaries, correctly formatting `**bold [link](url) text**` while preserving URL and code span integrity.
- Unified CSRF enforcement in `CsrfValidationFilter` — two-layer validation (Origin/Referer + session-specific HMAC/X-Requested-With) centralized in a single filter. Redundant controller-level CSRF checks removed.
- SPA security chain no longer disables Spring CSRF (`csrf.disable()` removed) — the GET-only security matcher makes Spring's default CSRF inert without explicit suppression.
- Cookie-only state-changing requests (refresh, logout with expired JWT) now require `X-Requested-With: Nyravio` header, enforced by the unified CSRF filter.
- Reverse proxy TLS termination support: `server.forward-headers-strategy: native` documented for correct Origin validation behind proxies; Tomcat restricts trusted proxies to private IP ranges by default.
- Failed logout retries no longer clear the intent flag — the intent persists until the server confirms revocation or a new session is established.
- Cross-tab auth coordination upgraded to unified Web Lock (`nyravio-auth`) with post-lock staleness guard — refresh aborted if logout intent was set while queued.
- Legacy localStorage credential cleanup (`nyravio_rt`, `nyravio_tdt`) runs on every initialization. These keys are unused since the HttpOnly cookie migration and will be removed automatically.
- MCP OAuth token exchange now sends `application/x-www-form-urlencoded` Content-Type instead of `application/json` — fixes OAuth 2.0 RFC compliance for token and refresh endpoints.
- MCP HTTP transport `send()` overloads accept an explicit `ContentType` parameter and reuse the caller's `ObjectMapper` — eliminates per-request `ObjectMapper` instantiation and prevents Content-Type mismatches.
- HTTP 409 (session identity mismatch) during token refresh now calls `clearSessionState()` instead of partial state reset — preserves the invariant that active credentials are always consistent with session identity, enabling clean recovery via BroadcastChannel or next refresh cycle.
- MCP JSON-RPC transport eliminates double serialization: `buildPost()` serializes once and the pinned client reuses the pre-serialized body via `sendJson()` instead of re-serializing the same JsonNode.
- Deterministic 409 recovery: after session identity mismatch clears local state, a 150ms recovery timer triggers `silentRefresh()` without `X-Expected-Session` — guarantees automatic recovery from the cookie's valid session even without BroadcastChannel delivery.
- Docker smoke test verifies production HTTP security headers (CSP, HttpOnly, SameSite=Lax, X-Content-Type-Options, server disclosure) against the real Spring backend + PostgreSQL deployment.
- Recovery timer lifecycle hardened: `setSession()` and `applyBroadcastCredentials()` cancel pending recovery timers — prevents stale recovery from rotating a valid session established after the 409. Recovery bound to session generation for staleness guard.
- Recovery guarantees terminal state: attempt counter limits consecutive 409 recoveries (max 2); network failure or 5xx during recovery immediately sets `sessionExpired` — eliminates limbo state where the user has no auth and no retry.
- Production header verification made strict: CSP directive content checked (default-src, script-src), cookies matched by name (`nyravio_rt`), Path verified as `/api/auth`, Secure flag conditional on scheme, Cache-Control is now a hard gate.
- Production browser verification via Playwright against real Docker deployment: validates SPA bootstrap under CSP, HttpOnly cookie jar behavior, CSRF-protected operations, and concurrent multi-tab auth — integrated into CI Docker smoke job.
- Cross-tab refresh uses immutable `RefreshOpContext` captured once before lock queuing — prevents identity drift during async boundary crossings. Each path (refresh, recovery) threads its captured context to `performRefresh`, which uses it for `X-Expected-Session` and all staleness checks.
- Two-path logout architecture: Path A (targeted server call with explicit sessionId for active sessions) vs Path B (local recovery cancellation via sessionStorage marker for 409 recovery state). Prevents logout during recovery from revoking the wrong session via shared cookie.
- Typed `LogoutResult` (`'completed'` / `'cancelled'` / `'superseded'`) from `logout()` — callers can distinguish outcomes. Sidebar navigation uses auth state check (`!isAuthenticated`) as sole redirect gate, preventing stale logout from disrupting a new session established by another tab.
- Pre-lock cancellation: `logout()` synchronously cancels pending recovery (timer, generation, flag) before acquiring the auth lock — eliminates the window where a queued recovery could proceed after the user initiated logout.
- Recovery cancellation persistence: in-memory `recoveryCancelled` boolean as primary state with sessionStorage backup for reload. `recoveryCancelledResolved` flag prevents stale marker re-hydration after explicit login.
- Three-outcome refresh model: post-lock freshness check distinguishes satisfied (broadcast delivered fresh credentials), stale (identity changed), and proceed-to-HTTP — eliminates redundant server calls and prevents same-session broadcast from incorrectly invalidating in-flight refresh.
- Pre-HTTP staleness detection: `performRefresh` captures pre-HTTP snapshot (recoveryGeneration, appliedRevision) to detect changes during the HTTP round-trip only — late HTTP errors from concurrent token rotation do not destroy fresh credentials delivered by broadcast.
- Typed `RefreshOutcome` (`'success'` / `'stale'` / `'error'`) from `performRefresh` — safety net only triggers for stale responses with authoritative credentials (`appliedRevision >= observedRevision`), not genuine HTTP failures. Network errors and 500s where old JWT hasn't expired are no longer silently swallowed as successful refreshes.
- Legacy logout intent ownership: raw intent snapshot captured before async server retry; compared after to prevent unconditional clear of newer intents set by other tabs during the server call. Applies to intents without `@revision` suffix from before the ownership mechanism was introduced.
- Revision-based logout intent ownership: `clearLogoutIntent(ownerRevision?)` only clears the intent when its `@revision` suffix matches the caller's captured revision. Deterministic concurrent test proves newer intents survive old operations' clearLogoutIntent.
- Production browser verification expanded: CSRF real API mutation test (POST `/api/threads` with/without X-CSRF-Token), cross-tab logout propagation, revoked credential replay rejection (stale JWT after logout returns 401), sandbox opaque-origin enforcement via localStorage access block, concurrent session refresh under real backend, unconditional Secure cookie flag assertion (backend `secure-cookies: true` regardless of transport protocol).
- Tenant context propagation instrumented at key async call sites (`ToolLoopOrchestrator`, `DefaultToolDispatcher`, `ChatCompletionHandler`, `AgentTaskOrchestrator`, managed executor tiers) via `AsyncContextSnapshot` — prevents cross-tenant data routing when continuations execute on threads without ambient tenant context.
- Audit log entries route through the correct tenant database via TenantContext restoration in the AuditService virtual-thread worker — prevents audit records from landing in the wrong physical database.
- Transaction-level tenant identity enforcement (`TenantAwareTransactionManager`) rejects transactions without an active tenant context in multi-tenant mode.
- Fail-closed admin config policy: `ConfigResult.Unavailable` (infrastructure failure) is never silently treated as `Absent` — configuration read failures result in denial rather than permissive defaults.
- Connection pool isolation per tenant with health checking, eviction on suspension, and revalidation prevents connection leaks across tenant boundaries.
