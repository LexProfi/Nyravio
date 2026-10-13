# Changelog

All notable user-visible changes to Nyravio will be documented here.

The format follows Keep a Changelog, and versions follow Semantic Versioning.

## [Unreleased]

### Added

- Initial public project documentation and proposed engineering policies.
- Backend project: Java 21, Spring Boot 4.1.1, Gradle 9.8.1, Flyway, H2 (dev), PostgreSQL 16 (production).
- Frontend project: TypeScript, Svelte 5, SvelteKit, Tailwind CSS 4, Vite.
- Backend test foundation: JUnit 5, Spring Boot test slices, context-loads test.
- Frontend tooling: ESLint 9, Prettier, Vitest, Playwright, svelte-check.
- Unified verification script (`tools/verify`).
- GitHub Actions CI workflow for backend, frontend, and repository safety checks.
- Baseline database migration (users, admin settings tables).
