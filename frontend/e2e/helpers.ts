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
import type { Page } from '@playwright/test';

/** Seed localStorage with a refresh token so the app's initialize() can restore a session. */
export async function seedRefreshToken(page: Page): Promise<void> {
	await page.addInitScript(() => {
		localStorage.setItem('nyravio_rt', 'e2e-refresh-token');
	});
}

/** Intercept backend endpoints with canned responses suitable for an authenticated session. */
export async function mockAuthenticatedApi(page: Page): Promise<void> {
	await seedRefreshToken(page);

	await page.route('**/api/auth/refresh', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({
				accessToken: 'e2e-access-token',
				refreshToken: 'e2e-refresh-token',
				expiresIn: 3600,
				userId: 'e2e-user',
				displayName: 'E2E User',
				email: 'e2e@test.local',
				role: 'ADMIN'
			})
		})
	);

	await page.route('**/api/setup/status', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ setupRequired: false })
		})
	);

	await page.route('**/api/threads', (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify([])
			});
		}
		return route.continue();
	});

	await page.route('**/api/models', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([
				{
					id: 'test-model-1',
					name: 'Test Model',
					provider: 'openai',
					contextWindow: 128000,
					enabled: true
				}
			])
		})
	);

	await page.route('**/api/preferences', (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					theme: 'system',
					language: 'en',
					fontSize: 14,
					sendWithEnter: true
				})
			});
		}
		return route.fulfill({ status: 200, contentType: 'application/json', body: '{}' });
	});

	await page.route('**/api/projects', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([])
		})
	);

	await page.route('**/api/auth/verify', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({
				userId: 'e2e-user',
				displayName: 'E2E User',
				email: 'e2e@test.local',
				role: 'ADMIN'
			})
		})
	);

	// SSE event stream — return empty and hold open
	await page.route('**/api/events/**', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'text/event-stream',
			body: 'retry: 30000\n\n'
		})
	);

	await page.route('**/api/tasks/autocomplete/enabled', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ enabled: false })
		})
	);

	await page.route('**/api/corpora/**', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([])
		})
	);
}

/** Mock API for the unauthenticated state (no refresh token, setup not required). */
export async function mockUnauthenticatedApi(page: Page): Promise<void> {
	await page.route('**/api/setup/status', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ setupRequired: false })
		})
	);

	await page.route('**/api/auth/refresh', (route) =>
		route.fulfill({ status: 401, contentType: 'application/json', body: '{}' })
	);
}

/** Mock API for the first-launch state where setup is required. */
export async function mockSetupRequiredApi(page: Page): Promise<void> {
	await page.route('**/api/setup/status', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ setupRequired: true })
		})
	);

	await page.route('**/api/auth/refresh', (route) =>
		route.fulfill({ status: 401, contentType: 'application/json', body: '{}' })
	);
}
