# Repository layout

The published repository contains project source, tests, open licensing notices, user-facing documentation, and build configuration needed to independently build and use public distributions.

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
├── docs/                      # Public documentation
├── .github/                   # CI workflows and templates
├── LICENSE                    # Apache-2.0
├── NOTICE                     # Attribution
└── README.md                  # Project overview
```

## Build prerequisites

- **Backend:** Java 21 (JDK). The Gradle wrapper downloads Gradle automatically.
- **Frontend:** Node.js 22 LTS. Run `npm ci` in `frontend/` to install dependencies.

## Verification

- **Backend:** `cd backend && ./gradlew build`
- **Frontend:** `cd frontend && npm ci && npm run check && npm run lint && npm run test:unit && npm run build`
