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
import { expect, test } from '@playwright/test';
import { mockAuthenticatedApi, navigateTo } from './helpers';

test.describe('Sign out', () => {
	test('sign out button clears session and redirects to login', async ({ page }) => {
		await mockAuthenticatedApi(page);

		await page.route('**/api/auth/logout', (route) =>
			route.fulfill({ status: 200, contentType: 'application/json', body: '{}' })
		);

		await page.goto('/');
		await expect(page.getByText(/how can i help/i)).toBeVisible();

		// After signing out, refresh endpoint should return 401
		await page.route('**/api/auth/refresh', (route) =>
			route.fulfill({ status: 401, contentType: 'application/json', body: '{}' })
		);

		const signOutBtn = page.locator('button[aria-label="Sign out"]');
		await signOutBtn.click();

		await expect(page).toHaveURL(/\/login/);
	});
});

test.describe('Session expiry handling', () => {
	test('expired token on API call redirects to login', async ({ page }) => {
		await mockAuthenticatedApi(page);

		await page.goto('/');
		await expect(page.getByText(/how can i help/i)).toBeVisible();

		// Simulate session expiry: override refresh to fail
		await page.route('**/api/auth/refresh', (route) =>
			route.fulfill({ status: 401, contentType: 'application/json', body: '{}' })
		);

		// Trigger a request that returns 401
		await page.route('**/api/threads', (route) => {
			if (route.request().method() === 'GET') {
				return route.fulfill({ status: 401, contentType: 'application/json', body: '{}' });
			}
			return route.continue();
		});

		// Navigate to a page that needs threads
		await page.goto('/');

		// Should eventually redirect to login
		await expect(page).toHaveURL(/\/login/, { timeout: 10_000 });
	});
});

test.describe('Theme settings', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
	});

	test('display tab renders theme radio options', async ({ page }) => {
		await navigateTo(page, '/settings');

		const displayTab = page.getByRole('tab', { name: /display/i });
		await displayTab.click();

		await expect(page.locator('input[name="theme"][value="light"]')).toBeVisible();
		await expect(page.locator('input[name="theme"][value="dark"]')).toBeVisible();
		await expect(page.locator('input[name="theme"][value="system"]')).toBeVisible();
	});

	test('selecting dark theme persists preference', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /display/i }).click();

		const darkRadio = page.locator('input[name="theme"][value="dark"]');
		await darkRadio.click({ force: true });

		// Theme is stored in localStorage
		const stored = await page.evaluate(() => localStorage.getItem('theme'));
		expect(stored).toBe('dark');
	});
});

test.describe('Keyboard navigation', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
	});

	test('Escape key in chat composer does not navigate away', async ({ page }) => {
		await page.goto('/');
		const composer = page.locator('textarea, [contenteditable="true"]').first();
		await composer.fill('partial message');
		await composer.press('Escape');

		// Should still be on the same page
		await expect(page).not.toHaveURL(/\/login/);
		await expect(page.locator('body')).toBeVisible();
	});
});

test('page restore releases the previous stream and resumes notifications once', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	await page.addInitScript(() => {
		const fetchOriginal = window.fetch;
		let attempt = Number(sessionStorage.getItem('test-streams'));
		window.fetch = async (input, init) => {
			if (input !== '/api/events/stream') return fetchOriginal(input, init);
			const id = ++attempt;
			sessionStorage.setItem('test-streams', String(id));
			return new Response(
				new ReadableStream({
					start(controller) {
						const frames = [
							'event:system.connected\ndata:' + JSON.stringify({ connectionId: 'tab-' + id }),
							'event:upload.completed\ndata:' +
								JSON.stringify({
									id: String(id),
									type: 'upload.completed',
									timestamp: new Date().toISOString(),
									payload: { filename: 'received-' + id + '.txt' }
								})
						];
						controller.enqueue(new TextEncoder().encode(frames.join('\n\n') + '\n\n'));
						window.addEventListener('test-drop', () => controller.error(new TypeError('network')), {
							once: true,
							signal: init?.signal ?? undefined
						});
						init?.signal?.addEventListener('abort', () => {
							if (controller.desiredSize !== null) controller.close();
						});
					}
				}),
				{ headers: { 'Content-Type': 'text/event-stream' } }
			);
		};
	});
	const closed: string[] = [];
	await page.route('**/api/events/stream/*', async (route) => {
		const req = route.request();
		if (req.method() === 'DELETE' && req.headers().authorization)
			closed.push(new URL(req.url()).pathname);
		await route.fulfill({ status: 204 });
	});
	await page.goto('/');
	await expect(page.getByText('received-1.txt').first()).toBeVisible();
	await page.evaluate(() => {
		for (const type of ['pagehide', 'pagehide', 'pageshow', 'pageshow']) {
			window.dispatchEvent(new PageTransitionEvent(type, { persisted: true }));
		}
	});
	await expect(page.getByText('received-2.txt').first()).toBeVisible();
	await expect.poll(() => closed).toEqual(['/api/events/stream/tab-1']);
	await expect(page.getByText('received-3.txt')).toHaveCount(0);

	// Chromium can interrupt the reader before pagehide, then discard its keepalive.
	for (const id of [2, 3]) {
		await page.evaluate((dropReader) => {
			const original = window.fetch;
			window.fetch = (input, init) =>
				init?.method === 'DELETE' ? new Promise<Response>(() => {}) : original(input, init);
			if (dropReader) window.dispatchEvent(new Event('test-drop'));
		}, id === 2);
		await page.reload();
		await expect(page.getByText(`received-${id + 1}.txt`).first()).toBeVisible();
		await expect
			.poll(() => closed)
			.toEqual(Array.from({ length: id }, (_, i) => '/api/events/stream/tab-' + (i + 1)));
	}
});
