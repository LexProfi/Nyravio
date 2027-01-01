<div align="center">

[![Nyravio — Models change. Your work remains.](docs/images/nyravio.png)](https://nyravio.com/)

### An open-source workspace for AI.

Nyravio brings AI models, conversations, projects, knowledge, memory, tools, and the results of your work together in one workspace.

Work with cloud and local models, use your own data, connect external tools, and create artifacts — from documents and source code to diagrams and interactive components.

**Open source. Your infrastructure. Freedom to choose your models and tools.**

[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![CI](https://github.com/LexProfi/Nyravio/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/LexProfi/Nyravio/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-21-orange.svg)](https://openjdk.org/projects/jdk/21/)
[![Spring Boot](https://img.shields.io/badge/Spring_Boot-4.1-6DB33F.svg?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Svelte](https://img.shields.io/badge/Svelte-5-FF3E00.svg?logo=svelte&logoColor=white)](https://svelte.dev/)<br/>
[![TypeScript](https://img.shields.io/badge/TypeScript-6-3178C6.svg?logo=typescript&logoColor=white)](https://www.typescriptlang.org/)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1.svg?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Docker](https://img.shields.io/badge/Docker-Ready-2496ED.svg?logo=docker&logoColor=white)](https://www.docker.com/)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen.svg)](https://github.com/LexProfi/Nyravio/blob/main/CONTRIBUTING.md)
[![GitHub stars](https://img.shields.io/github/stars/LexProfi/Nyravio?style=flat&logo=github&color=7357db)](https://github.com/LexProfi/Nyravio/stargazers)

**[Website](https://nyravio.com/) · [Features](#features) · [Quick Start](#quick-start) · [Architecture](#architecture) · [Documentation](#documentation) · [Contributing](#contributing) · [Contributors](#contributors)**

</div>

> [!TIP]
> **Enjoying Nyravio?** Give the project a ⭐ **Star** on [GitHub](https://github.com/LexProfi/Nyravio). To follow new releases, select **Watch → Custom → Releases**.

![A project conversation comparing two reports, with citations and a table of changes by team](docs/images/workspace.png)

## One project, from sources to results

Imagine you’re preparing a quarterly review. Your usage report has the numbers, and a second document explains how the teams changed. Connect both collections to the project and ask:

> Which team grew fastest this quarter? Check both reports.

Check the cited passages against the reports. Switch models in the same conversation to explore an alternative interpretation, then ask for a chart. Open it in **Artifact Canvas** and ask for changes in the conversation.

The project keeps the discussion, instructions, and linked knowledge together. When the next review comes around, you can revisit the original assumptions and update the analysis.

## Features

### 1. Local and cloud models in one workspace

Work with different AI models without switching applications or reorganizing your work.

Nyravio supports connections through:

- **OpenAI and OpenAI-compatible APIs** — a wide range of cloud-hosted and self-hosted models.
- **Anthropic** — Claude models.
- **Google** — the Gemini family of models.
- **Ollama** — local models running on your own infrastructure.

The amount of history included in each request depends on the selected model’s context window and workspace settings.

Manage your model catalog, capabilities, availability, and configuration through a unified interface.

Choose the right model for each task, switch between providers, and keep your work within your own workspace.

**Your workflow should not depend on a single model provider.**

![Model picker with capability filters and model names](docs/images/models.png)

### 2. Context that works for you

The quality of an AI response depends not only on the capabilities of the model, but also on the information it receives.

At the core of Nyravio is its own Context Engine, which assembles request context on the server side.

It brings together conversation history, user instructions and preferences, project information, personal and project-scoped memory, and relevant knowledge.

The system accounts for the model's available context window, allocates context budgets across information sources, and applies history compression mechanisms as conversations grow.

Built-in memory allows you to preserve meaningful information, use it in future conversations, and manage what is remembered.

This lets you focus on the task instead of constantly reconstructing its background.

**Context becomes a manageable part of the system.**

### 3. Turn your documents into knowledge

Upload your own materials and turn them into a searchable knowledge base.

Nyravio supports document content extraction, text chunking, vector embeddings, and semantic search.

Organize your knowledge into collections:

- **Personal** — your own documents and materials.
- **Shared** — information available to workspace members.
- **Project-scoped** — knowledge associated with a specific project.

Connect collections to projects, retrieve relevant passages, and use them when working with AI.

The system respects access boundaries, while the interface allows you to track document processing, inspect extracted content and search results, and view the knowledge collections connected to a conversation.

A separate hybrid search mechanism helps you rediscover information from previous conversations.

**Knowledge becomes more than a collection of files. It becomes part of your workflow.**

### 4. From responses to results — Artifact Canvas

Not everything AI creates should remain a block of text inside a conversation.

Nyravio provides a dedicated Artifact Canvas for working with generated content.

![Chart of weekly active users by team, January through March](docs/images/canvas.png)

Depending on the artifact format, available capabilities include:

- **Code** — syntax highlighting, source inspection, and editing.
- **Documents** — formatted content and visual text editing.
- **Tables** — structured data, cell editing, sorting, filtering, and export.
- **Charts and diagrams** — visual representations of data, processes, and relationships.
- **Vector graphics and images** — viewing visual content.
- **Interactive components** — previews in an isolated browser environment.
- **Multi-file artifacts** — file trees, navigation between components, and file downloads.

Artifacts appear in a dedicated workspace panel without interrupting your conversation with the model. Charts and diagrams can also appear directly in a reply. Open an inline visualization in Canvas to work on it separately.

Work with multiple artifacts, edit their content, reference them in subsequent requests, browse version history, and compare changes.

For standalone prose, use `formatted_document` or editable `rich_document` with Markdown. The `language` attribute describes the technical format, independent of the language of the text. Use `document` for static HTML pages and `interactive_component` for applications. Static page previews block scripts. Application previews run in the isolated sandbox.

Canvas can display and download Markdown saved under the page type, including earlier versions. When the source mixes incompatible formats or lacks clear markup, Canvas shows the source and offers a text download. Downloads preserve the original content. Review HTML before opening it outside the sandbox.

To revise an existing item, open its latest version, save any manual edits, then describe the change in chat. Check the version history after the reply. A code block in chat does not update Canvas.

Double-click a spreadsheet cell to edit it. Press Enter to commit or Escape to cancel, then choose **Save changes** to create a version. Numeric cells accept JSON numbers, such as `-2.75`, and Boolean cells accept `true` or `false`. Other input becomes text. Text identifiers such as `001` stay textual. Untouched cells retain their original types, including null. A partial preview cannot be edited or exported from the grid.

Saving keeps the original matrix or record format and row order. Export uses the visible sort and filter. JSON exports typed records, while CSV contains text and protects against formula interpretation. Prefer JSON when exchanging typed data.

**Conversations help you think. Artifacts help you create.**

### 5. Tools that extend model capabilities

Models can do more than generate text. They can interact with connected tools.

Nyravio supports the [Model Context Protocol (MCP)](https://modelcontextprotocol.io/), allowing external tool servers to become part of your workflow.

Connect personal and administrator-managed MCP servers, discover available operations, and configure how they can be used.

Tool execution controls include:

- Configurable tool trust levels.
- Approval requests before executing operations.
- User-level and administrative restrictions.
- Limits on tool calls and execution time.
- Persistent operation results and audit records.
- Streamable HTTP connections and OAuth 2.1 support for compatible servers.

Additional capabilities include configurable [web search](docs/WEB_SEARCH.md), [image generation](docs/IMAGE_GENERATION.md), and voice features.

**You determine which capabilities a model can access and under what conditions it can use them.**

### 6. From individual requests to multi-step tasks

Some tasks require a sequence of actions: finding information, interacting with tools, analyzing results, and preparing a final deliverable.

Nyravio's Agent Mode allows you to organize this work within a single task.

The model interacts with available tools across multiple steps, while the system displays task status, execution progress, and operation results.

You can monitor progress, approve actions that require permission, and cancel active tasks.

Agent Mode uses the existing tool management, permission, and execution control mechanisms.

### 7. Projects bring people, knowledge, and work together

Organize your work around projects rather than individual conversations.

A project can bring together participants, conversations, instructions, linked knowledge collections, and its own context.

This supports both individual research and development, as well as collaborative work.

Nyravio also includes workspace management capabilities:

- Users, groups, roles, and fine-grained permissions.
- Multi-factor authentication, recovery codes, and trusted devices.
- Active session and API key management.
- Federated authentication through OpenID Connect and SAML 2.0.
- Centralized configuration of models, providers, and integrations.
- Event logs, metrics, and health monitoring.

Your workspace can grow from a personal installation into a managed environment for a team.

### 8. An interface for everyday work

Nyravio focuses not only on what the system can do, but also on how convenient it is to use every day.

The interface includes streaming responses, message editing, response regeneration, conversation branching, file attachments, search, a prompt library, and custom instructions.

Conversations can be organized using nested folders, pinning, and archiving.

Keyboard shortcuts, a command palette, and conversation and project navigation make common actions quickly accessible. Background AI features provide automatic conversation titles, follow-up suggestions, and input autocompletion.

Messages support Markdown formatting, source code rendering, and mathematical expressions.

Display preferences, light and dark themes, accessibility settings, and a responsive interface help you adapt the workspace to your needs.

**A workspace should help you focus on the result, not demand constant attention to the interface itself.**

---

## Who Nyravio is for

**Developers and engineers**

Work with multiple models, preserve technical context, use your own documentation, and connect development tools.

**Researchers and analysts**

Collect knowledge, explore documents, revisit previous findings, and present results as structured materials.

**Teams**

Bring projects, people, knowledge, and AI tools together in a managed workspace with access controls.

**Those who prefer their own infrastructure**

Self-host Nyravio, connect local models, and determine how your workspace interacts with external services.

## Openness by design

Nyravio is distributed as open-source software under the **Apache License 2.0**.

You can inspect the implementation, modify it, create your own integrations, and deploy the system on your infrastructure under the terms of the license.

Nyravio does not require proprietary EvaCortex services for its core functionality.

The application separates the workspace from specific AI providers and integrations. You choose which models to run locally, which external APIs to use, and where to store your workspace data.

Conversations, projects, knowledge, and user files are stored within your deployment infrastructure. When using external models and tools, information necessary to fulfill a request is transmitted to the connected services.

**You own your infrastructure, control your integrations, and retain the freedom to evolve the system.**

---

## Quick Start

You need Docker Engine 24 or later, Docker Compose v2, and access to a supported AI provider or local model server.

The minimum requirements for the Nyravio workspace are 2 CPU cores and 4 GB of RAM. A configuration with 4 CPU cores and 8 GB of RAM is recommended. Running local AI models requires additional resources.

**1. Clone the repository**

```bash
git clone https://github.com/LexProfi/Nyravio.git
cd Nyravio
```

**2. Create the configuration**

```bash
bash setup.sh
```

The script prepares the `.env` file and generates the essential keys and passwords for your installation.

**3. Start Nyravio**

```bash
docker compose up -d --build
```

Docker Compose builds the application and starts PostgreSQL with pgvector and Apache Tika.

**4. Open the application**

Open **[localhost:8080](http://localhost:8080)** in your browser.

Complete the initial setup and create your administrator account.

If prompted for a setup token, use the `NYRAVIO_SETUP_TOKEN` value from your `.env` file.

After signing in, follow the setup wizard or connect a provider under **Settings → Admin → LLM Providers** and register a model in **Model Management**. [Check the connection](docs/INSTALL.md#checking-provider-metadata) before trying a chat request.

You can now create projects, start conversations, and configure your workspace.

### Additional configuration

For semantic document search, configure an embedding provider. For tools, web search, image generation, and other capabilities, configure the corresponding integrations.

Available environment variables are documented in [.env.example](.env.example).

To stop the system:

```bash
docker compose down
```

Application data is preserved in Docker volumes.

> [!IMPORTANT]
> **Keep your `.env` file and original encryption keys with your backups.** They are required to recover previously stored encrypted credentials.

Detailed installation, configuration, upgrade, backup, and recovery instructions are available in the [Installation Guide](docs/INSTALL.md).

## Architecture

Nyravio is built on Java 21 and a modern web stack, with clear separation between the user interface, application logic, data, and external integrations.

| Component | Technologies |
|---|---|
| Backend | Java 21, Spring Boot 4.1, Spring Security |
| Frontend | Svelte 5, SvelteKit 3, TypeScript 6 |
| UI and styling | Tailwind CSS 4 |
| Build tools | Gradle 9, Vite |
| Database | PostgreSQL 16, Flyway |
| Vector search | pgvector |
| Document processing | Apache Tika |
| Streaming | Server-Sent Events (SSE) |
| Models | OpenAI-compatible, Anthropic, Google, Ollama |
| Tools | Model Context Protocol |
| Observability | Spring Boot Actuator, Micrometer, Prometheus |
| Deployment | Docker, Docker Compose |

```mermaid
flowchart TD
    UI["Svelte 5 · SvelteKit"] <-->|REST / SSE| API["Java 21 · Spring Boot"]
    API --> C["Context Engine"]
    C --> R["Memory and retrieval"]
    R <--> DB[("PostgreSQL · pgvector")]
    C --> P["Prompt assembly"]
    P --> L["Model orchestration"]
    L <--> M["Local or cloud model"]
    L --> T["Tool permissions and approval"]
    T <--> S["MCP servers"]
    T -->|Results| P
```

The backend handles authentication, conversation state, context assembly, model request routing, knowledge retrieval, and tool execution.

The frontend provides a unified workspace for interacting with these capabilities.

Additional technical information: [Architecture](docs/ARCHITECTURE.md) · [Repository Layout](docs/REPOSITORY_LAYOUT.md).

## Development

<details>
<summary><strong>Build and test locally</strong> · Java 21, Node.js 22, Docker</summary>

Nyravio is a modular project designed to evolve and be extended.

The source code is organized into two main components:

- `backend/` — API, domain logic, context, knowledge, models, tools, authentication, and server-side tests.
- `frontend/` — user interface, workspaces, settings, artifacts, and frontend tests.

Local backend development requires JDK 21. Frontend development requires Node.js 22.

**Backend verification**

```bash
cd backend
./gradlew build
```

Integration tests with PostgreSQL and pgvector:

```bash
./gradlew postgresIntegrationTest
```

Integration tests require an available Docker daemon.

**Backend coverage and dependency boundaries**

Choose a report from `backend/` with JDK 21. The first command runs the
regular tests and architecture checks without Docker or PostgreSQL.

```bash
./gradlew jacocoTestReport
./gradlew jacocoPostgresIntegrationTestReport
./gradlew clean jacocoCombinedReport
```

The combined task runs both suites and merges JaCoCo execution data against
one set of production classes, including Java migrations. Open
`build/reports/jacoco/jacocoCombinedReport/html/index.html` or read
`build/reports/jacoco/jacocoCombinedReport/jacocoCombinedReport.xml`
for line and branch coverage. CI publishes the `backend-coverage` artifact
after verifying that production bytecode matches across jobs. Coverage
percentages are informational.

`./gradlew test --tests '*ArchitectureTest'` checks resolved Java source
references, including inlined constants. Identity cannot depend on admin
or event, and llm cannot depend on task or toolserver. Code outside HTTP
controllers must avoid dependencies on controllers. The test names the
remaining citation dependencies explicitly. Remove each exception when
its caller migrates and extend the forbidden pairs as boundaries are established.

**Frontend verification**

Start from the repository root.

```bash
cd frontend
npm ci
npm run check
npm run lint
npm run test:unit
npm run build
```

The project uses automated quality and security checks, integration testing, and a controlled release preparation process.

Additional information: [Repository Layout](docs/REPOSITORY_LAYOUT.md) · [Contributing](CONTRIBUTING.md).

</details>

## Development roadmap

We are developing Nyravio as a reliable, extensible, and independent workspace for AI.

Key areas of future development include further improvements to the Context Engine and memory, higher-quality knowledge retrieval, expanded agent capabilities and MCP integrations, and Privacy Shield — a planned module for protecting sensitive information when interacting with models and tools.

Development priorities and long-term directions are outlined in [ROADMAP.md](ROADMAP.md).

## Documentation

| Document | Description |
|---|---|
| [Installation Guide](docs/INSTALL.md) | Installation, configuration, upgrades, and recovery |
| [Architecture](docs/ARCHITECTURE.md) | Architectural principles and component boundaries |
| [Repository Layout](docs/REPOSITORY_LAYOUT.md) | Source code organization and development |
| [Environment Configuration](.env.example) | Environment variables and configuration |
| [Roadmap](ROADMAP.md) | Project development priorities |
| [Changelog](CHANGELOG.md) | History of changes |
| [Contributing](CONTRIBUTING.md) | Contribution guidelines and engineering standards |
| [Security Policy](SECURITY.md) | Security policy and vulnerability reporting |

Published versions are available through [GitHub Releases](https://github.com/LexProfi/Nyravio/releases).

## Contributing

**[Find a good first issue](https://github.com/LexProfi/Nyravio/issues?q=is%3Aissue%20is%3Aopen%20label%3A%22good%20first%20issue%22)** · [Browse all issues](https://github.com/LexProfi/Nyravio/issues) · [Review pull requests](https://github.com/LexProfi/Nyravio/pulls)

We welcome community contributions to Nyravio.

Bug fixes, user experience and accessibility improvements, new integrations, tests, performance optimizations, and documentation are particularly valuable.

Before opening a pull request, please read [CONTRIBUTING.md](CONTRIBUTING.md). Significant changes and new architectural proposals should be discussed with the project maintainers through GitHub Issues before implementation.

Contributions intended for inclusion in the project require acceptance of the [Contributor License Agreement (CLA)](CLA.md). Contributors retain ownership of the intellectual property rights they hold in their contributions.

All project participants are expected to follow the [Code of Conduct](CODE_OF_CONDUCT.md).

[GitHub Issues](https://github.com/LexProfi/Nyravio/issues) · [Pull Requests](https://github.com/LexProfi/Nyravio/pulls) · [Roadmap](ROADMAP.md)

## Contributors

Thank you to everyone who writes code, tests changes, improves documentation, and reports problems.

<div align="center">

<a href="https://github.com/LexProfi/Nyravio/graphs/contributors"><img src="https://contrib.rocks/image?repo=LexProfi/Nyravio" alt="Nyravio contributors on GitHub"></a>

[View contributors on GitHub](https://github.com/LexProfi/Nyravio/graphs/contributors)

</div>

## Security

Security is part of Nyravio's architecture and development process.

If you discover a vulnerability, please report it privately through [GitHub Private Vulnerability Reporting](https://github.com/LexProfi/Nyravio/security/advisories/new) or by contacting hello@evacortex.ai.

For further information, see [SECURITY.md](SECURITY.md).

## License

Nyravio is licensed under the **[Apache License, Version 2.0](LICENSE)**.

Additional information:

- [NOTICE](NOTICE) — copyright and attribution information.
- [Third-Party Notices](THIRD_PARTY_NOTICES.md) — third-party components and their respective licenses.
- [Third-Party Licenses](licenses/third-party/) — third-party license texts.
- [Contributor License Agreement](CLA.md) — contribution licensing agreement.
- [Trademark Policy](TRADEMARKS.md) — guidelines for using the project's name and branding.

---

<div align="center">

**Models change. Your work remains.**

Open-source AI workspace by **[EvaCortex Lab](https://evacortex.ai)**

[nyravio.com](https://nyravio.com/)

</div>
