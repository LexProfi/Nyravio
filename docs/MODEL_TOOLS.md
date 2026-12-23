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

For managed chats, a model with the skill tool receives a short catalog.
It can load more than one entry. The server fits compact guidance before
adding detail and prioritizes the latest artifact format when space is tight.
A tool request can yield full guidance, compact guidance or an unavailable
result. Repeated or unavailable requests disable further skill reads for that turn.
Without that capability, including when
unknown or filtered, the server includes instructions directly as space
permits. User and model prompts can specify goals, language and design choices.
They cannot grant permissions or replace the platform rules.

## Conversation titles

Saving the first user message gives the conversation a local name of up to 56 grapheme clusters within the database limit. Whitespace and common Markdown markers are normalized. An attachment-only turn uses the attachment placeholder. This works even when the first response fails.

With auto-titling enabled in **Admin → Background Tasks**, an eligible model can refine the name after an exchange. A failed or invalid result leaves the local name intact. An automatic attempt is claimed once per conversation. Renaming a conversation prevents a pending result from replacing the chosen name, including when you enter the same text. Other background tasks have independent switches.

Back up the database before upgrading. Flyway V88 adds title origin to chat threads. Existing nonempty titles are treated as manually chosen because their authorship is unknown.

## Canvas

Use ordinary language, for example “Plot these monthly sales as a line chart.”
The chat and the Canvas are separate outputs. The model should use a fresh
identifier for independent work and preserve the identifier, type and latest
user edits when replacing a work. Avoid fenced wrappers. An incomplete stream
may leave no saved object. Check that a card appears and reopens before relying
on a generated result.

| Skill | Purpose |
| --- | --- |
| artifact-authoring | Decide between chat and Canvas, create and revise complete objects |
| frontend-design | Standalone HTML pages and sandboxed interactive components |
| document-authoring | Markdown reports and editable formatted prose |
| data-visualization | Mermaid diagrams, JSON charts and record tables |
| spreadsheet-authoring | Editable rectangular data and calculated values |
| visual-design | SVG and confirmed image sources |
| code-authoring | Complete source files |

A text model cannot generate raster images solely by choosing the image
format. Image generation requires its own configured service. Spreadsheet
instructions use calculated values and do not assume formula execution.

## Access and data flow

| Tool | Scope |
| --- | --- |
| read_skill | A listed, server-provided skill by name |
| search_memory | Up to five relevant active personal facts under the automatic recall policy |
| remember, forget | Existing memory operations, subject to their own policies |
| search_conversations | Up to five message matches in other non-archived chats owned by the caller in the same project scope |
| read_conversation | Up to five messages around a returned message ID in this execution |
| read_artifact | Up to 4096 characters of the latest active text version in the current chat, with offset and version for continuation |
| search_knowledge | Authorized collections when the retrieval configuration allows tool use |
| web_search | Current external information when web search and tool mode are enabled |
| generate_image | Explicit raster-image requests when image generation is enabled |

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
