# Nyravio

**An open-source AI workspace. Your models. Your infrastructure.**

Nyravio is a self-hostable workspace for working with AI models, conversations, knowledge, and tools. It is designed to bring everyday AI workflows into one coherent environment—without making a single model provider or retrieval system the center of the product.

Developed by **EvaCortex Lab**.

## Why Nyravio

A useful AI workspace should do more than relay messages to a model. It should help people organize work, manage context, use information responsibly, and connect the services they choose—while remaining understandable to the people who operate it.

Nyravio is guided by five principles:

- **Freedom of choice.** Connect hosted or local models and replace integrations as needs change.
- **One coherent workspace.** Bring conversations, projects, instructions, memory, and artifacts together.
- **Knowledge with provenance.** Use documents and retrieval with source attribution and access-aware boundaries.
- **Tools with control.** Integrate external tools and MCP servers with explicit permissions and visible execution.
- **Self-hosting without lock-in.** Keep deployment, configuration, and data under the operator's control.

## What Nyravio is designed to support

| Area | Planned capabilities |
| --- | --- |
| **Models & conversations** | Multi-provider chat, model switching, conversation management, and streaming responses. |
| **Projects & context** | Project-scoped workspaces, configurable instructions, context assembly, and personal memory controls. |
| **Knowledge & retrieval** | Document collections, hybrid retrieval, citations, and configurable access policies. |
| **Tools & agents** | MCP-compatible integrations, controlled tool execution, and agent workflows with human oversight. |
| **Artifacts** | Dedicated views for generated code, documents, diagrams, and other structured outputs. |
| **Administration** | Identity, permissions, provider configuration, usage visibility, and multi-user operation. |
| **Optional services** | Voice, image generation, web search, and isolated code execution through replaceable service integrations. |

These are **design targets**, not a statement that all features are currently available. Implemented functionality will be documented as development progresses.

## Built around clear boundaries

Nyravio is intended to remain useful with standard model providers and open retrieval options. External capabilities connect through explicit interfaces rather than being embedded as inseparable parts of the workspace.

The architecture is being developed around a Java/Spring Boot backend and a TypeScript/Svelte frontend, with attention to tenant isolation, structured streaming, responsive rendering, and testable service boundaries. Architectural choices will be validated against implementation and operational evidence.

Specialized third-party and commercial services may be supported through optional adapters. Their availability and licensing remain independent of Nyravio.

## Project status

**Early development — specification-led implementation.**

Nyravio is not yet presented as a production-ready release. Installation instructions, supported deployment modes, and a verified feature matrix will be published when the first reproducible build is available.

Until then, the repository is primarily a place to follow implementation, review the public code, and participate in its development.

## Contributing

Bug reports, improvements, documentation, and integration proposals are welcome. Please read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a contribution. Security issues should be reported according to [SECURITY.md](SECURITY.md).

## License

Nyravio is licensed under the [Apache License, Version 2.0](LICENSE). See [NOTICE](NOTICE) for applicable attribution and [TRADEMARKS.md](TRADEMARKS.md) for brand usage. Third-party components retain their respective licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) where applicable.

---

**Nyravio** · Developed by **[EvaCortex Lab](https://evacortex.ai)**
