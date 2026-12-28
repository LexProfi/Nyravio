# Browser regression testing

Use Node 22, npm and Chromium. Run these commands from the repository root.

```sh
(cd frontend && npm ci && npx playwright install --with-deps chromium)
```

## Choose the test boundary

| Contract | Regression |
| --- | --- |
| Skill trust, fallback, activation and budget | SkillDisclosureTest |
| Provider instruction order and tool transport | PlatformSerializationTest |
| Scoped workspace reads, consent and retrieval | WorkspaceLookupPostgresTest |
| Memory policy and consent control | MemoryOperationPolicyTest, ConversationSearchSetting.test.ts |
| Two successive skills, Canvas output and background isolation | Production conversation suite |

- `cd frontend && npx playwright test` runs the fast UI suite. Its fixtures can control application API responses, timing, errors and pagination. Chat tests hold the response stream and history request independently to check model attribution before and after reconciliation. This suite excludes `e2e/production`.
- `cd frontend && npx playwright test --config=playwright.production.config.ts` runs the security and session tests against an already running **disposable** installation with no configured model provider. Set `PRODUCTION_URL`, `TEST_EMAIL` and `TEST_PASSWORD` for its administrator. The tests create data, open multiple tabs and revoke sessions.
- `bash scripts/ci/production-e2e.sh --setup-only` starts with an empty database. The browser creates the first administrator, skips optional wizard steps, follows the connection action to provider settings, configures the HTTP provider and default model in settings, checks the model label during a held stream and matches the provider request with the saved registration, and renames the model. A document handle verifies uninterrupted SPA navigation after setup.
- `bash scripts/ci/production-e2e.sh` runs the conversation suite on a separate fresh installation. It exercises the static frontend served by Spring Boot, real login, session cookies, streaming HTTP, database migrations, PostgreSQL with pgvector and Tika. Two isolated HTTP fixtures simulate external model providers. The suite checks title persistence and live suggestions with a separate registered task model. Its final scenario restarts the disposable application, verifies zero requests to a replacement provider for stale bindings, and reassigns one model in settings.

## Run the conversation suite

Use a local Docker daemon with Linux containers, Bash, OpenSSL, curl and Docker Compose v2. Build the three application images once per relevant change. The example supplies build-only Compose variables and reads no installation environment file.

```sh
POSTGRES_PASSWORD=build-only NYRAVIO_SIGNING_SECRET=build-only \
  docker compose --env-file /dev/null build
bash scripts/ci/production-e2e.sh --setup-only
bash scripts/ci/production-e2e.sh
bash scripts/ci/production-e2e.sh --grep 'Stop disconnects'
```

The runner uses `nyravio:local`, `nyravio-tika:local` and `nyravio-pgvector:local`. Override them with `NYRAVIO_IMAGE`, `NYRAVIO_TIKA_IMAGE` and `NYRAVIO_DB_IMAGE` if you use other tags. The first run may download the pinned Node image. No model weights, provider credentials or GPU are required.

Each invocation creates a randomly named Docker network and containers with restart disabled. The database lives in tmpfs. Published ports bind to loopback. The runner waits for the services, calls the setup and admin APIs with generated credentials, configures a tenant-wide LOCAL model and disables automatic background prompts. The test provider is mounted read-only into its own container. It is excluded from the application build context. The runner removes the containers, anonymous volumes and network on exit.

In the conversation suite each test gets a fresh browser context and a unique tenant member. There is no public signup, so the account fixture inserts a new user with the disposable setup user's password hash. Browser authentication still goes through the login form. Other SQL reads check committed state independently. Keep fixture SQL limited to test-generated constants. Do not point these tests at an existing user database.

## Script a response

`scripts/ci/provider.mjs` implements `GET /v1/models` and `POST /v1/chat/completions`. Each test registers a bounded sequence with the `plan` helper in `frontend/e2e/production/provider.ts`. Include the returned marker in the last user message. Retries and regenerations consume the next step for that marker. Unplanned calls fail. The control client uses a separate HTTP connection without browser cookies.

```ts
const reply = await plan(
  { first: 'partial', hold: 'stream', text: ' result' },
  { text: 'next answer' }
);
await send(page, reply.id + ' question');
await expect(message(page, 'partial')).toBeInViewport();
await reply.release();
await answered(page, 'partial result');
```

- `PUT /cases/{marker}` registers steps. Use `text` for normal content or artifact markup. Set `status` to 429 or 503 for a rejected request.
- `hold: 'before'` pauses before response headers. `hold: 'stream'` pauses after the first SSE chunk. `POST /cases/{marker}` releases the pause. Set `disconnect: true` to break the connection before the final chunk. The provider destroys an unreleased exchange after 30 seconds and records `expired`.
- `GET /cases/{marker}` returns the actual model messages and call states. For Stop, require `disconnected` before the expiry guard. This proves transport cancellation. A provider's internal compute scheduler needs separate instrumentation.

Prefer extending a related test. Drive the action through the UI, assert visible content and verify reload or the next turn. Use explicit stream boundaries for timing-sensitive checks. Keep internal HTTP, SSE, persistence and frontend stores real. Reproduce the regression against the old implementation or deliberately violate a fixture contract to check the assertion.

## CI and failures

The required `docker-smoke` job runs the setup, restart, security and session checks first. It then stops that installation and runs the initial configuration and conversation suites on separate databases using the same built images. All three suites run Chromium with one worker, no retries and no video. Pull requests targeting main, main pushes and callers of the shared CI workflow use the same job.

Check the failed step and the production summary artifact for the test name, source line and elapsed time. CI excludes traces, browser state, raw errors and network bodies from uploads because these may contain cookies or share links. Rerun locally without `CI` and use `--grep` to see the assertion details. For startup failures check image tags, Docker memory and service readiness. For a cancelled run interrupted by a host crash, identify its unique network and containers with `docker network ls` and `docker ps -a` before removing only that run's resources. Never publish raw session data.

## Focused workspace regressions

From `frontend/` with dependencies and Playwright Chromium installed, run

```bash
npm run test:unit -- ConnectProviderStep ContextUsageIndicator ImageArtifactRenderer diagram-service
npm run test:e2e -- chat-editing.test.ts conversation-lifecycle.test.ts
```

These checks cover the connection result UI, usage display, image viewer,
diagram handling and conversation navigation. The browser tests use API
fixtures. Run the production journeys separately to exercise persistence
through the packaged server. A metadata probe alone cannot establish model
generation, streaming or tool compatibility.
