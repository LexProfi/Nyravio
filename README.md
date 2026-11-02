<div align="center">

# Nyravio

**A workspace for AI work. Not just another chat window.**

[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![CI](https://github.com/LexProfi/Nyravio/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/LexProfi/Nyravio/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-21-orange.svg)](https://openjdk.org/projects/jdk/21/)
[![Spring Boot](https://img.shields.io/badge/Spring_Boot-4.1-6DB33F.svg?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Svelte](https://img.shields.io/badge/Svelte-5-FF3E00.svg?logo=svelte&logoColor=white)](https://svelte.dev)
[![TypeScript](https://img.shields.io/badge/TypeScript-5-3178C6.svg?logo=typescript&logoColor=white)](https://www.typescriptlang.org)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1.svg?logo=postgresql&logoColor=white)](https://www.postgresql.org)
[![Docker](https://img.shields.io/badge/Docker-Ready-2496ED.svg?logo=docker&logoColor=white)](https://www.docker.com)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen.svg)](CONTRIBUTING.md)

Nyravio is an open-source, self-hostable AI workspace that brings models, conversations, projects, knowledge, and tools into one coherent environment.

Built for people who want to work with AI on their own terms — choosing their models, managing their context, and running the workspace on infrastructure they control.

Developed by **[EvaCortex Lab](https://evacortex.ai)**.

</div>

## Beyond the conversation

AI work rarely ends with a single prompt.

Conversations become projects. Documents become context. Tools turn responses into actions. Knowledge needs to remain accessible beyond the session in which it was introduced.

Yet these pieces are often scattered across providers, applications, and disconnected workflows.

**Nyravio is built to bring them together.**

The goal is not to put every AI feature behind one interface. It is to create a workspace where different capabilities can work together without sacrificing clarity, control, or freedom of choice.

## What Nyravio provides

**Choose your models.**

Work with multiple hosted and local model providers through a unified experience. Switch between OpenAI, Anthropic, Google, and Ollama-compatible providers — or use them all at once. Model choice is a configuration decision, not a commitment to an entire ecosystem.

**Keep context connected.**

Organize conversations into projects. Shape responses with custom instructions, personal memory, and a budget-aware context engine. Maintain continuity across sessions with persistent memory that follows you, not the thread.

**Bring knowledge into the workflow.**

Upload documents and let the RAG pipeline turn them into searchable, context-aware knowledge. Automatic chunking, embedding, and vector search bring relevant information into your conversations at the right time. Bind shared collections to projects so teams work from the same knowledge base.

**Search across everything.**

Find conversations with hybrid keyword-and-semantic search. Run semantic queries within individual knowledge collections. Enrich responses with live web search results when the model needs current information.

**Connect tools, retain control.**

Extend the workspace with MCP-compatible tool servers. Manage personal tool integrations with trust levels and approval flows. Keep execution permissions explicit rather than hidden behind automation.

**Automate the routine.**

Background tasks handle the busy work — generating conversation titles, suggesting follow-up questions, selecting emoji reactions, offering autocomplete continuations, and crafting image generation prompts. Each task is configurable and uses whichever model you choose.

**Make it yours.**

Run Nyravio on your own infrastructure. Configure providers, identities, access policies, and integrations according to your environment. An admin panel gives operators control over every configurable surface.

## Designed to stay independent

Nyravio is built around a simple principle: **the workspace should not depend on one model, one service, or one way of working.**

Its foundations emphasize:

- **Provider choice** — hosted and local models through replaceable adapters.
- **Context with structure** — conversations, projects, instructions, memory, and knowledge as connected parts of the workspace.
- **Controlled extensibility** — tools and external capabilities with defined interfaces, trust levels, and permissions.
- **Operational ownership** — self-hosting, per-tenant configuration, and full administrative control.
- **A coherent experience** — responsive interaction without exposing unnecessary infrastructure complexity.

Nyravio is intended to remain useful on its own. Specialized services and commercial integrations are optional, not prerequisites.

## Architecture

Nyravio combines a **Java 21 / Spring Boot** backend with a **TypeScript / Svelte 5 / SvelteKit** frontend, using **PostgreSQL** for persistence.

**Backend highlights:**

- Multi-provider LLM abstraction with streaming (SSE), tool execution loops, and structured output support
- Budget-aware context engine with pressure-mode compression and telemetry
- RAG pipeline: document ingestion, chunking (3 strategies), embedding, vector search (pgvector + JVector embedded mode), cross-scope collection binding
- Hybrid conversational search with keyword pipeline, RRF fusion, and snippet generation
- Web search integration via configurable provider adapters
- Image generation with provider abstraction and tool-loop integration
- Personal memory with keyword-scored retrieval and project scoping
- MCP 2025-03-26 Streamable HTTP client for external tool servers
- Trust-gated tool approval with session and persistent trust levels
- Fine-grained permission model with role defaults, group grants, and SpEL enforcement
- JWT authentication, MFA/TOTP, federated identity (OIDC + SAML), API keys
- Realtime event channel (SSE) with tenant-partitioned connections and replay
- Multi-tenant architecture with operator-scoped admin configuration

**Frontend highlights:**

- Streaming chat with markdown rendering, tool call display, context usage indicator, and knowledge sources bar
- Model picker with capability filtering, search, and favorites
- Project workspaces with scoped conversations, membership, collections, and cross-scope knowledge binding
- Knowledge base management: collection CRUD, file upload with drag-and-drop, ingestion status polling, semantic search, document preview, and chunk visualization
- Web search integration with per-chat toggle and admin configuration
- Image generation with inline thumbnail display and prompt auto-enhancement
- Autocomplete ghost-text suggestions and follow-up suggestion chips
- Hybrid conversational search with dedicated search modal
- File upload with drag-and-drop, paste, progress tracking, and inline image preview
- Command palette with fuzzy search, navigation, and keyboard shortcuts
- Personal memory management with project scoping
- Admin panel: federation, user management, model registry, tool servers, background tasks, web search, image generation, and knowledge base configuration
- Accessible, responsive design with light/dark themes and reduced motion support

## Get started

Nyravio provides a Docker-based local deployment with PostgreSQL.

**Requirements:** Docker with Compose v2 and credentials for a supported AI model provider.

```bash
git clone https://github.com/LexProfi/Nyravio.git
cd nyravio

cp .env.example .env
```

Configure the required secrets in `.env`, including `NYRAVIO_SIGNING_SECRET` and `POSTGRES_PASSWORD`, then start the workspace:

```bash
docker compose up -d --build
```

Open **http://localhost:8080** to access Nyravio and complete the initial setup.

For configuration details, refer to [.env.example](.env.example) and the deployment configuration in [compose.yaml](compose.yaml).

## Project status

**Early developer preview.**

Nyravio is under active development. The current implementation includes multi-provider conversations with streaming, project workspaces with scoped knowledge and membership, document-backed RAG with semantic search, cross-scope collection binding, hybrid conversational search, web search enrichment, image generation, autocomplete suggestions, MCP tool integrations with approval flows, personal memory, file handling, authentication with MFA and SSO, fine-grained permissions, and a comprehensive admin panel.

Some capabilities and deployment modes are still evolving. APIs and configuration may change before the first stable release.

Nyravio has not yet completed a formal production security assessment.

See [CHANGELOG.md](CHANGELOG.md) for development progress.

## Contributing

Nyravio is developed in the open and welcomes thoughtful contributions, bug reports, documentation improvements, and integration proposals.

Read [CONTRIBUTING.md](CONTRIBUTING.md) to get involved. For security-related issues, follow [SECURITY.md](SECURITY.md).

## License

Nyravio is released under the **[Apache License, Version 2.0](LICENSE)**.

See [NOTICE](NOTICE) for attribution, [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for third-party licensing information, and [TRADEMARKS.md](TRADEMARKS.md) for brand usage.

---

**Nyravio** — An open-source project by **[EvaCortex Lab](https://evacortex.ai)**.
