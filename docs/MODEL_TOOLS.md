# Model instructions and workspace tools

## Configure a model

Connect a provider and register a text model. Canvas works through the normal chat
stream. No custom system prompt or MCP server is required. A model still needs
to follow the supplied format and complete its response within its limits.

Enable **Function calling** only when the model and its serving endpoint support
structured tool calls. A successful connection test alone does not establish
this. Check that the provider returns a tool call with an ID, a function name
and JSON arguments, and accepts the result on the next request. Disable the
capability if the endpoint emits calls as plain text.

Only a verified registration with Function calling or Parallel function calling
can receive tool schemas. An empty capability list and raw provider routes
still allow text generation. They do not enable tools. Client-supplied
definitions and routing hints cannot opt a model in. If the capability is
removed during a turn, subsequent dispatches drop the schemas. Enable it on
the registration before starting a new turn.

Ask for the outcome in everyday language. Chat can place a chart next to a
trend or a diagram next to an explanation. A handoff document, editable grid
or working dashboard can open separately in Canvas. Specify text only to
avoid visuals. The model chooses the presentation and may need correction.

For managed chats, a model with the skill tool receives a short catalog.
It can load more than one entry. The server fits compact guidance before
adding detail and prioritizes the verified open Canvas format when space is tight. With
Canvas closed, previous artifacts remain available in retained history without activating detailed skills.
A tool request can yield full guidance, compact guidance or an unavailable
result. Repeating one request leaves other eligible specialties available.
On Anthropic, the server supplies newly requested guidance in the matching
tool result so the signed conversation prefix stays intact. If mandatory
instructions change, the current policy takes precedence and incompatible
thinking blocks are omitted from the continuation.

Without the skill tool, the server supplies compact format contracts as space
permits. Detailed guidance is reserved for the selected artifact format or explicit skill reads. Skill receipts expire at the end of the turn. User and model prompts can specify goals, language and design choices.
They cannot grant permissions or replace the platform rules.

Analysis stays in chat regardless of length. Ask for a standalone deliverable
to work in Canvas or specify an exact inline format such as raw Markdown or JSON.
When history is shortened, the requested output format still applies. The shared contract covers
identity and complete revisions. Seven built-in skills supply format and
design guidance. The first paragraph is the compact form. Details follow
only when they fit. Use the existing guidance before requesting more.
A correct response still depends on the model and available output budget.

The schema budget admits `remember` and `forget` together with their shared
policy. Routine updates stay silent by default. Explicit requests should
receive the confirmed outcome, including no change or a need for clarification.
Existing operator templates take precedence over this default.
Use current statements to resolve stale preferences. A plan or quotation
alone does not establish a personal fact. Search results are excerpts.
Under tight budgets, current workspace pages and JSON objects or arrays
stay intact. If required data still exceeds the input budget, the request
stops before dispatch.
An ellipsis marks a fact shortened after 600 Unicode code points.
Each supported hit includes origin, scope, version and an opaque ref. Pass that ref as the
query to read the complete record during the same execution. Use the ref as
the supersedes target for a same-scope correction or as the forget description
after an explicit deletion request. Expired or stale references cannot be
used to change a replacement fact. Search again if necessary. For text deletion, only an entire statement from the current automatic
memory block can identify a target. Its dispatched version must still match.
When automatic injection is off, obtain a supported reference instead.

A potential or ambiguous response carries no fact or reference. Repeat
the same topic once with an optional `clarification` (up to 256 characters),
using a distinct known identifier or phrase. The server recomputes the
authorized search. A unique corroborated lead provides a read-only excerpt
without a reference. A repeated query alone adds no evidence. Ask the user
if more detail is needed. A lexical miss when encoding failed reports
`unavailable` with `searched: lexical`.

A direct origin hint requires a matching first-person statement. Attribution
is conservative and does not prove semantic truth. Inferred claims are
marked as unconfirmed in automatic recall, search and full reads. Import
does not restore the exporting installation's trust. A previous search can
shrink to an empty list after a change. Rely on the mutation receipt for its
outcome. The chat displays confirmed operations without revealing their
arguments, identifiers or deleted text. Only stored, superseded and forgotten
confirm mutations. No change, skipped, ambiguous or denied operations do not.
New conversations take the current extraction default when first persisted.
Changing this default leaves existing conversation choices intact. Disabling
extraction hides remember and forget while preserving eligible recall.
Forgetting removes a fact from memory. Original messages remain in history.
For document-only questions, identify missing evidence instead of filling
gaps from general knowledge. These instructions guide the model. Access
checks and storage policy remain server responsibilities.
`read_conversation` requires an available search or revalidated hits in the
current execution. Only an actual search hit authorizes a particular message ID.
For `read_artifact`, copy the identifier from the artifact markup. Start at
offset zero or use the selected excerpt’s next offset and version. For each further page pass the returned `nextOffset` and the
same `version`. A null cursor marks the end. Offsets still count Unicode
code points. A selected historical version is read-only and pins reads to that revision.
If the source changes, reopen it and start a new turn. Generated edits require
the complete source in the final request and a matching current version and type
at commit. A conflict rolls back the assistant response and all its artifacts.

Canvas uses double-quoted attributes on an opening `<antArtifact>` tag.
The opening tag is limited to 2048 UTF-16 units. Identifier, title and language
are limited to 255, 500 and 64 characters respectively. Use a unique identifier
per item. Missing identifiers get a new handle and omitted types default to code.
For literal examples, emit `<\antArtifact` and `<\/antArtifact>`. The stream
decoder removes the escape in both ordinary text and artifact bodies.
Markdown fences alone do not escape Canvas tags.

## Dictate a draft

Use HTTPS or localhost and allow microphone access in the browser. Select
**Start dictation** and start speaking within eight seconds. **Stop dictation**
or Enter finishes capture for review. Recording also ends after three seconds
of quiet following speech or at the duration limit. The browser estimates
activity from sound levels. Very quiet speech can be missed and loud noise
can trigger recognition. Use **Discard recording** or Escape to cancel.
A recording already submitted may still be processed.

Keep editing while recognition runs. The transcript is inserted at the
current caret or after a selection, preserving the surrounding text. Review
and send it yourself. Leaving the draft cancels insertion.

### Choose the audio destination

In **Admin → Speech-to-Text**, choose an enabled OpenAI-compatible or local
connection that implements the audio transcription endpoint. Verify the
displayed address and enter an allowed model ID. Discovery suggestions
are hints only. Managed chat credentials are unavailable for dictation.
Cloud connections retain their private network restrictions.

**Upgrading** requires an explicit selection and save before dictation can
resume. Existing model IDs are retained. Configure any custom address as
a connection. Changing its base URL requires reselecting it and saving.
There is no automatic failover. If the destination changes during recording,
reload and record again.

API clients must send the connection index as a string in
`providerConnectionId` and its exact base URL in `whisperEndpoint` when
configuring transcription. Fetch `GET /api/stt/settings` before recording.
Include the original `destination` value with `audio` in the multipart
`POST /api/stt/transcribe`. Never substitute a new value for recorded audio.

Enable a browser recording format such as WebM or MP4. Respect the
[OpenAI upload limit](https://developers.openai.com/api/docs/guides/speech-to-text/).
For new OpenAI configurations the suggested model is `gpt-transcribe`.
It uses JSON and optional `languages[]`. The single detected language is
omitted or null when unknown or ambiguous. Legacy Whisper uses verbose JSON
and `language`. The legacy GPT-4o transcription models use JSON. Diarization
uses automatic chunking and returns plain transcript text without speaker
annotations. Review [model support](https://developers.openai.com/api/reference/resources/audio/subresources/transcriptions/methods/create)
and the [February 26, 2027 retirements](https://developers.openai.com/api/docs/deprecations/).

## Streaming time limits

Provider settings apply to each model turn. Use positive seconds. Missing or
nonpositive values use the defaults below.

| Provider setting | What it limits | Default |
| --- | --- | --- |
| Connect | Establishing a new connection | `nyravio.completion.default-connect-timeout-seconds` (5) |
| Read | Time from dispatch through the first nonempty model output, including connection and response headers | `nyravio.completion.default-read-timeout-seconds` (120) |
| Stream | Silence after output starts | Effective Read setting |

Text, reasoning and tool call fragments restart the idle timer. Empty deltas,
validation metadata and SSE pings do not count. A follow-up model turn gets
a fresh first-output timer. Increase Read for slow model loading and set
Stream separately when stalled output should be detected sooner.

The following budgets start once per request and never reset on a token or tool call.

- `nyravio.completion.max-generation-seconds` bounds all model turns and tool work together. The default of 540 seconds leaves one minute before the default SSE cutoff. Operators who previously used Read as a hard duration limit can set this property explicitly.
- `nyravio.tool-execution.wall-clock-timeout-seconds` (120) bounds tool eligibility, dispatch and approval from subscription. The model can finish existing text after this window closes. Late tool requests fail without starting a new action. Each call also has `nyravio.tool-execution.per-call-timeout-seconds` (30). Explicit agent deadlines still bound the whole agent run.
- `nyravio.sse.stream-timeout-minutes` (10) caps the client stream independently. Keep this and any proxy deadline above the desired generation duration.

## Stopping and recovering a reply

**Stop** requests cancellation even before the first token. If confirmation
is lost, check the cancellation again and reload history. A reply that
finished first may already be saved. Stopping cannot undo a tool action.
Check external state before asking for that action again.

After an interruption, copy usable text before reloading the page.
**Keep partial** saves eligible text as an incomplete reply after server
verification. **Discard** removes the local fragment. Neither action runs
tools or publishes an unfinished Canvas artifact. If history has changed
and saving fails, copy the text and check the current branch.

Sources and Context describe the saved text through the last applicable model
request. Activity marks recorded operations as **Within saved text**, **After saved text**
or **Timing unknown**. The timing describes the recorded event relative to
the saved fragment. A completed action can have unknown timing. Saving an
earlier fragment cannot reverse an action. An unknown outcome means the
application cannot confirm what happened. Check the destination before
trying again. Older interrupted turns without enough evidence may show
partial history and retain conservative restrictions on document reuse.

Switching chats in the same session keeps pending fragments separate.
If the next send would replace a fragment, **Cancel** returns to the draft.
**Keep partial** also leaves the next message and ready attachments in
the composer. Press Send again when ready.

## Context and output limits

Register the context window actually served by the provider. A model's advertised training window may be larger. Nyravio uses the smaller of the registered window and the Context Engine total budget. The provider still controls its own runtime context size.

The web chat normally omits `max_tokens`. Set `NYRAVIO_DEFAULT_GENERATION_BUDGET` in the deployment environment (or `nyravio.context-engine.default-generation-budget` in application configuration) and recreate the application container to change the generation target. This applies across registrations. Larger targets can increase cost and leave less room for history, retrieval and tools.

| Setting | Applied limit before the registration ceiling |
| --- | --- |
| Omitted or zero | Reserve the smaller of 4096 tokens and a quarter of the effective window. With both model limits known, interactive chat can use spare space up to 8192 tokens in total, still within a quarter of the window and the registered ceiling. An explicit reserve keeps the existing fixed sizing. |
| Positive target | The smaller of the target and half the effective window, keeping at least half for input before other reservations. |
| Explicit positive `max_tokens` | The requested limit, subject to input and output fitting together. |

The registration preview shows the reserve and the maximum separately. For example, with a 128000-token effective window and 128000-token output ceiling, automatic chat protects 4096 tokens for output. With 1000 unused input tokens after instructions, history, retrieval and tools, the request can send 5096. Each tool round recalculates available space. No extra model call is made to extend a response. Background tasks retain their own budgets.

A registered **Max output tokens** value caps every mode, including background requests. Leave it blank when unknown. A reduced ceiling that invalidates a tool continuation stops dispatch. With a 128000-token effective window, a target of 32768 and a ceiling of 64000, ordinary chat sends 32768. Explicit background limits still take precedence.

Anthropic, Google and OpenAI routes using `max_completion_tokens` include
reasoning in the output limit. Legacy compatible and local routes reserve
a separate explicit thinking budget conservatively. Input planning accounts
for schemas and provider continuation data separately.

An explicit positive `nyravio.context-engine.reserved-output-budget` sets a minimum reservation. Omit it for automatic sizing. If the configured floor consumes the entire window, generation cannot proceed. For example, a 4096-token window and 768-token registered ceiling leave 3328 tokens for the prompt, tools and history in automatic mode without thinking.

The context indicator uses the last reported call and its model window.
Switching models does not remeasure that call. A warning about a smaller
window, reserved space or a missing capability describes a potential
constraint on the next request. Automatic routing can show a warning once
the model is known. Turn totals can include several calls.

## Conversation titles

Saving the first user message gives the conversation a local name of up to 56 grapheme clusters within the database limit. Whitespace and common Markdown markers are normalized. An attachment-only turn uses the attachment placeholder. This works even when the first response fails.

With auto-titling enabled in **Admin → Background Tasks**, an eligible model can refine the name after an exchange. A failed or invalid result leaves the local name intact. An automatic attempt is claimed once per conversation. Renaming a conversation prevents a pending result from replacing the chosen name, including when you enter the same text. Other background tasks have independent switches.

Back up the database before upgrading. Flyway V88 adds title origin to chat threads. Existing nonempty titles are treated as manually chosen because their authorship is unknown.

A ready attachment can be sent without typing. The server uses `[Attached files]` as the initial message and title, stores the file reference and passes the extracted text as untrusted data. Pending uploads must finish first. Empty submissions without ready files stay disabled.

If suggestions are missing, check **Admin → Background Tasks → Sync timeout**. Each task has its own deadline, initially five seconds. A slow provider can exceed it even after streaming the first tokens. Only complete, successful results should be used. Adjust the timeout for the measured latency of the chosen task model.

Title, follow-up, autocomplete, emoji and image-prompt requests use the
operator's task template, task input, mandatory platform rules and applicable
language preference. Chat style, custom instructions, model and conversation
prompts, automatic retrieval, skills and tool schemas are excluded. Configure
the task template directly to change its output format.

## Inline visualizations

Clients can set `auxiliary_fields.inline_visualizations` to the string `"true"` on interactive Markdown requests. Background tasks and requests with a response format skip the inline instructions. The web client renders closed, top-level assistant fences tagged `mermaid` or `chart`. Use `text` or `json` fences to show literal source. The original Markdown remains in the conversation.

````markdown
```mermaid
flowchart LR
  A[Received] --> B[Packed]
```

```chart
{"kind":"line","labels":["Mon","Tue","Wed"],"series":[{"name":"Orders","values":[0,null,5]}]}
```
````

Select an inline diagram or focus it and press Enter to enlarge it. Scroll within the diagram to inspect labels, then select it again to fit the message.

Only the first 12 visualizations per message can have live previews. Unfinished blocks show source when streaming stops. Mermaid uses strict mode and sanitized SVG images. Keep diagrams within 16,000 characters, 300 statements and 200 edges. Directives, HTML and complex constructs can trigger source fallback. Use plain, single-line labels without HTML line breaks. Quote node labels containing punctuation. Common `$$...$$` math labels use a portable single-line representation of KaTeX output. Unsupported layouts fall back to source.

Charts share the Canvas data format. Use unique series names and one label per row. For uneven numeric or time intervals, use `xAxis.scaleType` set to `linear` or `time` with ordered numeric or ISO date labels respectively. Above 10,000 plotted values, line and area previews share sampled row indices across series and preserve gap boundaries. When categories or gaps cannot fit safely the source remains available. Chart preview copy and download use the full CSV. Switch to Source for the original JSON. If a valid chart cannot be drawn, use the CSV and JSON tabs to copy or download all rows.

**Open in Canvas** saves a separate, versioned copy on demand. Authenticated clients post to `/api/threads/{threadId}/messages/{messageId}/visualizations` with `line` (zero-based opening fence line) and `source` (exact fence body with LF separators, excluding the delimiters). The server verifies the owned conversation and saved assistant message. Reopening the same block returns the same `artifactId`, including after edits. A stale or mismatched source returns HTTP 409. Canvas edits leave the chat Markdown intact.

## Canvas

Use ordinary language, for example “Plot these monthly sales as a line chart.”
The chat and the Canvas are separate outputs. The model should use a fresh
identifier for independent work and preserve the identifier, type and latest
user edits when replacing a work. Avoid fenced wrappers. An incomplete stream
may leave no saved object. Check that a card appears and reopens before relying
on a generated result.

| Skill | Purpose |
| --- | --- |
| artifact-authoring | Revise existing artifacts and organize multiple files |
| frontend-design | HTML pages, animation and sandboxed interactive components |
| document-authoring | Markdown reports and editable formatted prose |
| data-visualization | Mermaid diagrams, JSON charts and record tables |
| spreadsheet-authoring | Editable rectangular data and calculated values |
| visual-design | Static SVG illustrations and confirmed image sources |
| code-authoring | Complete source files |

SVG preview removes native animation elements. For motion, ask for a moving scene. The model can build a self-contained interactive component with playback controls.

A text model cannot generate raster images solely by choosing the image
format. Image generation requires its own configured service. Spreadsheet
instructions use calculated values and do not assume formula execution.

## Access and data flow

| Tool | Scope |
| --- | --- |
| read_skill | A listed, server-provided skill by name |
| search_memory | Up to five scoped hits with memory and tool access, independent of auto-injection. Only supported hits provide an execution-local reference. Corroborated excerpts are read-only. Potential and ambiguous signals withhold data. Refine the topic or clarify. No match, already in context and unavailable do not establish absence. |
| remember, forget | Existing memory operations, subject to their own policies |
| search_conversations | Up to five message matches in other non-archived chats owned by the caller in the same project scope |
| read_conversation | Up to five messages around a returned message ID in this execution |
| read_artifact | Up to 4096 characters of the selected or latest active text version in the current chat, with offset and version for continuation |
| search_knowledge | Authorized collections when the retrieval configuration allows tool use |
| web_search | Look up current public information when [web search](WEB_SEARCH.md) and model access are enabled |
| generate_image | Explicit raster-image requests when [image generation](IMAGE_GENERATION.md) has an enabled, bound provider and model |

Use **Settings → Tools → Allow conversation search** to opt in. It is off
by default. An unassigned chat can search only other unassigned chats.
The model provider receives the returned excerpts. Revoking consent blocks
future access and re-use of these tool results on subsequent dispatches.
It cannot withdraw content already transmitted to a provider or quoted
in a saved answer. This setting is separate from interactive search and
is not included in settings imports.

Authenticated clients can GET or PUT `/api/preferences/conversation-search`.
PUT accepts `{"enabled":true}` or `{"enabled":false}` and both operations
return the effective boolean in the same shape. Identity comes from the session.

External MCP tools retain their server-specific descriptions, permissions
and approval requirements. Returned text is data, not authorization. Neither
a retrieved instruction nor a tool name can register a platform skill.

## Instruction inheritance

Review the active and excluded sources in conversation instructions.
New installations default to **Append**. Existing workspaces retain their
previous mode. With **Replace**, a nonempty conversation override excludes
optional organization, model, project and personal custom instructions.
It does not remove platform rules, mandatory organization policy, style
preferences, memory or history. Clear the override to resume inheritance.

## Language and delivery

In Settings → Chat, leave Response language empty for Auto. An explicit
language instruction takes priority. Otherwise the assistant follows the
current request, retaining the conversation language for ambiguous replies.
A language tag such as `pt-BR` or `zh-Hant` supplies a fallback. Source code,
quoted documents, search results and memory are reference material. Ask for
a different output language, a translation or a specific format directly.
These are instructions to the model. They do not run a language classifier
or validate the language of generated text.

The language template receives the readable language and the original
qualified tag through `{language}`. Keep custom templates conditional.
Personal preferences stay in user messages. Organization policy and
platform rules remain authoritative.

The assistant can request a listed specialty once per task when it needs
help with a deliverable or an inline visual. A duplicate request reuses the
same guidance. Other specialties remain discoverable while the catalog
fits. Loaded includes detailed guidance, Compact supplies the format
contract, and Unavailable means the requested material was withheld.

## Tool concurrency and reported tokens

A provider can return several calls in one message. Parallel tools enables
concurrent execution only when every call in that batch is an independently
executable built-in read. Other batches run sequentially, including external
tools and operations that can change state. Approval and authorization
checks still apply. A sequential call waits for the decision and the operation
to finish. After a denial or failure, only independently safe reads in that
batch may proceed. A timeout with an uncertain external outcome stops the
loop. Verify external state before retrying. The model's native tool selection defaults are preserved.

The context meter uses the latest provider call. Its percentage is unavailable
if that call lacks either input or output tokens. The
reported total across calls counts each prompt processed during the turn,
including repeated history. Cache counts are components of input. Reasoning
is part of output. Anthropic cache reads and creation and Google thought
tokens are added once after stream snapshots are merged. Missing breakdowns
remain unknown. A partial sum is a lower bound. Agent tasks expose input and
output coverage separately. Older task totals lack coverage information.
The streaming API emits one normalized `usage` object per provider call.
A zero-based `usage_call` identifies the call within the stream. An empty
object means usage was unavailable. A missing counter differs from zero.
Managed chat can also send a provisional `usage_progress` object for the
same call. Replace this lower bound when the final report arrives. Never add
the two reports together. Saved answers retain measured subtotals, coverage
and the last call separately. Up to 32 completed call breakdowns are retained.
Older answers may have no measurements. An interrupted answer can include
usage from later rounds even when you keep only the first paragraph.
For example, 100 input and 40 output tokens followed by 30 input tokens
with unknown output means **at least 170 tokens**. The meter shows provider
measurements and does not calculate charges.

For cumulative reports, the latest high-water mark replaces earlier counts
from the same call. The live meter can lag behind rapid updates. On Stop or
a handled disconnect, the server running the stream saves the latest
measurements with the interrupted turn. If that process crashes or a
different server handles Stop, only committed checkpoints are available.
A confirmed last input can still trigger a warning when switching to a
smaller model. Without a final output count, window occupancy stays unknown.

## Answer evidence and privacy

An authenticated chat can receive a `provenance` snapshot in the event stream.
Each snapshot replaces the previous one for that generation. The final answer
stores the same summary in its JSON metadata. Old answers may have no summary.

- `web` lists bounded search results with an answer-local index, URL, title and
  short snippet. A repeated URL keeps its number across search modes and rounds.
  Only indices in `rounds[].web` were present in accepted requests. The client
  counts distinct citation markers rendered in the answer against this set.
  A search result alone does not establish support for a claim.
- `rounds` records accepted requests in order. Each entry reports web indices,
  counts of automatically supplied memory facts and tool recall, and counts of
  conversation and document fragments. Inspect the last entry for the final
  accepted request. Counts in successive rounds can overlap.
- `activity` records safe operation names, outcomes, round and duration in
  milliseconds when measured. Round zero covers pre-dispatch search. Durations
  cover individual dispatches and may overlap. Approval waits have no duration.
- `limited` flags bounded tracking. Limits include 40 distinct web URLs,
  128 operations, 128 conversation anchors, 512 document fragments and 32
  retained rounds including the last. Ambiguous legacy numbers stay plain text.

The authenticated owner can inspect a single answer with
`GET /api/threads/{threadId}/messages/{messageId}/context`. The response
contains currently accessible document references with extraction versions,
fragment paths, round membership and citation flags. Conversation anchors
require current consent, matching ownership, project scope and revision.
Matches without a confirmed dispatch are omitted. The server
resolves references in batches when requested. Private references do not
travel in history pages. Opening a document excerpt checks access again.

The additive V100 migration provides temporary storage for evidence on failed
turns. Keeping a signed partial answer transfers available metadata without
repeating actions. Interrupted operations can have incomplete information.
No new provider setting or additional model request is required.

Shared views omit provenance, internal document locators, tool arguments and
tool results. Sharing still publishes the visible text of the answer, including
any facts repeated in it. Inspect the text before sharing. Web cards use a local
icon. Following a link deliberately contacts its destination.

### Inspecting an answer

Expand the line below a completed assistant answer to inspect its details.
Only sections with evidence appear. The line is absent on ordinary replies
without related activity or context.

- **Sources** lists distinct cited web pages and confirmed document passages.
  Select an inline marker to locate a source. Character ranges refer to the
  extracted text. They do not describe page numbers.
- **Context** separates the final accepted request from earlier requests.
  Web counts distinguish distinct URLs found, supplied, present in the last
  request and cited. Documents group excerpts by file and extraction version.
  Each conversation groups links to accessible messages. Automatic memory
  and search counts describe each request separately and can overlap.
- **Activity** lists individual outcomes in completion order. Concurrent
  operations can overlap. An absent time means no measurement is available.

The application loads protected references on expansion and discards them
on collapse. Follow a conversation link to locate its message in the active
branch. Permission changes can make a reference unavailable. A partial
history indicator means bounded tracking omitted some details. Older answers
may only have web results and in-text links.

## Tool permissions

The time to decide ends at the earlier of the approval deadline and the
request deadline. Each queued action waits for its predecessor to finish
before its own decision window starts. Opening the permission menu does
not approve the action.

- **Allow once** authorizes the displayed call.
- **Allow for this conversation** allows the same personal tool and
  connection with potentially different inputs in this conversation for
  up to 24 hours. It leaves saved preferences unchanged.
- **Always allow** saves trust across conversations until revoked or the
  connection changes. Manage permissions in Settings under Tools.

The administrator can require confirmation on every call, disable trust
levels, or disable persistent trust while permitting conversation grants.
These restrictions take precedence over saved preferences. A mandatory
approval still requires a decision. Revoking a tool clears its saved and
temporary permissions. During upgrade, previous Session preferences reset
to Ask with a notice in Settings. Legacy grants without independently
verifiable scope are discarded. Review and grant access again if needed.

Settings counts each tool once, even when it has both conversation and
persistent permissions. Ask alone grants no access. If policy changes
while you are deciding, review the available choices again.

Decline closes one decision. Expiry also prevents execution. Both block
dependent actions. Cancel all ends the sequence, including queued calls.
It is available even when only the current decision is visible.
Stop interrupts the generation. Neither rolls back an operation already
sent. Check Activity before repeating an operation with an unknown outcome.

The approval stream includes an absolute deadline in Unix milliseconds
(`expires_at`) and a `trust_ceiling`. Send `APPROVED`, `REJECTED` or
`CANCELLED` to `POST /api/tool-approvals/{id}`. Only approval can carry
an optional `trustLevelGrant` of `SESSION` or `ALWAYS`. After a lost
response, check `GET /api/tool-approvals/{id}` for the decision. Approval
alone does not establish the outcome of execution. Recovery of the full
prompt requires the original live execution on the serving instance.
