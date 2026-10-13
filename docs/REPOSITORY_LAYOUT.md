# Repository layout

The published repository contains project source, tests, open licensing notices, user-facing documentation, and build/verification tooling needed to independently build and use public distributions.

Maintainer operating state is local-only and not part of the repository. Private specifications (`spec/`) and maintainer operations (`.internal/`) are excluded from version control and all distributions. Public source must remain independently buildable without either private directory.

## Directory structure

```
nyravio/
├── backend/                   # Java 21 / Spring Boot 4 / Gradle
│   ├── build.gradle.kts       # Build configuration
│   ├── settings.gradle.kts    # Project settings
│   ├── gradlew / gradlew.bat  # Gradle wrapper (checked in)
│   └── src/
│       ├── main/
│       │   ├── java/          # Application source
│       │   └── resources/     # Configuration and migrations
│       └── test/
│           └── java/          # Test source
├── frontend/                  # TypeScript / Svelte 5 / SvelteKit / Tailwind CSS 4
│   ├── package.json           # Dependencies and scripts
│   ├── vite.config.ts         # Build and dev server
│   ├── eslint.config.js       # Linter configuration
│   ├── src/                   # Application source
│   └── e2e/                   # Playwright end-to-end tests
├── tools/
│   └── verify                 # Unified verification entry point
├── docs/                      # Public documentation
├── .github/                   # CI workflows and templates
├── CLAUDE.md                  # Engineering conventions
├── LICENSE                    # Apache-2.0
├── NOTICE                     # Attribution
└── README.md                  # Project overview
```

## Build prerequisites

- **Backend:** Java 21 (JDK). The Gradle wrapper downloads Gradle automatically.
- **Frontend:** Node.js 22 LTS. Run `npm ci` in `frontend/` to install dependencies.

## Verification

Run `./tools/verify` from the repository root to execute all checks: backend compilation, backend tests, frontend type check, frontend lint, frontend unit tests, frontend build, and repository safety checks.
