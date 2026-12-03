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
 * Production browser verification tests (AUD-R17-06, AUD-R18-04/05).
 *
 * These tests run against a real Docker deployment (Spring backend + PostgreSQL).
 * They verify security properties that curl-based smoke tests cannot:
 * - SPA bootstrap under CSP (no console violations)
 * - HttpOnly cookie jar: JS invisibility + cookie attributes (HttpOnly, Path, SameSite)
 * - CSRF enforcement: real API mutation with/without X-CSRF-Token header
 * - Logout: server response timing + redirect (diagnostic Promise.all pattern)
 * - Cross-tab session recovery via shared HttpOnly cookie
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

test.describe('Production browser security verification', () => {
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
		await expect(page.getByText(/sign in|how can i help/i).first()).toBeVisible({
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
		await expect(page.getByText(/how can i help/i)).toBeVisible({ timeout: 30_000 });

		// Verify the app is authenticated: the sidebar should show the sign out button.
		await expect(page.locator('button[aria-label="Sign out"]')).toBeVisible();

		// Verify HttpOnly cookie is NOT accessible from JS (proves HttpOnly flag works).
		const cookieFromJs = await page.evaluate(() => document.cookie);
		expect(cookieFromJs).not.toContain('nyravio_rt');

		// AUD-R19-06: Mandatory cookie attribute verification via Playwright's
		// privileged CDP API (not accessible from page JS). The cookie MUST
		// exist after successful login — a conditional check would silently
		// pass when the server fails to set the cookie.
		const cookies = await page.context().cookies();
		const rtCookie = cookies.find((c) => c.name === 'nyravio_rt');
		expect(rtCookie).toBeDefined();
		expect(rtCookie!.httpOnly).toBe(true);
		expect(rtCookie!.path).toBe('/api/auth');
		expect(rtCookie!.sameSite).toBe('Lax');
	});

	test('CSRF token is required for mutating API operations (AUD-R18-05)', async ({ page }) => {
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

		await expect(page.getByText(/how can i help/i)).toBeVisible({ timeout: 30_000 });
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

	test('logout clears session and redirects to login (AUD-R19-01)', async ({ page }) => {
		await page.goto('/login');
		await expect(page.getByText(/sign in/i).first()).toBeVisible({ timeout: 30_000 });
		await page.getByLabel(/email/i).fill(TEST_EMAIL);
		await page.locator('#password').fill(TEST_PASSWORD);
		await page.getByRole('button', { name: /sign in/i }).click();
		await expect(page.getByText(/how can i help/i)).toBeVisible({ timeout: 30_000 });

		const signOutButton = page.locator('button[aria-label="Sign out"]');
		await expect(signOutButton).toBeVisible({ timeout: 10_000 });

		// AUD-R19-02: Backend returns 204 No Content (AuthController.java:491).
		const [logoutResponse] = await Promise.all([
			page.waitForResponse((r) => r.url().includes('/api/auth/logout'), { timeout: 30_000 }),
			signOutButton.click()
		]);
		expect(logoutResponse.status()).toBe(204);

		await expect(page).toHaveURL(/\/login/, { timeout: 15_000 });
		await expect(page.getByText(/sign in/i).first()).toBeVisible({ timeout: 15_000 });

		// AUD-R19-06: Verify the refresh cookie was cleared by the server's
		// Set-Cookie response (Max-Age=0 or Expires in the past).
		const postLogoutCookies = await page.context().cookies();
		const postLogoutRt = postLogoutCookies.find((c) => c.name === 'nyravio_rt');
		expect(postLogoutRt).toBeUndefined();

		// Verify session is fully revoked: reload must NOT silently
		// re-authenticate — the user should remain on the login page.
		await page.reload();
		await expect(page.getByText(/sign in/i).first()).toBeVisible({ timeout: 15_000 });
	});

	test('second tab recovers authenticated session via shared cookie (AUD-R18-05)', async ({
		context
	}) => {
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
		await expect(tab1.getByText(/how can i help/i)).toBeVisible({ timeout: 30_000 });

		// Tab 2 navigates after tab 1 is authenticated. It shares the same
		// browser context (cookies, BroadcastChannel) and should bootstrap
		// an authenticated session via the shared HttpOnly refresh cookie
		// without requiring a separate login.
		await tab2.goto('/');
		await expect(tab2.getByText(/how can i help/i)).toBeVisible({ timeout: 30_000 });

		expect(errors).toHaveLength(0);
	});

	test('cross-tab logout propagation: tab 2 detects tab 1 logout (AUD-R21-05)', async ({
		context
	}) => {
		const tab1 = await context.newPage();
		const tab2 = await context.newPage();

		// Login in tab 1
		await tab1.goto('/login');
		await expect(tab1.getByText(/sign in/i).first()).toBeVisible({ timeout: 30_000 });
		await tab1.getByLabel(/email/i).fill(TEST_EMAIL);
		await tab1.locator('#password').fill(TEST_PASSWORD);
		await tab1.getByRole('button', { name: /sign in/i }).click();
		await expect(tab1.getByText(/how can i help/i)).toBeVisible({ timeout: 30_000 });

		// Tab 2 authenticates via shared cookie
		await tab2.goto('/');
		await expect(tab2.getByText(/how can i help/i)).toBeVisible({ timeout: 30_000 });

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
});
