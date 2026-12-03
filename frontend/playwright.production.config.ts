/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */

/**
 * Playwright configuration for production browser verification (AUD-R17-06).
 *
 * Targets a running Docker deployment (default http://127.0.0.1:8080).
 * No web server is started — the Docker compose stack must already be up.
 *
 * Usage:
 *   PRODUCTION_URL=http://127.0.0.1:8080 npx playwright test --config=playwright.production.config.ts
 */
import { defineConfig, devices } from '@playwright/test';

const PRODUCTION_URL = process.env.PRODUCTION_URL ?? 'http://127.0.0.1:8080';

export default defineConfig({
	use: { baseURL: PRODUCTION_URL, trace: 'retain-on-failure' },
	// No webServer — targets an already-running Docker deployment.
	testDir: 'e2e/production',
	timeout: 120_000,
	retries: process.env.CI ? 1 : 0,
	projects: [
		{
			name: 'production-chromium',
			use: { ...devices['Desktop Chrome'] }
		}
	]
});
