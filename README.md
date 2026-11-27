<div align="center">

# Nyravio

### An open-source workspace for AI.

**Models, conversations, projects, knowledge, and tools — connected in one self-hosted workspace.**

Nyravio brings everything around your AI work into one place. Choose your models, organize your projects, work with your own knowledge, and connect the tools you need — on infrastructure you control.

[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![CI](https://github.com/LexProfi/Nyravio/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/LexProfi/Nyravio/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-21-orange.svg)](https://openjdk.org/projects/jdk/21/)
[![Spring Boot](https://img.shields.io/badge/Spring_Boot-4.1-6DB33F.svg?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Svelte](https://img.shields.io/badge/Svelte-5-FF3E00.svg?logo=svelte&logoColor=white)](https://svelte.dev/)
[![TypeScript](https://img.shields.io/badge/TypeScript-6-3178C6.svg?logo=typescript&logoColor=white)](https://www.typescriptlang.org/)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1.svg?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Docker](https://img.shields.io/badge/Docker-Ready-2496ED.svg?logo=docker&logoColor=white)](https://www.docker.com/)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen.svg)](https://github.com/LexProfi/Nyravio/blob/main/CONTRIBUTING.md)

**[Website](https://nyravio.com/) · [Get started](#get-started) · [Explore features](#what-you-can-do) · [Architecture](#architecture) · [Contribute](#contributing)**

</div>

---

## AI work deserves a workspace

AI work doesn't end with a response. Conversations grow into projects. Documents become knowledge. Tools connect ideas to actions. The context behind that work matters just as much as the model producing the next answer.

**Nyravio brings it all together.** A connected environment where you can move between conversations, projects, knowledge, and tools without rebuilding your workflow around every new model or service.

From personal work to shared team projects, Nyravio gives AI a place in your everyday workflow — organized, extensible, and entirely yours to run.

## What you can do

### Choose your models

Connect supported hosted and local AI providers, including OpenAI-compatible APIs, Anthropic, Google, and Ollama. Manage your model catalog, capabilities, and preferences in one place, with the freedom to change providers as your needs evolve.

### Give your work structure

Keep conversations organized with projects and folders. Reuse prompts, define custom instructions, and bring together the people and resources involved in a project. Your workspace stays coherent as individual conversations become ongoing work.

### Turn documents into usable knowledge

Upload files, build knowledge collections, and retrieve relevant information through document ingestion, embeddings, and vector search. Connect collections to projects, search within your knowledge, and bring supporting sources into conversations. Hybrid search also helps you find information across previous chats.

### Keep context connected

Nyravio combines conversation history, personal memory, project instructions, and relevant knowledge in a budget-aware context engine. Context is assembled for the selected model so useful information can carry forward without requiring you to manage every detail manually.

### Connect tools with control

Extend Nyravio with MCP-compatible tool servers. Discover available tools, manage personal integrations, and set trust and approval preferences for tool execution. Connect AI to external capabilities while keeping permissions visible and configurable.

### Make the workspace your own

Work with streaming responses, file attachments, conversation search, a prompt library, keyboard shortcuts, and a command palette. Enable web search, image generation, and background AI features where useful. Choose light or dark themes and adapt the interface to the way you work.

## Built for individuals and teams

Nyravio combines a straightforward user experience with the controls needed to operate a shared workspace.

- **Projects and shared knowledge** — organize related conversations, participants, and document collections.
- **Identity and access** — manage users, groups, permissions, API keys, MFA, and supported OIDC/SAML sign-in.
- **Centralized administration** — configure models, providers, tools, knowledge settings, and workspace behavior.
- **Operational visibility** — health checks, metrics, structured logging, and administration tools.

## Open by design

**Nyravio is open-source software, not a service you have to rent.**

Run it on your own infrastructure. Inspect the code, adapt the application, build integrations, and deploy it for yourself or your organization under the terms of the Apache License 2.0.

The workspace is independent of proprietary EvaCortex services. You choose which model providers and integrations to connect, and how the application is operated in your environment.

## Architecture

Nyravio uses established technologies and separates the workspace from model-specific and tool-specific integrations.

```text
Svelte 5 / SvelteKit / TypeScript
                  │
                  ▼
       Java 21 / Spring Boot
         ├── Identity & permissions
         ├── Conversations & projects
         ├── Context engine & memory
         ├── Document ingestion & retrieval
         ├── Model-provider adapters
         ├── MCP tools & approval flows
         └── Administration & observability
                  │
                  ▼
   PostgreSQL 16 + pgvector
        Local file storage
```

The backend provides model routing, SSE streaming, retrieval, context assembly, and tool orchestration. The frontend brings those capabilities into a unified, responsive workspace.

Read more in [Architecture](docs/ARCHITECTURE.md) and [Repository layout](docs/REPOSITORY_LAYOUT.md).

## Get started

**Requirements:** Docker Engine with Compose v2 and access to a supported model provider or local model server.

### Quick Start

```bash
git clone https://github.com/LexProfi/Nyravio.git
cd Nyravio
./setup.sh                    # generates .env with secure secrets
docker compose up -d --build  # starts Nyravio, PostgreSQL and Tika
```

Open **http://localhost:8080** and complete the setup wizard to create your administrator account. If the wizard asks for a setup token, copy the `NYRAVIO_SETUP_TOKEN` value from your `.env` file. After setup, add a model provider in **Settings > Providers**.

To stop: `docker compose down`. Data is preserved in Docker volumes (`pgdata`, `uploads`).

> **Keep your `.env` file safe.** It contains the encryption keys for stored credentials. Losing it means re-entering all provider API keys and MCP credentials. The `.env` file is excluded from Git.

### Manual setup

If you prefer to configure secrets manually instead of using `setup.sh`:

```bash
cp .env.example .env
# Fill in NYRAVIO_SIGNING_SECRET, NYRAVIO_ADMIN_ENCRYPTION_KEY,
# POSTGRES_PASSWORD, and NYRAVIO_SETUP_TOKEN with:
openssl rand -base64 48   # for NYRAVIO_SIGNING_SECRET
openssl rand -base64 32   # for NYRAVIO_ADMIN_ENCRYPTION_KEY
openssl rand -base64 24   # for POSTGRES_PASSWORD and NYRAVIO_SETUP_TOKEN
```

For a local-only installation, bind the port to localhost in `compose.yaml`:

```yaml
ports:
  - "127.0.0.1:${NYRAVIO_PORT:-8080}:8080"
```

### Configuration

See [.env.example](.env.example) for all available options. Knowledge retrieval requires a configured embedding provider; optional tool and search capabilities use the integrations you enable.

## Contributing

Bug fixes, performance improvements, integrations, accessibility improvements, tests, and documentation are welcome.

See [CONTRIBUTING.md](CONTRIBUTING.md) for our development workflow and contribution guidelines. Contributors accept the [Contributor License Agreement](CLA.md) through an automated pull request check.

See [ROADMAP.md](ROADMAP.md) for the project's development direction.

For responsible vulnerability reporting, see [SECURITY.md](SECURITY.md).

## License

Nyravio is licensed under the **[Apache License, Version 2.0](LICENSE)**.

See [NOTICE](NOTICE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for copyright and third-party attribution, and [TRADEMARKS.md](TRADEMARKS.md) for guidelines on the use of the Nyravio brand.

---

<div align="center">

**Nyravio** · Open-source AI workspace by **[EvaCortex Lab](https://evacortex.ai)**

</div>
