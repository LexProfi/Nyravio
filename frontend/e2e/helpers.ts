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

/**
 * Create a mock JWT with the given payload claims. The token is structurally
 * valid (3 dot-separated base64url segments) but NOT cryptographically signed.
 * Sufficient for E2E tests with mocked API endpoints.
 */
function makeMockJwt(payload: Record<string, unknown>): string {
	const header = btoa(JSON.stringify({ alg: 'none', typ: 'JWT' }));
	const body = btoa(JSON.stringify(payload));
	return `${header}.${body}.mock-signature`;
}

/** Pre-built mock JWT with a session ID for authenticated E2E tests. */
const E2E_ACCESS_TOKEN = makeMockJwt({
	sub: 'e2e-user',
	sid: 'e2e-session-id',
	exp: Math.floor(Date.now() / 1000) + 86400
});

const EMPTY_PAGE = JSON.stringify({
	content: [],
	totalPages: 0,
	totalElements: 0,
	number: 0
});

/**
 * Seed localStorage with onboarding-completed flag for E2E tests.
 * Refresh token is now an HttpOnly cookie managed by the backend —
 * no localStorage seeding needed; the mock /api/auth/refresh response
 * simulates a valid session.
 */
export async function seedRefreshToken(page: Page): Promise<void> {
	await page.addInitScript(() => {
		localStorage.setItem('nyravio_onboarding_completed_e2e-user', 'true');
	});
}

/** Tracks API calls that fell through to the catch-all mock. */
export interface MockApiTracker {
	/** URLs of API requests that hit the catch-all instead of a specific mock. */
	unmockedCalls: string[];
	/**
	 * Assert that no API calls hit the catch-all.
	 * Useful for strict tests that want to verify all API calls are explicitly mocked.
	 */
	assertNoUnmockedCalls(): void;
}

/** Intercept backend endpoints with canned responses suitable for an authenticated session. */
export async function mockAuthenticatedApi(
	page: Page,
	onboarding = false,
	role = 'ADMIN'
): Promise<MockApiTracker> {
	const tracker: MockApiTracker = {
		unmockedCalls: [],
		assertNoUnmockedCalls() {
			if (this.unmockedCalls.length > 0) {
				throw new Error(`Unmocked API calls hit catch-all:\n${this.unmockedCalls.join('\n')}`);
			}
		}
	};

	if (!onboarding) await seedRefreshToken(page);

	// ── Catch-all MUST be registered FIRST ──
	// Playwright uses LIFO (last-registered = highest priority).
	// First-registered = lowest priority = true fallback.
	// Use regex anchored to ://host/api/ so we don't intercept Vite dev
	// module requests like /src/lib/api/client.ts.
	await page.route(/^https?:\/\/[^/]+\/api\//, (route) => {
		const method = route.request().method();
		const url = route.request().url();
		tracker.unmockedCalls.push(`${method} ${url}`);
		return route.fulfill({
			status: 500,
			contentType: 'application/json',
			body: JSON.stringify({ message: `Unmocked API call: ${method} ${url}` })
		});
	});

	// ── Specific routes (registered after catch-all → higher priority) ──

	await page.route('**/api/stt/settings', (route) =>
		route.request().method() === 'GET'
			? route.fulfill({ json: { enabled: false, maxDurationSeconds: 300 } })
			: route.fallback()
	);
	await page.route('**/api/admin/llm-providers/credential-policy', (route) =>
		route.request().method() === 'GET'
			? route.fulfill({ json: { allowNewLiterals: true } })
			: route.fallback()
	);

	await page.route(/^https?:\/\/[^/]+\/api\/auth\/refresh$/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({
				accessToken: E2E_ACCESS_TOKEN,
				expiresIn: 3600,
				userId: 'e2e-user',
				displayName: 'E2E User',
				email: 'e2e@test.local',
				role,
				csrfToken: 'e2e-csrf-token'
			})
		})
	);

	await page.route(/^https?:\/\/[^/]+\/api\/setup\/status/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ setupRequired: false })
		})
	);

	// Threads — paginated: app expects { content: [], totalPages, ... }
	await page.route(/^https?:\/\/[^/]+\/api\/threads(\?|$)/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: EMPTY_PAGE
			});
		}
		return route.continue();
	});

	await page.route(/^https?:\/\/[^/]+\/api\/models(\?|$)/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([
				{
					id: 'test-model-1',
					displayName: 'Test Model',
					baseModelId: 'test-model',
					providerConnectionId: null,
					capabilities: 'chat',
					contextWindow: 128000,
					maxOutputTokens: 4096,
					costTier: null,
					iconBadge: null,
					defaultModel: true,
					pinned: false,
					displayOrder: 0,
					shortDescription: null,
					longDescription: null
				}
			])
		})
	);

	await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					customInstructions: null,
					verbosity: null,
					formality: null,
					codeStyle: null,
					preferredResponseLanguage: null,
					autoRoutingEnabled: null,
					personalDefaultModelId: null,
					sendBehavior: null,
					messageFontSize: null,
					codeBlockTheme: null,
					autoTitleEnabled: null,
					autoScrollEnabled: null,
					notificationSound: null,
					thinkingBlockDefault: null,
					notifySharedConversation: null,
					notifySystemAnnouncements: null,
					notifyQuotaWarnings: null,
					customKeybindings: null,
					maxCustomInstructionsLength: 2000
				})
			});
		}
		if (route.request().method() === 'PUT') {
			const body = route.request().postDataJSON();
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					customInstructions: null,
					verbosity: null,
					formality: null,
					codeStyle: null,
					preferredResponseLanguage: null,
					autoRoutingEnabled: null,
					personalDefaultModelId: null,
					sendBehavior: null,
					messageFontSize: null,
					codeBlockTheme: null,
					autoTitleEnabled: null,
					autoScrollEnabled: null,
					notificationSound: null,
					thinkingBlockDefault: null,
					notifySharedConversation: null,
					notifySystemAnnouncements: null,
					notifyQuotaWarnings: null,
					customKeybindings: null,
					maxCustomInstructionsLength: 2000,
					...body
				})
			});
		}
		if (route.request().method() === 'DELETE') {
			return route.fulfill({ status: 204 });
		}
		return route.fulfill({ status: 200, contentType: 'application/json', body: '{}' });
	});

	// Projects — paginated: app expects { content: [], totalPages, ... }
	await page.route(/^https?:\/\/[^/]+\/api\/projects(\?|$)/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: EMPTY_PAGE
		})
	);

	await page.route(/^https?:\/\/[^/]+\/api\/auth\/verify/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({
				userId: 'e2e-user',
				displayName: 'E2E User',
				email: 'e2e@test.local',
				role
			})
		})
	);

	// SSE event stream — return empty and hold open
	await page.route(/^https?:\/\/[^/]+\/api\/events\//, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'text/event-stream',
			body: 'retry: 30000\n\n'
		})
	);

	await page.route(/^https?:\/\/[^/]+\/api\/tasks\//, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ enabled: false })
		})
	);

	await page.route(/^https?:\/\/[^/]+\/api\/corpora\//, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([])
		})
	);

	// Thread sub-resources — chat page loads artifacts and sibling branches
	await page.route(/^https?:\/\/[^/]+\/api\/threads\/[^/]+\/artifacts/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([])
		})
	);

	await page.route(/^https?:\/\/[^/]+\/api\/threads\/[^/]+\/messages\/[^/]+\/siblings/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([])
		})
	);

	// User profile — required by settings page
	await page.route(/^https?:\/\/[^/]+\/api\/user\/profile/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					userId: 'e2e-user',
					displayName: 'E2E User',
					email: 'e2e@test.local',
					avatarUrl: null,
					mfaEnabled: false
				})
			});
		}
		return route.fulfill({ status: 200, contentType: 'application/json', body: '{}' });
	});

	// User sessions — required by settings account tab
	await page.route(/^https?:\/\/[^/]+\/api\/user\/sessions/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([])
		})
	);

	// User API keys — required by settings API keys tab
	await page.route(/^https?:\/\/[^/]+\/api\/user\/api-key/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ hasKey: false })
		})
	);

	// User tool servers — required by settings tools tab
	await page.route(/^https?:\/\/[^/]+\/api\/user\/tool-servers/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([])
		})
	);

	return tracker;
}

/**
 * Navigate to a route via SvelteKit client-side routing.
 * Direct page.goto() to non-root routes fails with adapter-static's
 * fallback: the SvelteKit client router replaces the URL with '/' during
 * bootstrap from the shell HTML.
 *
 * Workaround: go to '/' first (which always works), wait for the app shell
 * to render, inject a temporary anchor element, and use Playwright's real
 * mouse click (trusted event) so SvelteKit's router intercepts it.
 */
export async function navigateTo(page: Page, path: string): Promise<void> {
	if (path === '/') {
		await page.goto('/');
		return;
	}
	// Load root first — SvelteKit SPA initializes correctly at /
	await page.goto('/');
	await page.waitForSelector('.app-shell, main', { timeout: 20_000 });
	// Inject a visible anchor and use Playwright's real click (trusted event)
	// so SvelteKit's document-level click handler intercepts the navigation.
	await page.evaluate((p) => {
		const a = document.createElement('a');
		a.href = p;
		a.textContent = '__e2e_nav__';
		a.id = '__e2e_nav_link';
		a.style.cssText = 'position:fixed;top:0;left:0;z-index:99999;';
		document.body.appendChild(a);
	}, path);
	await page.click('#__e2e_nav_link');
	await page.evaluate(() => document.getElementById('__e2e_nav_link')?.remove());
	await page.waitForURL(`**${path}`, { timeout: 5_000 });
}

/**
 * Navigate to a chat thread via SPA routing and wait for the messages API
 * response to complete before returning.
 *
 * `navigateTo` only waits for the URL change. The chat page's `$effect` then
 * fires `chatStore.setActiveThread` asynchronously, which triggers an API
 * fetch for messages. Without waiting for that fetch, tests that immediately
 * assert on message content will race against the still-in-flight request and
 * see an empty message list.
 *
 * This helper resolves that race by racing the `waitForResponse` for the
 * messages endpoint against the `waitForURL` completion, ensuring the
 * messages response has been received before the caller continues.
 */
export async function navigateToThread(page: Page, threadId: string): Promise<void> {
	const path = `/chat/${threadId}`;
	// Start listening for the messages response BEFORE triggering navigation so
	// the response is not missed if it arrives before waitForResponse is called.
	const messagesResponsePromise = page.waitForResponse(
		(response) =>
			response.url().includes(`/api/threads/${threadId}/messages`) && response.status() === 200,
		{ timeout: 30_000 }
	);
	await navigateTo(page, path);
	await messagesResponsePromise;
}

/** Mock API for the unauthenticated state (no refresh token, setup not required). */
export async function mockUnauthenticatedApi(page: Page): Promise<void> {
	await page.route(/^https?:\/\/[^/]+\/api\/setup\/status/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ setupRequired: false })
		})
	);

	await page.route(/^https?:\/\/[^/]+\/api\/auth\/refresh$/, (route) =>
		route.fulfill({ status: 401, contentType: 'application/json', body: '{}' })
	);
}

/** Mock API for the first-launch state where setup is required. */
export async function mockSetupRequiredApi(page: Page): Promise<void> {
	await page.route(/^https?:\/\/[^/]+\/api\/setup\/status/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ setupRequired: true })
		})
	);

	await page.route(/^https?:\/\/[^/]+\/api\/auth\/refresh$/, (route) =>
		route.fulfill({ status: 401, contentType: 'application/json', body: '{}' })
	);
}
