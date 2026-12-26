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
 * Playwright configuration for production browser verification.
 *
 * Targets a running Docker deployment (default http://127.0.0.1:8080).
 * No web server is started — the Docker compose stack must already be up.
 *
 * Usage:
 *   PRODUCTION_URL=http://127.0.0.1:8080 npx playwright test --config=playwright.production.config.ts
 */
import { defineConfig, devices } from '@playwright/test';

const PRODUCTION_URL = process.env.PRODUCTION_URL ?? 'http://127.0.0.1:8080';

const journeys = Boolean(process.env.E2E_PROVIDER);

export default defineConfig({
	reporter: process.env.CI ? [['./e2e/production/summary.ts']] : 'list',
	outputDir: process.env.E2E_SETUP
		? 'test-results/setup'
		: journeys
			? 'test-results/journeys'
			: 'test-results/security',
	use: { ...(process.env.E2E_APP ? {} : { baseURL: PRODUCTION_URL }), trace: 'off', video: 'off' },
	// No webServer — targets an already-running Docker deployment.
	testDir: 'e2e/production',
	timeout: 120_000,
	testMatch: journeys
		? process.env.E2E_SETUP
			? 'setup.test.ts'
			: 'journeys.test.ts'
		: 'browser-security.test.ts',
	workers: 1,
	retries: 0,
	projects: [
		{
			name: 'production-chromium',
			use: { ...devices['Desktop Chrome'] }
		}
	]
});
