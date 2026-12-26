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
 * Production browser verification tests.
 *
 * These tests run against a real Docker deployment (Spring backend + PostgreSQL).
 * They verify security properties that curl-based smoke tests cannot:
 * - SPA bootstrap under CSP (no console violations)
 * - HttpOnly cookie jar: JS invisibility + cookie attributes (HttpOnly, Path, SameSite)
 * - CSRF enforcement: real API mutation with/without X-CSRF-Token header
 * - Logout: server response timing + redirect (diagnostic Promise.all pattern)
 * - Cross-tab session recovery via shared HttpOnly cookie
 * - Cross-tab logout propagation via BroadcastChannel
 * - Revoked credential replay rejection after logout
 * - Sandbox runtime CSP isolation (sandbox allow-scripts, default-src/connect-src 'none')
 * - Concurrent session refresh under real backend
 *
 * Prerequisites:
 *   - Docker deployment running at PRODUCTION_URL (default http://127.0.0.1:8080)
 *   - Setup wizard completed (admin user created by smoke-test.sh Phase 2)
 *
 * Environment variables:
 *   PRODUCTION_URL — Base URL of the deployment (default http://127.0.0.1:8080)
 *   TEST_EMAIL     — Admin email (default ci-admin@nyravio.test)
 *   TEST_PASSWORD  — Admin password (default CiTest!Pass42x)
 */
import { expect, test } from '@playwright/test';

const TEST_EMAIL = process.env.TEST_EMAIL ?? 'ci-admin@nyravio.test';
const TEST_PASSWORD = process.env.TEST_PASSWORD ?? 'CiTest!Pass42x';
const UNCONFIGURED_STREAM_REQUEST = {
	model: 'unconfigured-regression-model',
	messages: [{ role: 'user', content: 'hello' }],
	stream: true
};

test.describe('Production browser security verification', () => {
	test('unauthenticated streaming POST returns HTTP 401', async ({ request }) => {
		const response = await request.post('/api/chat/completions', {
			data: UNCONFIGURED_STREAM_REQUEST
		});
		expect(response.status()).toBe(401);
	});

	test('authenticated streaming POST completes through servlet async dispatch', async ({
		page
	}) => {
		await page.goto('/login');
		await page.getByLabel(/email/i).fill(TEST_EMAIL);
		await page.locator('#password').fill(TEST_PASSWORD);
		const login = page.waitForResponse(
			(r) => r.url().includes('/api/auth/login') && r.status() === 200
		);
		await page.getByRole('button', { name: /sign in/i }).click();
		const { accessToken, csrfToken } = await (await login).json();
		const result = await page.evaluate(
			async ({ token, csrf, body }) => {
				const response = await fetch('/api/chat/completions', {
					method: 'POST',
					headers: {
						'Content-Type': 'application/json',
						Authorization: `Bearer ${token}`,
						'X-CSRF-Token': csrf
					},
					body: JSON.stringify(body)
				});
				return {
					status: response.status,
					type: response.headers.get('content-type'),
					text: await response.text()
				};
			},
			{ token: accessToken as string, csrf: csrfToken as string, body: UNCONFIGURED_STREAM_REQUEST }
		);
		expect(result.status).toBe(200);
		expect(result.type).toContain('text/event-stream');
		const events = result.text
			.split(/\r?\n/)
			.filter((line) => line.startsWith('data:'))
			.map((line) => line.slice('data:'.length).trimStart());
		expect(events).toHaveLength(2);
		expect(JSON.parse(events[0])).toEqual({
			error: {
				message: 'No configured model provider',
				type: 'provider_error',
				code: 'provider_unavailable'
			}
		});
		expect(events[1]).toBe('[DONE]');
		expect(result.text).not.toMatch(/unauthori[sz]ed|access denied|forbidden/i);
	});

	test('cold chat and project links retain route and data after session recovery', async ({
		context
	}) => {
		const owner = await context.newPage();
		await owner.goto('/login');
		await owner.getByLabel(/email/i).fill(TEST_EMAIL);
		await owner.locator('#password').fill(TEST_PASSWORD);
		const login = owner.waitForResponse(
			(r) => r.url().includes('/api/auth/login') && r.status() === 200
		);
		await owner.getByRole('button', { name: /sign in/i }).click();
		const { accessToken, csrfToken } = await (await login).json();
		const ids = await owner.evaluate(
			async ({ token, csrf }) => {
				const headers = {
					'Content-Type': 'application/json',
					Authorization: `Bearer ${token}`,
					'X-CSRF-Token': csrf
				};
				const thread = await fetch('/api/threads', {
					method: 'POST',
					headers,
					body: JSON.stringify({ title: 'Cold route thread' })
				});
				const project = await fetch('/api/projects', {
					method: 'POST',
					headers,
					body: JSON.stringify({ name: 'Cold route project' })
				});
				if (!thread.ok || !project.ok)
					throw new Error(`Fixture creation failed: ${thread.status}, ${project.status}`);
				return {
					threadId: (await thread.json()).id as string,
					projectId: (await project.json()).id as string
				};
			},
			{ token: accessToken as string, csrf: csrfToken as string }
		);
		await owner.close();

		for (const [path, label] of [
			[`/chat/${ids.threadId}`, 'Cold route thread'],
			[`/projects/${ids.projectId}`, 'Cold route project']
		]) {
			const cold = await context.newPage();
			const loaded = cold.waitForResponse(
				(r) =>
					r.url().includes('/api/') &&
					r.url().includes(path.split('/').at(-1)!) &&
					r.status() === 200
			);
			await cold.goto(path);
			await loaded;
			await expect(cold).toHaveURL(new RegExp(`${path}$`));
			await expect(cold.getByText(label).first()).toBeVisible({ timeout: 30_000 });
			await cold.close();
		}
	});
	test('SPA loads without CSP violations', async ({ page }) => {
		// Collect console errors — CSP violations appear as error-level console messages.
		const cspViolations: string[] = [];
		page.on('console', (msg) => {
			if (msg.type() === 'error' && msg.text().includes('Content Security Policy')) {
				cspViolations.push(msg.text());
			}
		});

		// Also collect page errors (CSP can cause script loading failures).
		const pageErrors: string[] = [];
		page.on('pageerror', (err) => pageErrors.push(err.message));

		await page.goto('/');

		// Wait for the app to fully bootstrap — either the login page or main UI.
		await expect(page.getByText(/sign in|your workspace/i).first()).toBeVisible({
			timeout: 30_000
		});

		expect(cspViolations).toHaveLength(0);
		expect(pageErrors).toHaveLength(0);
	});

	test('login flow works with HttpOnly cookie-based auth', async ({ page }) => {
		await page.goto('/login');
		await expect(page.getByText(/sign in/i).first()).toBeVisible({ timeout: 30_000 });

		// Fill login form
		await page.getByLabel(/email/i).fill(TEST_EMAIL);
		await page.locator('#password').fill(TEST_PASSWORD);
		await page.getByRole('button', { name: /sign in/i }).click();

		// After successful login, the app redirects to the main page.
		// The refresh token is in an HttpOnly cookie — invisible to JS.
		await expect(page.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});

		// Verify the app is authenticated: the sidebar should show the sign out button.
		await expect(page.locator('button[aria-label="Sign out"]')).toBeVisible();

		// Verify HttpOnly cookie is NOT accessible from JS (proves HttpOnly flag works).
		const cookieFromJs = await page.evaluate(() => document.cookie);
		expect(cookieFromJs).not.toContain('nyravio_rt');

		// Mandatory cookie attribute verification via Playwright's
		// privileged CDP API (not accessible from page JS). The cookie MUST
		// exist after successful login — a conditional check would silently
		// pass when the server fails to set the cookie.
		const cookies = await page.context().cookies();
		const rtCookie = cookies.find((c) => c.name === 'nyravio_rt');
		expect(rtCookie).toBeDefined();
		expect(rtCookie!.httpOnly).toBe(true);
		expect(rtCookie!.path).toBe('/api/auth');
		expect(rtCookie!.sameSite).toBe('Lax');
		// Backend sets secure-cookies: true regardless of protocol
		// (IdentityProperties default). Verify the flag is always set.
		expect(rtCookie!.secure).toBe(true);
	});

	test('CSRF token is required for mutating API operations', async ({ page }) => {
		// Login via the browser — sets HttpOnly auth cookies and returns
		// accessToken + csrfToken in the JSON response body.
		await page.goto('/login');
		await expect(page.getByText(/sign in/i).first()).toBeVisible({ timeout: 30_000 });
		await page.getByLabel(/email/i).fill(TEST_EMAIL);
		await page.locator('#password').fill(TEST_PASSWORD);

		// Capture the login response to extract tokens for direct API calls.
		const loginResponsePromise = page.waitForResponse(
			(r) => r.url().includes('/api/auth/login') && r.status() === 200
		);
		await page.getByRole('button', { name: /sign in/i }).click();
		const loginResponse = await loginResponsePromise;
		const loginBody = await loginResponse.json();
		const accessToken = loginBody.accessToken as string;
		const csrfToken = loginBody.csrfToken as string;

		await expect(page.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});
		expect(accessToken).toBeTruthy();
		expect(csrfToken).toBeTruthy();

		// Mutating POST with valid CSRF token → must succeed.
		const withCsrf = await page.evaluate(
			async ({ token, csrf }) => {
				const res = await fetch('/api/threads', {
					method: 'POST',
					headers: {
						'Content-Type': 'application/json',
						Authorization: `Bearer ${token}`,
						'X-CSRF-Token': csrf
					},
					body: JSON.stringify({ title: 'csrf-verify' })
				});
				return res.status;
			},
			{ token: accessToken, csrf: csrfToken }
		);
		expect(withCsrf).toBeGreaterThanOrEqual(200);
		expect(withCsrf).toBeLessThan(300);

		// Same POST without CSRF token or X-Requested-With → must be rejected.
		const withoutCsrf = await page.evaluate(
			async ({ token }) => {
				const res = await fetch('/api/threads', {
					method: 'POST',
					headers: {
						'Content-Type': 'application/json',
						Authorization: `Bearer ${token}`
					},
					body: JSON.stringify({ title: 'csrf-verify-no-token' })
				});
				return res.status;
			},
			{ token: accessToken }
		);
		expect(withoutCsrf).toBe(403);
	});

	test('logout clears session and redirects to login', async ({ page }) => {
		await page.goto('/login');
		await expect(page.getByText(/sign in/i).first()).toBeVisible({ timeout: 30_000 });
		await page.getByLabel(/email/i).fill(TEST_EMAIL);
		await page.locator('#password').fill(TEST_PASSWORD);
		await page.getByRole('button', { name: /sign in/i }).click();
		await expect(page.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});

		const signOutButton = page.locator('button[aria-label="Sign out"]');
		await expect(signOutButton).toBeVisible({ timeout: 10_000 });

		// Backend returns 204 No Content for logout.
		const [logoutResponse] = await Promise.all([
			page.waitForResponse((r) => r.url().includes('/api/auth/logout'), { timeout: 30_000 }),
			signOutButton.click()
		]);
		expect(logoutResponse.status()).toBe(204);

		await expect(page).toHaveURL(/\/login/, { timeout: 15_000 });
		await expect(page.getByText(/sign in/i).first()).toBeVisible({ timeout: 15_000 });

		// Verify the refresh cookie was cleared by the server's
		// Set-Cookie response (Max-Age=0 or Expires in the past).
		const postLogoutCookies = await page.context().cookies();
		const postLogoutRt = postLogoutCookies.find((c) => c.name === 'nyravio_rt');
		expect(postLogoutRt).toBeUndefined();

		// Verify session is fully revoked: reload must NOT silently
		// re-authenticate — the user should remain on the login page.
		await page.reload();
		await expect(page.getByText(/sign in/i).first()).toBeVisible({ timeout: 15_000 });
	});

	test('second tab recovers authenticated session via shared cookie', async ({ context }) => {
		const tab1 = await context.newPage();
		const tab2 = await context.newPage();

		const errors: string[] = [];
		tab1.on('pageerror', (err) => errors.push(`tab1: ${err.message}`));
		tab2.on('pageerror', (err) => errors.push(`tab2: ${err.message}`));

		// Login in tab 1 — this sets the HttpOnly refresh cookie.
		await tab1.goto('/login');
		await expect(tab1.getByText(/sign in/i).first()).toBeVisible({ timeout: 30_000 });
		await tab1.getByLabel(/email/i).fill(TEST_EMAIL);
		await tab1.locator('#password').fill(TEST_PASSWORD);
		await tab1.getByRole('button', { name: /sign in/i }).click();
		await expect(tab1.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});

		// Tab 2 navigates after tab 1 is authenticated. It shares the same
		// browser context (cookies, BroadcastChannel) and should bootstrap
		// an authenticated session via the shared HttpOnly refresh cookie
		// without requiring a separate login.
		await tab2.goto('/');
		await expect(tab2.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});

		expect(errors).toHaveLength(0);
	});

	test('cross-tab logout propagation: tab 2 detects tab 1 logout', async ({ context }) => {
		const tab1 = await context.newPage();
		const tab2 = await context.newPage();

		// Login in tab 1
		await tab1.goto('/login');
		await expect(tab1.getByText(/sign in/i).first()).toBeVisible({ timeout: 30_000 });
		await tab1.getByLabel(/email/i).fill(TEST_EMAIL);
		await tab1.locator('#password').fill(TEST_PASSWORD);
		await tab1.getByRole('button', { name: /sign in/i }).click();
		await expect(tab1.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});

		// Tab 2 authenticates via shared cookie
		await tab2.goto('/');
		await expect(tab2.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});

		// Tab 1 logs out — this clears the cookie, broadcasts logout intent,
		// and advances the shared revision via localStorage.
		const signOutButton = tab1.locator('button[aria-label="Sign out"]');
		await expect(signOutButton).toBeVisible({ timeout: 10_000 });
		await Promise.all([
			tab1.waitForResponse((r) => r.url().includes('/api/auth/logout'), { timeout: 30_000 }),
			signOutButton.click()
		]);
		await expect(tab1).toHaveURL(/\/login/, { timeout: 15_000 });

		// Tab 2 should detect the logout via BroadcastChannel + storage event
		// and show session expired state (redirected to login or error banner).
		await expect(tab2.getByText(/sign in|session expired|session ended/i).first()).toBeVisible({
			timeout: 15_000
		});
	});

	test('revoked credentials are rejected after logout', async ({ page }) => {
		// Login and capture tokens from the response body.
		await page.goto('/login');
		await expect(page.getByText(/sign in/i).first()).toBeVisible({ timeout: 30_000 });
		await page.getByLabel(/email/i).fill(TEST_EMAIL);
		await page.locator('#password').fill(TEST_PASSWORD);

		const loginResponsePromise = page.waitForResponse(
			(r) => r.url().includes('/api/auth/login') && r.status() === 200
		);
		await page.getByRole('button', { name: /sign in/i }).click();
		const loginResponse = await loginResponsePromise;
		const loginBody = await loginResponse.json();
		const accessToken = loginBody.accessToken as string;
		const csrfToken = loginBody.csrfToken as string;

		await expect(page.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});
		expect(accessToken).toBeTruthy();

		// Verify the token works before logout.
		const preLogoutStatus = await page.evaluate(
			async ({ token, csrf }) => {
				const res = await fetch('/api/threads', {
					method: 'POST',
					headers: {
						'Content-Type': 'application/json',
						Authorization: `Bearer ${token}`,
						'X-CSRF-Token': csrf
					},
					body: JSON.stringify({ title: 'pre-logout-verify' })
				});
				return res.status;
			},
			{ token: accessToken, csrf: csrfToken }
		);
		expect(preLogoutStatus).toBeGreaterThanOrEqual(200);
		expect(preLogoutStatus).toBeLessThan(300);

		// Logout — server revokes the session and its tokens.
		const signOutButton = page.locator('button[aria-label="Sign out"]');
		await expect(signOutButton).toBeVisible({ timeout: 10_000 });
		await Promise.all([
			page.waitForResponse((r) => r.url().includes('/api/auth/logout'), { timeout: 30_000 }),
			signOutButton.click()
		]);
		await expect(page).toHaveURL(/\/login/, { timeout: 15_000 });

		// Replay the old access token — the server must reject it.
		// Use a fresh page context to avoid any cached state.
		const replayStatus = await page.evaluate(
			async ({ token, csrf }) => {
				const res = await fetch('/api/threads', {
					method: 'POST',
					headers: {
						'Content-Type': 'application/json',
						Authorization: `Bearer ${token}`,
						'X-CSRF-Token': csrf
					},
					body: JSON.stringify({ title: 'replay-after-logout' })
				});
				return res.status;
			},
			{ token: accessToken, csrf: csrfToken }
		);
		expect(replayStatus).toBe(401);
	});

	test('sandbox runtime enforces CSP isolation and opaque origin', async ({ page }) => {
		// Collect errors before navigation.
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		// Fetch the sandbox runtime document and inspect its HTTP headers.
		// This verifies the backend's dedicated security filter chain for
		// /_sandbox/runtime.html serves the correct isolation CSP.
		const response = await page.goto('/_sandbox/runtime.html');
		expect(response).not.toBeNull();
		expect(response!.status()).toBe(200);

		const cspHeader =
			response!.headers()['content-security-policy'] ??
			response!.headers()['Content-Security-Policy'] ??
			'';
		expect(cspHeader).toBeTruthy();

		// Strict directive matching — reject allow-same-origin.
		// 'sandbox allow-scripts' must appear without allow-same-origin, otherwise
		// the sandbox has access to the parent's origin and all its cookies/storage.
		expect(cspHeader).toMatch(/sandbox\s+allow-scripts/);
		expect(cspHeader).not.toContain('allow-same-origin');
		// default-src 'none' — no network, no inline styles by default.
		expect(cspHeader).toContain("default-src 'none'");
		// connect-src 'none' — blocks fetch, XHR, WebSocket, EventSource.
		expect(cspHeader).toContain("connect-src 'none'");

		// Wait for the runtime script to execute fully.
		await page.waitForFunction(() => document.readyState === 'complete');

		// Verify actual opaque-origin isolation — the sandbox
		// directive creates an opaque origin that blocks storage access.
		// localStorage.getItem() must throw SecurityError, proving the
		// sandbox enforcement goes beyond just HTTP headers.
		const storageBlocked = await page.evaluate(() => {
			try {
				localStorage.getItem('test');
				return false; // No error — sandbox not effective
			} catch {
				return true; // SecurityError — sandbox working
			}
		});
		expect(storageBlocked).toBe(true);

		// Verify the inline runtime script executed without CSP violations.
		expect(errors).toHaveLength(0);
	});

	test('concurrent tabs both recover session via shared cookie', async ({ context }) => {
		const tab1 = await context.newPage();

		// Login in tab 1 — establishes the HttpOnly refresh cookie.
		await tab1.goto('/login');
		await expect(tab1.getByText(/sign in/i).first()).toBeVisible({ timeout: 30_000 });
		await tab1.getByLabel(/email/i).fill(TEST_EMAIL);
		await tab1.locator('#password').fill(TEST_PASSWORD);
		await tab1.getByRole('button', { name: /sign in/i }).click();
		await expect(tab1.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});

		// Open two fresh tabs simultaneously — both use the shared cookie
		// to bootstrap an authenticated session. This exercises the
		// concurrent refresh/BroadcastChannel coordination path against
		// the real backend.
		const tab2 = await context.newPage();
		const tab3 = await context.newPage();

		const errors: string[] = [];
		tab2.on('pageerror', (err) => errors.push(`tab2: ${err.message}`));
		tab3.on('pageerror', (err) => errors.push(`tab3: ${err.message}`));

		// Navigate both tabs concurrently.
		await Promise.all([tab2.goto('/'), tab3.goto('/')]);

		// Both tabs should authenticate successfully.
		await expect(tab2.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});
		await expect(tab3.getByRole('region', { name: 'Message composer' })).toBeVisible({
			timeout: 30_000
		});

		expect(errors).toHaveLength(0);
	});
});
