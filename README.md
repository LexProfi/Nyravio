# Nyravio

**A workspace for AI work. Not just another chat window.**

Nyravio is an open-source, self-hostable AI workspace that brings models, conversations, projects, knowledge, and tools into one coherent environment.

Built for people who want to work with AI on their own terms — choosing their models, managing their context, and running the workspace on infrastructure they control.

Developed by **[EvaCortex Lab](https://evacortex.ai)**.

## Beyond the conversation

AI work rarely ends with a single prompt.

Conversations become projects. Documents become context. Tools turn responses into actions. Knowledge needs to remain accessible beyond the session in which it was introduced.

Yet these pieces are often scattered across providers, applications, and disconnected workflows.

**Nyravio is built to bring them together.**

The goal is not to put every AI feature behind one interface. It is to create a workspace where different capabilities can work together without sacrificing clarity, control, or freedom of choice.

## One workspace. Your way of working.

**Choose your models.**

Work with different hosted and local model providers through a unified experience. Model choice should be a configuration decision, not a commitment to an entire ecosystem.

**Keep context connected.**

Organize conversations into projects, shape responses with instructions, and use personal memory and context management to maintain continuity across work.

**Bring knowledge into the workflow.**

Work with files and information alongside conversations. Make room for retrieval, source-aware knowledge, and replaceable knowledge integrations.

**Connect tools, retain control.**

Extend the workspace with external services and MCP-compatible tools. Keep permissions and execution boundaries explicit rather than hiding them behind automation.

**Make it yours.**

Run Nyravio on your own infrastructure. Configure providers, identities, access policies, and integrations according to your environment.

## Designed to stay independent

Nyravio is built around a simple principle: **the workspace should not depend on one model, one service, or one way of working.**

Its foundations emphasize:

- **Provider choice** — hosted and local models through replaceable integrations.
- **Context with structure** — conversations, projects, instructions, and memory as connected parts of the workspace.
- **Controlled extensibility** — tools and external capabilities with defined interfaces and permissions.
- **Operational ownership** — self-hosting, configuration, and administrative control.
- **A coherent experience** — responsive interaction without exposing unnecessary infrastructure complexity.

Nyravio is intended to remain useful on its own. Specialized services and commercial integrations are optional, not prerequisites.

## Get started

Nyravio provides a Docker-based local deployment with PostgreSQL.

**Requirements:** Docker with Compose v2 and credentials for a supported AI model provider.

```bash
git clone https://github.com/evacortex/nyravio.git
cd nyravio

cp .env.example .env
```

Configure the required secrets in `.env`, including `NYRAVIO_SIGNING_SECRET` and `POSTGRES_PASSWORD`, then start the workspace:

```bash
docker compose up -d --build
```

Open **http://localhost:8080** to access Nyravio and complete the initial setup.

For configuration details, refer to [.env.example](.env.example) and the deployment configuration in [compose.yaml](compose.yaml).

## Built for extensibility

Nyravio combines a Java and Spring Boot backend with a TypeScript and Svelte frontend, using PostgreSQL for persistence.

The architecture separates the workspace from external AI capabilities, with defined boundaries for model providers, context management, tools, identity, and access control.

The aim is a foundation that is understandable, testable, and practical to extend — without requiring a particular proprietary AI stack.

## Project status

**Early developer preview.**

Nyravio is under active development. Its current implementation includes the foundations of multi-provider conversations, project context, personal memory, tool integrations, file handling, authentication, permissions, and the web interface.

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
