# Architecture

Nyravio separates the user-facing workspace from provider-specific model, retrieval, and tool integrations.

## Boundaries

- **Frontend:** presentation, input, streaming display, accessibility; never holds privileged provider credentials or tenant-wide secrets.
- **Application backend:** identity, authorization, tenant context, conversation state, context assembly, streaming protocol, audit events, quotas and provider dispatch.
- **Provider adapters:** normalized model requests, streaming events, timeouts, retry eligibility, and usage reconciliation.
- **Knowledge adapters:** access-controlled corpus ingestion and retrieval; open integrations must work independently of optional proprietary services.
- **Tool gateway:** per-user and per-tenant policy enforcement, approval, rate limits, audit, and sandboxing of untrusted operations.
- **Optional services:** additional retrieval, audio processing, code execution, extraction, voice, and image generation; failure or absence is observable and cannot corrupt core state.

## HTTP and application services

Spring MVC controllers validate transport inputs, extract authenticated claims and
map application results to HTTP or SSE. Application services coordinate persistence,
access checks and transaction boundaries within the owning feature package.
`ArchitectureTest` resolves Java symbols for controller stereotypes, including
composed annotations. It rejects direct dependencies on Spring Data and custom
repositories, declarative and programmatic transaction management in controllers,
and references from application services to controllers or their nested types.

Private message pages and public shares authorize access separately. Both supply
the authorized page IDs to `MessageAttachmentReader`. It reads up to 5,000 links
in display order and fetches ready files for the tenant in one batch. Empty pages
skip both queries. Each endpoint retains its own reaction and message projection.

`GeneratedImageService` checks tenant and owner before accessing stored content.
Thread listings also require access to the conversation. File removal follows
the database commit, including when a caller supplies an enclosing transaction.
Storage cleanup is best effort. A storage failure after commit can leave an
unreferenced file and is logged for operators.

## Realtime connections

A signed-in tab opens `GET /api/events/stream`. The `system.connected` frame
provides a server-generated connection ID. On page exit the browser sends
`DELETE /api/events/stream/{connectionId}` with its usual authentication and
CSRF headers using a keepalive request. The server checks the tenant, user and
session under the registry lock. Repeated closes and unknown or unowned IDs
return the same empty response. Other tabs retain their slots.

On page exit or a transport failure the tab records only the ID being closed in session storage.
If delivery is unconfirmed, the next connection attempt retries that idempotent close once
alongside its handshake. An active ID is never stored for a cloned tab to inherit.
If neither request arrives, a failed event or heartbeat write ends the subscription. Servlet
completion and reactive finalization can race, so registry removal is idempotent.
Quotas remain local to the serving instance. Deployments with multiple instances
should route the close to the instance hosting the stream for immediate cleanup.

Spring Security retains the validated principal in request attributes through
servlet redispatch without opening an HTTP session. A committed SSE response
cannot render Tomcat's included error page a second time.

## Prompt pipeline and tool dispatch

The platform core and required organization policy stay active in interactive chat.
Conversation instructions default to Append on new installations. Existing
workspaces retain their configured behavior, including implicit Replace.
Replace only takes effect for a nonempty conversation override. It excludes
optional organization, model, project and personal custom instructions.
It does not purge stored preferences, style settings, evidence or history.
Project, personal and conversation text retains the user role. The conversation
dialog requests only the applicable static source labels with ownership,
project and model checks. It never requests assembled messages.

InstructionPlan applies the same inheritance decision to the source labels
and to dispatch. Dynamic evidence and activated skills are outside this
static summary. Each permission check uses its own configuration snapshot.
Model profiles store an identifier. Built-in text is loaded once from
classpath resources and belongs to the server. Editing a preview stores custom text
instead. Clearing that text restores inherited behavior. Profiles specialize
behavior separately from request templates in the prompt library. Background
tasks use their own output contracts. The admin preview reads packaged
defaults, and clearing a task override resumes inheritance. Voice has no
dedicated built-in task prompt.

The trusted prefix starts with platform rules, mandatory policy and inherited
organization defaults. Shared behavior and response composition precede the
model profile or custom model text. Canvas syntax and tool guidance follow.
The final request groups system and developer messages in their original
relative order before conversation data. Adapters with one instruction field
separate blocks with blank lines. Web results remain user data, with citation
guidance supplied separately.

Managed interactive requests pass through [skill disclosure](MODEL_TOOLS.md) after tool filtering. SkillSource supplies scoped manifests. SkillRegistry assigns trust on the server and rejects ambiguous names. Only packaged resources loaded at startup qualify as platform instructions. A successful built-in read returns an internal activation marker and a bounded receipt. Ordinary results remain tool data. Final validation rebuilds one platform block from retained activations and the actual tool set, spending spare input budget on details after accounting for schemas, messages and output reserve. Background requests bypass this stage.

### Structured chat completions

`POST /api/v1/chat/completions` and its aliases accept an optional
`response_format` (also `responseFormat`). Omitting it keeps ordinary chat
behavior, including for questions that mention JSON.

```json
{
  "model": "registered-model",
  "messages": [{"role": "user", "content": "Sum 1 and 2."}],
  "max_tokens": 512,
  "response_format": {
    "type": "json_schema",
    "schema": {
      "type": "object",
      "properties": {"total": {"type": "integer"}},
      "required": ["total"],
      "additionalProperties": false
    },
    "allow_text_fallback": false
  }
}
```

Use `{"type":"json_object"}` for a single JSON object without a schema.
Type names are case insensitive. Supply the schema directly as a JSON
object with root type `object`. The server checks its structure, limits
the compact representation to 32,768 UTF-16 code units and nesting depth
to 32, and rejects external references. Use the target provider's supported
JSON Schema subset. For native Anthropic and OpenAI-style schemas, close
objects with `additionalProperties: false`. OpenAI-style strict mode also
requires every property in `required`. Other dialect checks remain the
provider's responsibility.

| Provider | JSON object | JSON schema |
| --- | --- | --- |
| OpenAI-compatible and Local | `response_format.type=json_object` | `response_format.json_schema` with strict mode |
| Anthropic | Text fallback only | `output_config.format.schema` |
| Google | `generationConfig.responseMimeType=application/json` | Also `generationConfig.responseJsonSchema` |

Register JSON output or Schema output for the corresponding native mode.
For Google, enable JSON output with tools only on registrations that support
the combination. Otherwise, requests carrying functions or tool results require
explicit text fallback. This flag cannot enable tools or JSON by itself.

Invalid contracts and unsupported strict modes return an SSE error with
`invalid_input` before provider dispatch. With `allow_text_fallback: true`,
an unsupported native mode retains the JSON instruction and projects the
schema into a separate user message on each dispatch. The schema consumes
input budget and never enters stored chat history. This option does not
retry provider errors. Structured turns bypass Canvas disclosure and parsing.

Consume only a final, successful turn. A refusal produces `content_filter`,
and interrupted or truncated generations are incomplete. Validate the
result before use, especially with best-effort text fallback.

Workspace lookups recheck scope before execution and batch-check provenance on subsequent dispatch. Conversation search consent lives outside general settings imports. Result anchors expire with the execution. Artifact continuation requires a matching version.

Personal memory resolves the caller and permitted project before candidate selection.
On PostgreSQL with pgvector, migration V90 converts big-endian float32 index rows
in batches to dimension-independent vectors. Invalid cache rows are eligible for
background repair. A generated term array and a partial GIN index cover active
facts. The migration rewrites tables and needs maintenance time and disk headroom.
Back up before upgrading. Restore that backup to roll back the storage change.

MemoryCandidates scores both global and allowed project facts across all ages.
Before either shortlist is limited, the database chooses one row per
normalized statement and structural key. Project scope precedes global,
then user edits and stable IDs break ties. This window sort trades server
work for bounded JVM results even when the leading matches are duplicates.
The lexical query orders overlap by coverage and inverse document frequency.
The dense query checks tenant, owner, active state, encoder key, dimension and
fact version before exact cosine scoring. The query returns scores and
versions alongside up to five repair keys ordered by last attempt or
creation time and then by ID. Both native vector and text columns support
database-side scoring on PostgreSQL. Exact scoring scans eligible vectors
inside the database. See [personal memory retrieval](#personal-memory-retrieval)
for admission, fusion and background repair.

Each workspace memory result has a server-only snapshot of its hit versions,
opaque references and excerpt mode. Subsequent dispatch rechecks authorization
and removes changed or forgotten hits without discarding unrelated hits or
breaking tool-call pairing. A missing permission or failed validation blocks
dispatch. Only the mutation receipt confirms an operation.

`llm.PromptLibraryInput` defines the request key and length limit for library
instructions. The controller checks the limit before managed history writes.
The prompt stage uses the same contract when injecting instructions at dispatch.

`ContextAssembler` owns provider ordering, budget planning, redistribution and
the final size check. `ConversationHistory` defines turn boundaries shared by
classification and compression, and renders selected messages in source order.
`ContextBlockTrimmer` applies the retention policy for each block, keeping
whole turns together when dropping older history.

The `llm` package owns the request and the `PipelineRequestKeys` used to pass
server-resolved prompt and model inputs between stages. Context assembly and
tool injection consume these keys without exposing their implementations to
the orchestrator.

Server-owned instructions carry internal provenance through role adaptation.
The final dispatch replaces the owned Canvas block using the authorized schemas
and remaining budget. Matching a message name alone cannot establish ownership.
Roles and output limits remain unchanged through final validation. Each
adapter translates them at the wire boundary. Tool descriptions from external
servers remain bounded schema metadata and carry no policy authority.

`ToolLoopOrchestrator` depends on `llm.ToolDispatcher`. Spring wires
`tool.DefaultToolDispatcher`, which routes approved calls to built-in handlers
or the external dispatch port. The dispatcher checks route-specific permissions
and connection identity when resuming approvals. `ToolExecutionLifecycle`
coordinates reservation, start and completion through `ToolExecutionLedger`
using the snapshot captured at dispatch. Evidence must fit the result budget
before success is recorded. A completed side effect can be acknowledged without
returning the result body. `ToolDispatchAudit` records lifecycle and server
events on a best-effort basis. The `tool` package bounds MCP results before
they return to the model loop.

## Managed turns and document citations

At application startup, `llm.InterruptedChatTurnRecovery` visits active tenants
and delegates interrupted turns to `ManagedConversationHistoryService.finishTurn`.
The service owns the transaction and checks the current branch before restoring
history. The listener clears the tenant context even when recovery fails.

The model loop requests citation links from `corpus.DocumentCitationService`
only for excerpts sent to the model. The service signs the source version,
Unicode code point range and access scope. When a reader follows a link,
`DocumentCitationController` supplies the authenticated tenant and user.
The service verifies the token and passes a `DocumentCitationLocator` to
`VectorSearchService`, which checks current access and source availability
before returning the excerpt.

Chat messages and document chunks use `embedding.EmbeddingJdbcType` for
Hibernate writes to native PostgreSQL vector columns and text storage.

## Authentication and MFA

Within `identity`, `AuthController` and `MfaController` handle request validation, headers, cookies and response mapping. `LoginService` coordinates password and MFA sign-in, `SessionAuthenticationService` handles refresh and logout, and `MfaEnrollmentService` manages enrollment and recovery code replacement. `MfaService` owns authenticator and recovery code verification.

Each operation runs in a tenant-routed service transaction. Invalid credentials return a rejection so that failed attempts and lockouts can commit. Rejection after refresh rotation throws to roll back the rotation and revocations together. Controllers receive credentials only after the transaction commits. Session and security epoch cache invalidation runs after commit.

The browser keeps reactive session state, request cancellation and refresh timers
in `auth/service.svelte.ts`. A storage event advances the observed revision.
The matching broadcast can still supply credentials until that revision has
been applied. `auth/shared-session.ts` handles the shared counter and logout
markers. Logout retries check ownership again after the server responds.
Web Locks coordinate cooperating tabs when available. The fallback mutex
serializes work only within its own tab.

Display preferences are optional. A browser that denies storage access can
still render sign-in and clear in-memory preferences on logout.

## Account management

The `account` package coordinates initial setup, profile operations and user administration.
It depends on `identity` for users, credentials and sessions. User administration also
coordinates permission cache invalidation. Profile export reads preferences in a
read-only transaction. Avatar uploads keep file metadata, profile updates and the
event log in one transaction. A rollback removes the newly written file. Removing an
avatar from a profile only clears the reference.

Only an atomic database increment changes the security epoch after account creation.
Hibernate excludes the column from ordinary user updates so flushing a previously
loaded user cannot restore an older epoch. Epoch and permission cache invalidation
for administrative reactivation runs after commit.

Setup checks the configured token or network policy before starting a serializable
transaction. The first administrator, setup marker and session commit together.
The controller writes the session cookie after the transaction returns.

Password recovery, API keys and trusted devices stay in `identity`. Password reset
requests reserve a slot in the tenant and email rate window before account lookup.
Issuance and confirmation lock the same user row. Issuance retires earlier links
and inserts the replacement in one transaction. Confirmation conditionally consumes
the submitted token, retires any remaining links, updates credentials and revokes
sessions together. A rollback restores the previous token state. Invalid links
produce the same HTTP response as a successful reset.

Password reset mail is best effort. A synchronous after-commit callback checks
that the link is still active in the tenant before calling the notification
transport. A rollback sends nothing. A later reset can still supersede the link
during delivery. The request may wait for the mail provider, but the issuing
transaction has released its account lock. A failed check or delivery produces
a generic warning and leaves the committed token and rate limit in effect.
There is no automatic retry. Users can request another link within the limit.

In multi-tenant mode, `ActiveTenantResolver` verifies the requested tenant against
the control plane. It can reuse an exact match verified by the request filter.
Federation parameters and authentication headers retain separate validation errors.
A tenant context set by a background job does not establish active status.

## Deletion and retention

For permanent deletion, `ProjectService` checks the administrator role and locks
the tenant-scoped project. A concurrent delete then sees a missing project.
The project module requires synchronous cleanup through `ProjectReferenceCleanup`.
Its implementation in `lifecycle` detaches threads, returns project collections
to private scope, marks project facts forgotten and removes their vectors in bulk.
Before writing a vector, the publisher rechecks project facts under a shared row
lock. This orders the write with deletion without holding a lock during encoding.
Documents and their indexes remain with the retained collections. Membership removal and
the project delete follow in the same transaction. Any failure rolls back the
entire sequence. Owner-driven archiving remains a separate operation.

The upload module owns the file ingestion status and the `UploadDeletion` contract.
Both upload and collection deletion paths authorize independently and lock the
file row. The corpus implementation joins that transaction, removes chunks and
parse and ingestion jobs, detaches the file and marks it deleted. PostgreSQL
vectors disappear with their chunks. Embedded index removal follows commit.
Soft deletion retains the stored bytes for the existing storage cleanup policy.

## Cross-cutting invariants

- Tenant identity comes from trusted authenticated context, never a client-controlled tenant header alone.
- Authorization is enforced at every data boundary and asynchronous continuation.
- Unknown or untrusted outbound URLs are validated against an SSRF policy.
- Model-generated HTML, citations, tool outputs, markdown links, and file references are treated as untrusted.
- A stream may terminate because of client disconnect, tool cancellation, provider failure, quota, or normal completion. Each path has defined cleanup and accounting behavior.
- Provider reasoning metadata is displayed only to the extent an API actually exposes it; never manufacture or expose hidden chain-of-thought.
- Privileged features fail closed. Disabled optional capabilities are invisible or clearly unavailable, not silently represented as completed actions.

## Pending empirical decisions

An embedded relational database, PostgreSQL engine compatibility, exact SSE/reactivity boundaries, network backpressure behavior, dynamic tenant database lifecycle, and all default performance budgets require proof-of-concept testing before becoming hard architectural invariants.
### Artifact identity

The model supplies a conversation-local name. Before streaming a managed response,
the server reads the tenant and thread's first-version handles. Each new name gets
an opaque server ID shared by stream events, REST, Canvas and subsequent versions.
Missing, invalid and duplicate names within a response receive independent names.
Existing public IDs remain usable. Both the public handle and the thread-local
name have unique version constraints. Neither is a credential. Access still
requires authorization on the owning thread. The final message and its generated
versions commit in one transaction.

Provider history is reconstructed after selecting the authorized branch and
before token budgeting. The latest turn with artifacts contributes up to four
assistant excerpts sharing 8192 characters of body text, including edits tied
to those messages. Images are represented by metadata. Older empty assistant
messages use a short marker. Tool calls and results keep their native structure.

Thread summaries include earlier message references for versioned artifacts.
Each card opens the last edit anchored to its own message. A historical card
uses the existing read-only version endpoint, including on sibling branches.

## Conversation search and history

`GET /api/search/conversations` ranks conversations. A result can include
`messageId` when its snippet comes from a matching message on the active
branch. A title match without a matching message opens the conversation
normally. Clients should accept both absent and null message IDs.

The authenticated `GET /api/threads/{threadId}/messages` endpoint accepts
an optional `around` message ID. This selects the page containing that
message in newest-first order, with ties broken by descending ID. The server
checks ownership and the active branch before locating the page. A missing
or inactive target returns 404. Opening a result never activates a branch.
Clients should verify that the response still contains the target because
history can change between requests.

Authenticated history pages include ordered `siblingIds` for branch
navigation, limited to 100 per parent. The server loads these IDs in one
batch without returning alternative message bodies.

## Model and administration catalogs

The settings administration tab owns its connection, model and group lists.
Expanded sections subscribe to these lists and keep edits in separate drafts.
Successful writes update the owning list from the server response. A connection
test belongs to one saved revision. A change to that revision invalidates both
the displayed result and any outstanding test for it.

The session model store owns the selection catalog. An edit to an already
authorized model can update its display fields directly. New models, restores,
visibility changes and binding changes require a selection catalog read.
Deleting a model or disabling its connection immediately removes unavailable
selections and pins. Messages retain their original model IDs. New task
selections store registered model IDs. Existing base names remain
readable under the caller's model visibility policy.

Readers of a list share the pending request. A write or refresh supersedes
all pages of the pending snapshot. After the pending read settles the owner
performs one new read for the latest revision. A failed read retains the last
complete snapshot. Logout invalidates pending work and clears session data.

### Model list API

`GET /api/models` continues to require `READ_MODELS` and defaults to active
records visible to the caller in the current tenant. Three optional boolean query
parameters default to false.

- `includeDeleted=true` includes soft-deleted records. The server requires
  the administrator or system administrator role. Other callers receive 403.
- `excludeUnavailableBindings=true` filters out explicit bindings to missing
  or disabled connections and bindings whose allowlist excludes the base model. Unbound models retain automatic routing semantics.
  This filter checks configuration only and performs no network probes.
- `requireRoute=true` returns only active registrations with a configured route.
  An unbound model needs at least one enabled connection allowing its base ID.
  An explicit binding must match that connection. This check uses a single
  catalogue snapshot per page and does not contact providers. It cannot
  predict outages or replace dispatch authorization.
  For an empty page, `X-Model-Setup` distinguishes no visible models (`access`)
  from visible registrations without a route (`unroutable`). Only administrators
  receive setup hints for absent connections (`connect`), all disabled
  connections (`disabled`) or missing registrations (`register`).

The workspace uses the routed projection for the picker, composer and setup
wizard. It evaluates empty-state hints only after reading all pages. Any
usable row permits selection, even without a default. Registry administration
continues to use the separate administrative projection.

Use the same flags on subsequent requests with `after` set to the previous
`X-Next-Cursor`. Follow `X-Has-More` even for an empty filtered page. The
cursor advances over the authorized rows before the connection filter.
On `PATCH /api/models/{id}` an empty `providerConnectionId` removes the binding.
Omitting it preserves the binding. Restoring a model can return 409 when its
name is in use or the tenant is at its model limit.

### Provider identity and dispatch

The provider administration endpoints own the catalogue and its per-tenant
high-water mark. Both keys are excluded from generic configuration access.
All catalogue edits take the same PostgreSQL transaction advisory lock before
reading the array. Allocation and replacement commit together. Deletion
drops the encrypted credentials and preserves the highest allocated number.
Existing installations initialize the counter on first create or delete using
current connections, model references including deleted records, and retained
provider audit IDs. No schema change or model rewrite is required.

Keep both configuration entries together during backup and restore. Complete
the upgrade on all writers before editing providers. Administrators should
review historical bindings if an older version already reused an ID. An
existing collision cannot be inferred reliably from the number alone.

The decrypted catalogue cache is reusable only for a matching persisted
snapshot. List filtering builds one binding map. Registered dispatch checks
the selected connection again before sending, including tool continuations.
A tenant with only deleted registrations still enforces model resolution.
Missing explicit connections fail closed. Reassign a model with
`PATCH /api/models/{id}` and a string `providerConnectionId`.

### Dispatch boundaries

The server refreshes mandatory organization policy before dispatch,
including tool continuations and background requests. A changed policy
must fit the request budget. User preferences and retrieved facts cannot
replace mandatory instructions. A valid disabled automatic memory injection
setting leaves separately authorized operations available. A malformed
safety setting suspends model access, new facts and imports while retaining
owner access to inspect, edit, forget and export existing facts.

Operator-managed model credentials are resolved for each exchange against
the tenant, connection index, protocol, destination and authentication
strategy. A missing binding or unavailable source blocks the request.
See [operator-managed credentials](INSTALL.md#operator-managed-model-credentials).

### Native completion protocols

Model Management stores protocol capabilities with each registration. Use the
provider's contract for the deployed endpoint and model version. Aliases and
model names do not select a protocol. The server resolves the registration,
strips unsolicited capabilities on unregistered routes and checks the snapshot
again before each dispatch. Capability snapshots use sets of known flags. Order, duplicates, case and
whitespace do not change the effective registration. Unknown flags grant no
authority. A change to known capabilities during a tool exchange requires
a fresh turn. The provider catalogue exposes protocol options to the admin
form. The same definitions validate newly selected flags and changes to the
bound connection. Existing incompatible flags can be removed explicitly.

| Capability | Effect |
| --- | --- |
| Developer instructions | Send instruction messages as developer in Chat Completions. The default is system. |
| Use max_completion_tokens | Use max_completion_tokens on a compatible gateway. The official OpenAI host uses this field by default. |
| Omit sampling controls | Leave sampling to the provider, including seed and penalties. Use for deployments that reject sampling controls. |
| Adaptive thinking | Ask Anthropic to allocate thinking dynamically. Manual thinking requires at least 1024 tokens and less than the output limit. Both modes omit sampling. |
| Use provider default thinking level | Use the Gemini deployment's default level and omit numeric thinking budgets on level-only deployments. |
| Multimodal tool results | Allow supported inline Gemini tool result parts. Otherwise send the normalized text. |
| Allow top_k sampling | Enable top_k only on local Chat Completions servers implementing this extension. |

Recheck existing registrations that relied on implicit name matching. The
default chat protocol stays Chat Completions. Configure developer roles,
completion limits and sampling independently. For Gemini API keys use Custom
header on generativelanguage.googleapis.com. It selects x-goog-api-key and
the JSON Schema form of function declarations. Custom header on gateways
continues to use X-Api-Key. Bearer authentication remains available.

A tool loop owns one private continuation per subscription. It binds native
parts to the exact assistant message produced by the loop. Reconstructed
history cannot claim these parts. The adapters preserve ordered Messages
blocks and Gemini parts, including signatures. Only provider-issued Gemini
IDs go back on function responses. Internal progress resets the idle watchdog
without sending reasoning to the client. Cancellation, failure and completion
release the state. The aggregate native SSE payload limit for these two
adapters is 4 MiB per execution. Exceeding it fails the turn before incomplete
calls can execute. Input budgeting includes an estimate for additional native
content. Actual provider accounting, especially for signed blocks, can differ.
Signatures are unavailable after the execution and are never recreated.

Authorized workspace reads remain available to the live tool loop. The public
result event and new durable history use a completion marker. Stored call
arguments omit workspace queries and memory mutation inputs. On reload the
model history drops expired reads, memory mutations and their corresponding
results, including those in legacy records. Replay reconstructs the portable
call ID, function name and arguments and omits native provider extensions. Independent calls in a mixed batch retain their
results. Existing database rows are not rewritten.

### Background generation

Title and suggestion jobs run after answer persistence. They use the verified
conversation owner and tenant carried across the executor boundary. Emoji
requests verify message ownership. Autocomplete and image prompts use the
authenticated caller. Each request loads the current account and passes user,
role, correlation ID and applicable conversation scope through the ordinary
completion pipeline. A server-only task marker suppresses interactive tool discovery and prevents
unsolicited tool calls from starting another turn. The dispatch stage
rechecks account status, tenant,
model visibility and applicable thread and project access.
Task templates and input retain platform policy, language and token limits.
Background assembly bypasses interactive prompt layers, preference styling,
memory recall and document retrieval even with the Context Engine disabled.

Selection prefers the configured local task model, then the external task
model, then the chat model. An inaccessible selection never triggers another
provider attempt. Task failure preserves the main answer. A title may use the
existing text fallback. Suggestions are delivered as a user-scoped event.

### Assistant model attribution

The streaming completion envelope retains the requested `model`. After
authorization and dispatch, a metadata chunk with empty `choices` carries
the optional `resolved_model_id` of the registered model. This is the
registration used for the saved answer. The provider receives its
`baseModelId`, which can be shared by multiple registrations. Clients
must not infer a registration from the requested or provider model.

The chat store carries this ID from the current stream into its temporary
answer until history supplies the persisted ID. The UI indexes display
names by registration in the user's routable catalog. Renames update
labels without changing history. Missing or inaccessible registrations
use a neutral assistant label. Rendering history requires no per-message
model requests.

## Conversation lifetime

Within a signed-in browser session each conversation owns its stream, tool
approvals, wait timer, provisional artifacts and Canvas selection. Navigation
changes the visible conversation. It leaves the original request subscribed.
Stop targets the current turn. Removal and session reset dispose of owned
resources. Revision checks discard late callbacks. Idle views are evicted
in access order above 24 entries, preserving active work. A page reload
recovers persisted history and does not reattach to a live stream.

For managed turns, the open Canvas supplies an artifact handle and, when
known, its version. After authorizing the conversation, the server resolves
the selection on the active branch and rejects stale versions. A bounded
excerpt enters conversation history as an untrusted source attached to the current
question. It is excluded from prior assistant examples. Server-only provenance gives this selection priority for skill
disclosure without granting instruction privileges. A model output limit
terminates the attempt without committing partial work.

### Activity and read receipts

A conversation's response phase controls generation and history synchronization.
The terminal stream event ends cancellation and progress immediately. The
composer waits for persisted message IDs before admitting a new turn. If
synchronization fails, retrying the history load does not run the model.
Tool decisions match the current request, approval ID and tool call ID.
An unconfirmed decision stays pending.

Sidebar rows derive one indicator from the conversation and the latest read
revision. Pending approval takes precedence over work, then an unseen error,
then a saved reply. Collapsed groups use the highest priority of their loaded
descendants. Stream deltas do not update thread summaries.

Migration V89 initializes existing threads as read. Each owner-scoped thread
stores one marker for the latest committed assistant reply on its active
branch, including artifact-only replies. A newer reply supersedes it.
Changing branches clears a marker outside the new path. Revisiting an old
response does not create another marker. Canvas listings and version reads
exclude truncated anchors, while new revisions use the next version across
all branches to avoid identifier collisions.

The client observes the committed answer or its artifact card in the focused,
visible conversation after scroll restoration. It posts an empty JSON object to
`POST /api/threads/{threadId}/read/{answerId}`. Acknowledgement matches the
tenant, owner, thread and current answer under the thread lock. It does not
change sorting timestamps. Stale and duplicate acknowledgements return the
current state. Thread summaries and the response include `unreadAnswerId`
and `readRevision`. Owner-targeted `thread.read_state` events use the same
monotonic revision, with an empty ID for a cleared marker. Older snapshots
and events cannot overwrite newer receipts. This is a latest-answer marker,
not a count of unseen messages. Errors and live work remain session-local.

## Personal memory retrieval

The memory policy resolves the module, automatic injection, tool exposure and
conversation extraction settings independently. Turning off extraction stops
tool writes. It leaves eligible reads intact. Suspended configuration denies
automatic operations and new data while preserving access to existing facts.
An explicit module shutdown disables management as well.

Recall reads active global facts and, where applicable, facts in the current
project. Project grants are resolved per operation and checked again before
dispatch. The current query and a bounded preceding user topic supply
separate lexical signals. Only the current turn supplies candidates. Earlier words can break lexical ties.
Neither signal changes knowledge search. Empty turns skip recency fallback.

Candidate selection uses scoped term frequency, technical punctuation and
coverage. Empty scopes skip encoding. The active database's embedding
column type determines the physical search path. Exact similarity scans
compatible versions. Both paths apply the same admission policy before
reciprocal rank fusion. Manual preferences are versioned facts. Only the
owner can opt in. Existing and imported records start unpinned. When
automatic injection is enabled, project preferences precede global ones,
then most recent updates and stable IDs. Whole preferences use the shared
token budget first, without consuming automatic search depth. The page
bound follows the token envelope and caps at 100. Ordinary matches may
fill remaining space. Explicit tool search has a separate five-hit limit.
They are defaults subordinate to the current request, never system rules.

A positive administrator floor admits compatible semantic matches at or
above that similarity in both modes. At zero, automatic recall uses lexical
evidence alone. Deliberate search can use relative semantic rank to reinforce
matches. An unsupported lead reveals neither content nor a mutation reference.
A positive cosine alone cannot establish relevance, even for one fact.
A distinct clue can corroborate one semantic leader on a fresh authorized
search. That excerpt grants no lookup or mutation capability. The query
encoder reports its own outcome independently of lexical results. Caller
cancellation propagates. Evaluate a floor on representative pairs for the deployed encoder.
Only current search text goes to the memory encoder. The optional lookup
has a separate deadline (`nyravio.memory.query-timeout`, default `5s`).

An optional owner-provided singleValueKey on manual facts identifies
mutually exclusive values. A scoped batch query checks competing values
even outside the ranked shortlist, including during revalidation. An
unranked winner suppresses a loser without entering the prompt. Project
scope, user corrections and recency take precedence. Unresolved ties are omitted.
Unkeyed claims remain independent. Selection respects top K and a budget
for whole facts. A text relation must resolve to a unique dispatched
version. Search references also require current authorization and version.

The index executor uses two workers, 64 queued tasks and up to 32 identifiers
per task. It inherits tenant context. Post-commit writes and up to five repairs
per lookup share admission and in-flight deduplication. An overloaded or
offline encoder leaves lexical retrieval available. Workers verify live rows
before encoding, then recheck active state, version and encoder under the
publication lock. Configure a distinct encoder space revision for changes
that reuse the same model name and dimensionality.

Storage quotas govern additions. Lowering one does not delete data or
truncate export. Export materializes the entire authorized active set.
Import remains bounded to 1,000 entries per request. Split larger exports
into batches retaining the format version and tenant.

V91 records repair attempts so failed rows rotate behind untried work.
Progress requires subsequent retrieval and available worker capacity.
V92 adds nullable single-value keys. Existing facts remain unkeyed.

## Web client deployment

The server snapshots the boot document with its CSP at startup. Deploy
the complete client before restarting the backend. Retain old immutable
chunks while older tabs are active. HTML responses must bypass caches.
An empty provider response has its own error and does not create a saved
assistant answer.

### Completion failure boundaries

Streaming errors retain the existing envelope and terminal marker. When
available, the code distinguishes invalid input, stale or invalid history,
incomplete tool exchanges, context limits and transport failures.
The artifact parser rejects an otherwise successful stop inside an open
artifact before the persistence accumulator can commit a partial turn.
The first-output and idle watchdogs remain separate from tool authority.
Local stream socket timeouts use the same progress state as the watchdog,
so the error category is independent of which deadline fires first.

Tool failure and denial set the optional `tool_result.failed` flag on SSE
and use the existing `error` finish reason on the tool message. The result
remains paired with its call. Its text need not encode the execution status.
Earlier records retain their existing interpretation.

## Managed turn cancellation

Authenticated clients can send `Prefer: settle-turn` with
`POST /api/chat/turns/{requestId}/cancel` for a canonical request UUID.
A 204 confirms cancellation, including a request that has yet to enter
admission. A 200 with `{"status":"completed"}` means the reply was committed.
On 409 or transport failure, keep the turn pending and check the same UUID
again. Refresh history after confirmation. Cancellation cannot undo external
tool effects. Clients without the preference retain the original contract.

Migration V97 permits inactive failed turn records without a thread. These
records reserve the request ID when cancellation wins the race with creation
of the first chat. They contain no prompt or attachment data. Deploy the
backend before switching clients to the new cancellation preference.

### Keeping an interrupted answer

For eligible managed text streams, the server issues receipts for the
accumulated text. The client can submit `threadId`, `text` and `receipt` to
`POST /api/chat/turns/{requestId}/partial`. The server authenticates the
prefix and checks ownership and the current history before appending an
incomplete reply. A successful repeat returns 204 without adding a second
message. A conflict returns 409. This path neither dispatches a model nor
commits tool exchanges, reasoning or executable artifacts.

### Concurrent administrative edits

Read the opaque `version` returned by `GET /api/admin/config/{key}`.
Send it as `expectedVersion` in the JSON body of PUT or as a query
parameter on DELETE and POST to the key's `/reset` endpoint. Use the
literal `absent` only when expecting no saved override. Each write creates
a new revision, even if the timestamp or value repeats. Overrides have
independent revisions. Missing and malformed expectations return HTTP 400.
A stale expectation returns 409. Review the saved settings, preserve local
edits, and explicitly reconcile before resubmitting. Never automatically
retry with the latest version. The change and audit event share a transaction.

For conflicting drafts, including personalization templates, choose
**Review saved settings** to compare the saved snapshot with your edits.
Edit the draft and confirm **Save draft against reviewed version**.
A change after the review causes a new conflict. The ordinary Save button
continues to use the original revision.
