# Contributing to Nyravio

Nyravio is an open-source workspace for AI. We welcome contributions that make it more capable, reliable, secure, accessible, and useful.

## Ways to contribute

- Bug fixes and reliability improvements
- Performance and resource efficiency improvements
- Model providers, tools, and integrations
- User experience and accessibility
- Tests, documentation, and translations

Small, focused improvements are just as valuable as larger contributions.

## Getting started

Check existing issues before starting work. Small fixes and documentation improvements generally do not require prior approval.

For significant features, architectural changes, new dependencies, or changes to public contracts, open an issue and discuss the proposed approach with the maintainers before implementation.

Report security vulnerabilities privately as described in [SECURITY.md](SECURITY.md).

All participants are expected to follow our [Code of Conduct](CODE_OF_CONDUCT.md).

## Development workflow

1. Fork the repository or create a working branch from `main`.
2. Implement a focused change.
3. Include appropriate tests and documentation.
4. Run the relevant validation checks.
5. Open a pull request targeting `main`.
6. Accept the Contributor License Agreement if you have not already done so.
7. Address review feedback and any failing checks.

The `main` branch contains integrated development changes. Stable releases are identified by versioned release tags.

Changes are integrated through pull requests. Direct changes to `main` are not part of the development workflow.

For setup instructions, see [README.md](README.md). See [Browser regression testing](docs/TESTING.md) for local and Docker-based checks. For architectural context, see [Architecture](docs/ARCHITECTURE.md) and [Repository layout](docs/REPOSITORY_LAYOUT.md).

## Engineering standards

We prioritize correctness, security, performance, maintainability, and architectural consistency.

Contributions should:

- Follow established architecture and coding conventions.
- Preserve security boundaries, data integrity, and backward compatibility.
- Solve the underlying problem rather than introduce workarounds.
- Avoid unnecessary abstractions, dependencies, and configuration complexity.
- Include relevant unit, integration, or end-to-end tests.
- Provide reproducible measurements for performance-sensitive changes.
- Document changes to public interfaces, configuration, and user-visible behavior.

Keep changes focused. Do not include credentials, private information, internal planning materials, development artifacts, or unrelated modifications.

## Pull requests

Describe the problem, your proposed solution, affected components, and how the change was validated.

Link the relevant issue where applicable. Document compatibility implications, migration requirements, and any validation you could not complete.

Pull requests must pass the required automated checks before merging.

Maintainers may request revisions or decline changes that do not align with the project's architecture, quality standards, or direction.

## AI-assisted development

The use of AI-assisted development tools, including code generation, is welcome.

All contributions must be reviewed, understood, and appropriately tested by the human contributor before submission. Contributors remain responsible for the correctness, security, maintainability, licensing, and provenance of their work, regardless of the tools used to produce it.

Pull requests and commits must be attributed to the responsible human contributor. AI-assisted changes made on behalf of project maintainers must be submitted under the responsible maintainer's identity.

Do not attribute authorship or co-authorship to AI models, coding agents, or assistants merely because they generated or assisted with changes. Genuine human authorship, co-authorship, organizational attribution, and legally required third-party notices must be preserved.

This policy does not prohibit authorized infrastructure automation, dependency update bots, or automated release processes.

Unreviewed generated changes, fabricated validation results, and materials of uncertain licensing or provenance are not acceptable.

## Contribution licensing

Nyravio is licensed under the [Apache License, Version 2.0](LICENSE).

Contributions intended for inclusion in Nyravio are submitted under Apache 2.0, together with the additional rights granted under our [Contributor License Agreement (CLA)](CLA.md).

The CLA allows Nyravio to maintain, develop, distribute, commercialize, and license contributions under different terms in the future. You retain ownership of the intellectual property rights you hold in your work.

When you open your first pull request, an automated check will guide you through accepting the agreement. Acceptance is generally required only once per agreement version and applicable contribution identity.

All applicable contributors and rights holders must be covered by a valid acceptance or authorization before a pull request can be merged.

Commit sign-offs using `git commit -s` are welcome but are not required.

## Third-party materials

When introducing dependencies or incorporating third-party materials:

- Verify their licensing and distribution requirements.
- Preserve required copyright and attribution notices.
- Identify the source and applicable license.
- Update [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and include required license texts where applicable.

Materials that restrict future distribution or licensing of the project require explicit maintainer approval.

## Thank you

We value thoughtful engineering, constructive collaboration, and contributions that improve Nyravio over the long term.
