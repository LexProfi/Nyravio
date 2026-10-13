# Nyravio

**An open AI workspace, built for clarity and control.**

Nyravio is an open-source, self-hostable workspace for working with language models, tools, conversations, and knowledge. It brings everyday AI workflows together without tying the experience to a single model provider or retrieval backend.

Built by **EvaCortex Lab**.

## One workspace. Different models. Your infrastructure.

Nyravio is designed around a small set of principles:

- **Provider freedom.** Work across hosted and local models through clear, replaceable integrations.
- **A coherent workspace.** Conversations, projects, instructions, context, and personal memory belong together.
- **Useful knowledge.** Connect documents and retrieval systems, with clear source attribution and access controls.
- **Tools with boundaries.** Use external services and MCP tools with explicit permissions and observable execution.
- **Responsive by design.** Stream text and structured results without making the interface heavy.
- **Self-hosting first.** Keep deployment and infrastructure choices in the operator's hands.
- **Extensible foundations.** Integrations should be replaceable, not hardwired into the product.

## Product scope

The specification covers a multi-provider chat interface, project workspaces, contextual memory, document retrieval, tool integrations, administrative controls, streaming responses, and optional voice and execution services. Multi-user deployments and an embedded single-user experience are part of the architecture plan.

**Development status:** Nyravio is in specification-led development. The items above describe intended product scope, not a claim that every feature is already implemented. Installation instructions and a feature-status matrix will accompany the first reproducible public build.

## Open core, open choice

Nyravio's core is intended to remain useful without proprietary integrations. Standard LLM and retrieval providers are first-class options.

EvaCortex Lab also develops specialized systems for retrieval, semantic representation, and reasoning: [SenseMesh](https://evacortex.ai/sensemesh), EchoThesis, and ResonanceDB. Where supported, these systems connect through optional service adapters. They are **not required** to use Nyravio and are governed by their own licenses.

## Engineering direction

- Backend: Java, Spring Boot, PostgreSQL, typed APIs, explicit tenant boundaries.
- Frontend: TypeScript, Svelte, a compact design system, and incremental rendering.
- Verification: unit, integration, end-to-end, security, and measured performance tests.
- Releases: versioned and reproducible, with published changes and migration instructions.

Architectural choices remain subject to implementation and benchmark evidence.

## Contribute

Contributions, bug reports, documentation improvements, and integration proposals are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) for the workflow and contribution terms, [SECURITY.md](SECURITY.md) for responsible disclosure, and [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the system boundaries.

## License

Nyravio's public repository is prepared for **Apache License 2.0**, subject to final intellectual-property review before the first public release. See [LICENSE](LICENSE), [NOTICE](NOTICE), and [TRADEMARKS.md](TRADEMARKS.md). Optional proprietary services and their code are **not** included in this license.

**Nyravio** is an independent product developed by **EvaCortex Lab**.
