# Changelog

All notable user-visible changes to Nyravio will be documented here.

The format follows [Keep a Changelog](https://keepachangelog.com/), and versions follow [Semantic Versioning](https://semver.org/).

The [0.0.1-alpha technical changelog](docs/CHANGELOG-0.0.1-alpha-technical.md) preserves the detailed change history.

## [Unreleased]

### Settings

- Keep search, tabs and content aligned across personal and administrator settings. Preferences use side-by-side descriptions and controls on wide screens and stack on narrow screens.
- Select preferences inline and toggle chat, notification and conversation search settings by clicking anywhere on the labeled row.

### Administration

- Jump directly to an admin section, scan aligned directory rows and expand long descriptions. Personalization templates now share one expandable editor that retains drafts when switching preferences.
- Compact row actions and responsive directories keep user and group details accessible on narrow screens. Connection selectors follow provider edits without losing configuration drafts.
- Review conflicting sharing settings before applying changes and confirm public link revocation. Select federation roles, image sizes and transcription formats from supported choices.
- Keep diagnostics scoped to the checked tool server. Reject stale health updates and prevent saved credentials from following a changed destination. User pagination now has a stable tie-breaker.

### Image generation

- View generated images inline with per-image loading, download retry, keyboard navigation and touch controls. Details and confirmed actions use the selected image. Editing its prompt prepares a draft.
- Preserve valid images from mixed responses and account for potentially billed entries. Distinguish removed images in authorized history with migration V108. Deleting another user’s image now returns the same response as a missing image.

- Select a connection and image model explicitly. Existing installations must review their image settings before generating again.
- Use current GPT Image parameters, validate PNG and JPEG results, and preserve rolling quotas across concurrent requests and file deletion. Image previews now show progress until decoded.


### Web search

- Preserve separate citations for different snippets from the same page. Results skipped for space no longer exhaust later searches.
- Administrators can test a saved connection before granting models access. SearXNG checks explain both possible access restrictions and the JSON format requirement on HTTP 403.

### Security

- [Web search](docs/WEB_SEARCH.md) now uses model-generated queries only. Switching providers clears the previous credential. Review existing references and explicitly allow model searches when upgrading from pre-search alone.

- [Unavailable project memories](docs/PROJECTS.md#personal-memory) now expose one count. Confirm the group to forget it. Changes to its records or permissions require a fresh review. Upgrade clients using the previous list endpoint.

- Administrative settings require an explicit revision for every save, reset and deletion. Administrators can compare conflicting edits and explicitly save against the reviewed revision. Saving a reviewed draft preserves the current voice prompt, inactive download timeout and hidden SearXNG URL. Upgrade API clients together with the server.
- Conversation permissions for personal tools now expire independently of saved trust. Legacy conversation preferences reset to Ask. Settings counts each tool with permissions once and distinguishes temporary and persistent access. Approval prompts show the server deadline, and Cancel all stops the remaining sequence. See [tool permissions](docs/MODEL_TOOLS.md#tool-permissions).

- Recheck recorded document dependencies in conversation history and Canvas before sending context to a model. Collection owners can withdraw permissions while a project is archived. Users can find archived projects, review pending deletions as administrators and forget their own inaccessible project memories.

- [Project permissions](docs/PROJECTS.md) now check current membership for private conversations and bound sources. Personal collections require separate consent for project use. Owners request permanent deletion for administrator confirmation. Upgrade the server and client together.

- Owners review public snapshot changes before confirming them. Concurrent changes require a new review. Replacing a link keeps its original deadline. Public reads check the original material and page revision. Withdrawal audit events can recover after temporary audit storage failures.

- Initial publication now requires a server-verified preview and explicit confirmation. Public pages use a snapshot revision independent of the capture time. Upgrade the client and server together.
- Public links now share a fixed snapshot with a seven-day default lifetime. Owners can update the snapshot, extend access, replace a link or revoke it. Upgrading invalidates all previous public links. See [public sharing](docs/SHARING.md) before deploying.

- Shared chat responses omit private document locators and empty intermediate tool messages. Opening a web source panel no longer requests third-party icons.

### Added

- Expand a completed answer to inspect its citations, supplied context and action outcomes. Document excerpts and conversation links are checked against current access. Mixed web search outcomes are reported separately.

- Answers can retain search evidence, memory counts and operation outcomes. Owners can inspect which document excerpts and conversation messages were supplied in each accepted model request.
- Web results use consistent citation numbers across searches and distinguish cited sources from returned results. Search failures are reported separately from empty searches.
- Streaming answers show one timed activity line. Approvals, failures, citations, memory updates and generated images remain available without routine tool cards. Inline charts and diagrams share the Canvas animation until the preview is ready.
- Chat now includes short inline chart and diagram examples and uses a compact Canvas format guide when skill discovery is unavailable. During hard compression, edits without discovery or an active skill keep the selected format and skip optional design details.
- Local model registrations can request streaming token counts from compatible servers. The option defaults to off.
- When a diagram preview fails, Canvas keeps the source available for copying and offers a repair prompt and access to earlier versions when available.

- Name provider connections, browse available models and preview the input budget before registration. [Connect Ollama](docs/OLLAMA.md) explains local setup.
- Administrators can provision local accounts, search for group members, review configuration history and reassign dependent registrations.
- Context telemetry distinguishes registrations sharing the same upstream model.

- Choose among five editable model profiles, inspect inherited conversation instructions and review built-in background prompts. Response language preferences preserve regional and script variants.
- Seven built-in Skills supply compact authoring guidance and load more detail on demand. Models can combine specialties during a turn.
- Configure generation budgets independently of model ceilings and context reserves. Review protocol-specific request options and restore recommended defaults.
- Request JSON objects or JSON Schema through the completion API with explicit opt-in for text fallback.
- Use operator-managed model credentials and rotate mounted keys between requests. [Check provider or model metadata](docs/INSTALL.md#checking-provider-metadata) without starting generation.
- Pin personal or project preferences, control automatic recall independently of deliberate memory search and opt into conversation search.
- See running work, approval requests, unread replies and unseen errors in the sidebar. Stop pending requests, reconcile cancellation and explicitly keep eligible interrupted replies.
- Inspect the last call's context window separately from turn totals. Model changes can warn about reduced capacity or unavailable capabilities.
- Preview diagrams and charts inline, inspect their source and open them in Canvas. Export complete chart data as CSV or JSON even when a valid dataset exceeds preview limits.
- Edit Canvas content as new versions, compare revisions on wide or narrow screens and inspect historical versions. Thread owners can append a revision with `POST /api/artifacts/{artifactId}/versions`.

### Changed

- Chat asks for one action at a time. External actions show the connection and affected data. Simple inputs appear as labeled values, including lists. Details preserves the original arguments and opens automatically for complex or ambiguous inputs. Each decision defaults to a single use. For personal connections, choosing conversation access also saves a preference to ask once per conversation.

- Automatic chat output can use spare context for longer answers on models with known limits. Registration previews distinguish reserved space from the maximum response. Spreadsheet guidance clarifies assumptions and rounding.

- Model capabilities determine request roles, token fields, sampling restrictions and tool support. Native continuations preserve Gemini signed parts and function IDs and Anthropic thinking blocks within a turn.
- Mandatory organization policy is refreshed for model dispatches. New installations append conversation instructions by default. Upgrades preserve existing inheritance and custom prompts.
- The assistant follows the current request language by default and distinguishes the language of a deliverable from the conversation. Personal preferences remain subordinate to current instructions.
- Independent reads can run concurrently on eligible models. Sequential tools wait for approval and completion. Failed or denied calls retain their status in history.
- Token reports distinguish missing counters from zero, show partial sums as lower bounds and account for separately reported reasoning and cache usage.
- Memory retrieval combines scoped text and semantic evidence, filters weak matches and checks competing preferences. PostgreSQL with pgvector limits candidates before loading full facts.
- Memory management identifies imported and unknown sources, checks revisions on deletion and validates import versions. See the [upgrade notes](docs/INSTALL.md#database-changes) before updating an installation.
- Background requests use the initiating user's access and separate task formats. New chats receive a local title with the first saved message.
- Model and permission forms reflect registry changes. Administrators can restore deleted models. Retired connection identifiers cannot silently bind existing models to another provider.

### Fixed

- Dictation inserts text at the caret and cancels pending capture or transcription without editing a later draft. Transcription requests use the configured model’s response and language fields. [Choose and save an explicit audio destination](docs/MODEL_TOOLS.md#choose-the-audio-destination) after upgrading. Recordings cannot follow a changed destination. API clients must include the original settings destination with each upload.
- Keep the latest cumulative token counts on Stop or a handled disconnect. Model switching checks a confirmed previous input even when the output count is incomplete.
- Saved partial responses distinguish unknown action timing from unknown outcomes. The context meter restores known token counts across calls after reload and marks incomplete totals as lower bounds.

- Canvas keeps the generation animation visible until the sandbox confirms that a page or interactive preview is ready. Interrupted HTML can be inspected as source without running it. Rejected diagrams and charts show their source only on request.

- Markdown export handles conversation titles that become shorter or empty during filename sanitization.

- Keeping an interrupted answer now limits its sources and context to the saved text. Activity identifies later results and preserves recorded operations when their stream events were interrupted. Memory actions that made no change no longer claim a successful edit.

- Keeping an interrupted answer retains verified document citations through reload. Web markers become interactive when the answer panel is available. Compact summaries and outcome-aware action labels distinguish attempted changes from confirmed ones.

- Render Markdown saved as a Canvas page with its original structure and export it as Markdown. Use each revision's metadata, keep ambiguous source readable and block scripts in static page previews. Source downloads of JSON grids retain JSON instead of a CSV suffix.

- Preserve spreadsheet cell types, record fields and original row order when editing filtered or sorted rows. Prevent partial grids from overwriting the full dataset.
- Give models the selected Canvas version's escaped title and language with its source, and distinguish revision requests from explanations and separate alternatives.

- Chat guidance helps models choose inline explanations and reusable deliverables. Strict JSON requests no longer include general Canvas suggestions.
- Anthropic context exhaustion is reported separately from output truncation.

- Anthropic tool continuations can load Skills without invalidating signed thinking blocks. Provider errors use safe categories and distinguish rejected requests from temporary failures.
- Chat keeps dollar amounts readable alongside formulas. Charts show named series even for a single series, and unsupported diagram markup falls back to source with guidance.
- Memory cards distinguish AI-generated summaries from confirmation by the user.

- Changing the organization default model requires an administrator with model write permission. Concurrent changes keep a single default without changing personal preferences.
- Administrative forms preserve inactive voice and federation settings when other fields change.
- Delegated model writers cannot edit, unlock, delete or restore administrator-locked registrations.
- New model registrations require an explicit context choice. Switching models refreshes suggested names and clears previously detected limits while retaining manual edits.
- Model browsing preserves valid catalogue entries and reports incomplete running context information. Settings retain unsaved edits when another form saves successfully.

- Hide unavailable SAML settings, keep existing federation protocols read-only and explain when shared tool credentials require operator setup.

- Protect unsaved administrative edits, reject invalid numeric settings and preserve saved overrides when a reset is unsupported.

- Connection tests reject incompatible metadata and distinguish authentication failures, restricted discovery and unavailable models. Late results cannot confirm edited settings.
- Repeated Skill requests leave other specialties available. Rebuilding context avoids duplicate instructions and keeps temporary references out of later turns.
- Context budgeting respects small windows and avoids counting reasoning twice. Invalid tool schemas, provider refusals, empty replies, output limits and timeouts have distinct handling.
- Stop aborts silent upstream requests. Lost acknowledgements can be reconciled without repeating tool actions. Cancelling a transition or keeping a partial reply preserves the next draft and ready attachments.
- Chat creation waits for the first send. Drafts, uploads, live replies, reading position and Canvas edits stay with their conversation. Ready attachments can start a chat without text.
- Response navigation follows persisted branches across edits, regeneration and reloads. Earlier artifact cards open their matching versions. Interrupted or stale replacements cannot overwrite a newer revision.
- Shortened previews retain the full source for editing and download. Failed saves keep unsaved edits available. Narrow panels wrap controls and wide tables scroll locally.
- Mermaid handles multilingual labels, ampersands and math in isolated previews. Chart sampling aligns series and retains missing values. Math fonts load locally.
- The image viewer traps keyboard focus and restores it on close. Narrow screens retain access to setup, administration, notifications and message actions.
- Project membership changes handle concurrent requests. Archived projects reject new chats. Shared collections, file processing status and verified citation links follow current access and data.
- Realtime connections release resources on navigation and avoid secondary error responses after disconnects. Health checks no longer rely on stale offline responses.
- Setup, profile updates, password reset delivery and session cookies respect transaction outcomes. Sign-in works with blocked local storage. Concurrent first SSO sign-ins reuse one account.

### Security

- Managed secrets require an operator binding matching the tenant, registration, protocol, destination and authentication method. Missing sources fail closed.
- Invalid safety settings suspend model access to personal memory while preserving owner management. Model deletion requires current scoped evidence. Recall rechecks access before dispatch.
- Generated images are restricted to their owner. Publicly shared reactions omit private user details.
- Password reset tokens are single-use and superseded links expire. Account reactivation preserves credential invalidation. OIDC discovery, key and token responses are size-limited.


## [0.0.1-alpha]

### Models change. Your work remains.

We’re introducing the first public release of Nyravio — an open-source AI workspace that brings language models, personal memory, knowledge, tools, and the results of your work together on infrastructure you control.

AI is evolving rapidly. New models emerge, providers change, and agents become increasingly capable. With every interaction, the value of what we build grows — accumulated knowledge, working context, decisions, and the results of our work.

We’re building Nyravio to preserve that continuity as technology evolves.

Freedom of choice is a fundamental principle of Nyravio, extending from language models and knowledge sources to the infrastructure and technologies behind the platform itself. An open architecture and a mature technology ecosystem give you the flexibility to deploy, integrate, and extend Nyravio according to your own needs.

Choose the right models for your tasks, connect your knowledge and tools, preserve context, and continue working in one unified workspace.

[Website](https://nyravio.com/) · [Documentation](https://github.com/LexProfi/Nyravio#documentation) · [Roadmap](https://github.com/LexProfi/Nyravio/blob/v0.0.1-alpha/ROADMAP.md)

### What's included in this release

#### Context and personal memory

Nyravio helps you retain useful information across conversations and draw on accumulated knowledge in future interactions.

The built-in Context Engine assembles context, manages the available context window of each model, and brings together information from multiple sources according to the task at hand.

- Persistent personal memory.
- Project-scoped memory.
- Semantic retrieval of relevant memories.
- Viewing, editing, and deleting stored facts.
- Adaptive context management and conversation history compression.
- Personalized instructions and model behavior settings.

#### Local and cloud models

Work with different language models through a unified interface, switch between them, and choose the capabilities best suited to each task.

| Provider | Supported models and integrations |
| --- | --- |
| OpenAI | GPT family |
| Anthropic | Claude family |
| Google | Gemini family |
| Ollama | Locally hosted language models |
| OpenAI-compatible | Self-hosted and third-party model servers |

Nyravio supports streaming responses, model parameter configuration, tool calling, and centralized management of provider connections.

#### Documents and knowledge bases

Turn your documents into a source of knowledge that you can draw on when working with AI.

The built-in retrieval system combines lexical and semantic search, ranks relevant material, and provides models with selected passages while preserving their connection to the original sources.

- Document upload, processing, and indexing.
- Personal, shared, and project-scoped knowledge bases.
- Hybrid search and result ranking.
- Automatic context enrichment with retrieved information.
- Document citations with direct access to the corresponding passages.
- Access controls for documents and retrieval results.

#### Artifact Canvas — from responses to results

Create, explore, and edit the results of your work with AI in a dedicated interactive workspace alongside your conversation.

- Source code with syntax highlighting and editing.
- Formatted documents with a visual editor.
- Tables with sorting, filtering, editing, and export.
- Charts and diagrams.
- Vector graphics and images.
- Interactive components with sandboxed previews.
- Multi-file artifacts with file tree navigation.

#### Tools and task execution

Extend the capabilities of language models by connecting your own services and external tools through the Model Context Protocol (MCP).

Nyravio supports multi-step task execution, coordinates sequences of tool calls, and returns their results to the model so it can continue working toward the goal.

- Personal and centrally managed MCP servers.
- Automatic discovery of available tools.
- Configurable trust levels.
- User approval for tool execution.
- Execution time and tool call limits.
- Operation logs and persistent execution results.

#### Projects and collaboration

Bring conversations, documents, knowledge, and the results of your work together around specific tasks and projects.

Projects help you maintain shared working context, organize related materials, and manage access for collaborators.

- Projects and folders.
- Conversation history search.
- Message editing and conversation branching.
- Shared access to resources.
- Membership and permission management.

#### Administration and access control

Built-in administration capabilities provide centralized control over the workspace, connected services, and access to resources.

- Role-based access control and group permissions.
- Multi-factor authentication (TOTP).
- Single sign-on through OpenID Connect and SAML 2.0.
- Active session and API key management.
- Centralized management of models, providers, and integrations.
- Tenant isolation through separate databases.
- Event auditing, system metrics, and health monitoring.

### Technology foundation

The freedom of choice at the heart of Nyravio extends to the platform itself.

In designing the architecture, we placed particular emphasis on long-term maintainability, operational predictability, the availability of engineering expertise, and the ability to integrate with existing systems.

These principles shaped our choice of technology stack.

| Component | Technology |
| --- | --- |
| Backend | Java 21, Spring Boot |
| Frontend | Svelte 5, SvelteKit, TypeScript |
| Data storage | PostgreSQL 16 |
| Vector search | pgvector |
| Document processing | Apache Tika |
| Deployment | Docker, Docker Compose |
| License | Apache License 2.0 |

Java and Spring Boot bring the maturity of the JVM ecosystem, together with established tooling for development, integration, monitoring, and operations. For organizations already working with these technologies, Nyravio fits naturally into their existing engineering environment.

PostgreSQL and pgvector bring application data and vector search together within a single technology ecosystem, reducing the number of separate infrastructure components required for deployment.

Svelte and TypeScript provide the foundation for a modern, interactive user experience while allowing the frontend to evolve independently.

Open source and the Apache License 2.0 give developers and organizations the freedom to explore the architecture, adapt the platform to their workflows, build integrations, and shape its future development.

[Explore the architecture →](https://github.com/LexProfi/Nyravio/blob/v0.0.1-alpha/docs/ARCHITECTURE.md)

### Self-hosting

Deploy Nyravio on your own infrastructure, connect local models, or use external providers according to your performance, privacy, and cost requirements.

You decide where your data is stored, which models process your requests, and which external services are available to your users.

### Quick start

You'll need Docker Engine 24 or later, Docker Compose v2, and access to a local or cloud-based model provider.

```bash
git clone --branch v0.0.1-alpha https://github.com/LexProfi/Nyravio.git
cd Nyravio

bash setup.sh

docker compose build db tika

NYRAVIO_IMAGE=ghcr.io/lexprofi/nyravio:0.0.1-alpha \
docker compose up -d --no-build
```

Open localhost:8080, create your administrator account, and connect your first model.

[Installation and operations guide →](https://github.com/LexProfi/Nyravio/blob/v0.0.1-alpha/docs/INSTALL.md)

### Release artifacts

Alongside the source code, this release includes materials that allow you to inspect the provenance, composition, and integrity of the distributed software.

- Versioned Nyravio container image.
- Software Bills of Materials (SBOMs).
- Release manifest and artifact checksums.
- Container image layer inventory.
- Vulnerability scan reports and deployment assessment.
- Licensing information and corresponding source materials.

### Looking ahead

We envision Nyravio as a long-term open-source project at the intersection of artificial intelligence, knowledge management, and workflow automation.

A central focus of our development is improving how AI systems draw on accumulated experience, maintain continuity across interactions, and make more effective use of available knowledge and tools.

Our priorities include:

- Advancing long-term memory and context management.
- Improving retrieval accuracy and the effective use of knowledge.
- Expanding autonomous multi-step task execution.
- Protecting sensitive information when interacting with models and external services.
- Growing the ecosystem of tools and integrations.
- Improving performance and computational efficiency.

Real-world use and community feedback will guide our development priorities.

[Explore the roadmap →](https://github.com/LexProfi/Nyravio/blob/v0.0.1-alpha/ROADMAP.md)

### Get involved

Nyravio is being built as an open platform for individuals, teams, and organizations.

We welcome developers, researchers, systems integrators, and users who want to help shape the project.

If you work with Java, Spring, PostgreSQL, Svelte, or AI technologies, Nyravio offers an opportunity to apply your expertise to context management, long-term memory, intelligent retrieval, and agent orchestration.

We also welcome collaboration with teams and organizations interested in deploying Nyravio and building their own solutions on top of the platform.

Try Nyravio with your own workflows, share your experience, suggest improvements, or contribute to its development.

Thank you to everyone who helped make the first public release of Nyravio possible.

[Contributors](https://github.com/LexProfi/Nyravio/graphs/contributors) · [Contributing guide](https://github.com/LexProfi/Nyravio/blob/v0.0.1-alpha/CONTRIBUTING.md) · [Feedback](https://github.com/LexProfi/Nyravio/issues)

If you share our vision for Nyravio, consider giving the project a star on GitHub. ⭐

Nyravio — Models change. Your work remains.

[nyravio.com](https://nyravio.com/)
