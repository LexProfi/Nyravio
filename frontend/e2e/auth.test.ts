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
import { mockSetupRequiredApi, mockUnauthenticatedApi } from './helpers';

test.describe('Login page', () => {
	test.beforeEach(async ({ page }) => {
		await mockUnauthenticatedApi(page);
	});

	test('renders email and password fields with sign-in button', async ({ page }) => {
		await page.goto('/login');
		await expect(page.locator('input[type="email"]')).toBeVisible();
		await expect(page.locator('input[type="password"]')).toBeVisible();
		await expect(page.locator('button[type="submit"]')).toBeVisible();
		await expect(page.locator('button[type="submit"]')).toHaveText(/sign in/i);
	});

	test('email field is autofocused', async ({ page }) => {
		await page.goto('/login');
		await expect(page.locator('input[type="email"]')).toBeFocused();
	});

	test('forgot password link navigates to reset page', async ({ page }) => {
		await page.goto('/login');
		await page.locator('a[href="/forgot-password"]').click({ force: true });
		await expect(page).toHaveURL(/\/forgot-password/);
	});

	test('shows error on invalid credentials', async ({ page }) => {
		await page.route('**/api/auth/login', (route) =>
			route.fulfill({
				status: 401,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Invalid credentials' })
			})
		);

		await page.goto('/login');
		await page.fill('input[type="email"]', 'bad@test.local');
		await page.fill('input[type="password"]', 'wrongpass');
		await page.locator('button[type="submit"]').click({ force: true });

		await expect(page.locator('[role="alert"]')).toBeVisible();
		await expect(page.locator('[role="alert"]')).toContainText(/invalid/i);
	});

	test('shows rate limit message on 429', async ({ page }) => {
		await page.route('**/api/auth/login', (route) =>
			route.fulfill({
				status: 429,
				contentType: 'application/json',
				headers: { 'Retry-After': '30' },
				body: JSON.stringify({ message: 'Too many attempts' })
			})
		);

		await page.goto('/login');
		await page.fill('input[type="email"]', 'user@test.local');
		await page.fill('input[type="password"]', 'password');
		await page.locator('button[type="submit"]').click({ force: true });

		await expect(page.locator('[role="alert"]')).toBeVisible();
		await expect(page.locator('[role="alert"]')).toContainText(/too many|wait/i);
	});

	async function loginAndExpectHome(page: import('@playwright/test').Page) {
		await page.route('**/api/auth/login', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					accessToken: 'test-token',
					refreshToken: 'test-refresh',
					expiresIn: 3600,
					userId: 'user-1',
					displayName: 'Test User',
					email: 'user@test.local',
					role: 'USER'
				})
			})
		);

		// Mock the app-shell endpoints for post-login redirect
		await page.route('**/api/threads', (route) =>
			route.fulfill({ status: 200, contentType: 'application/json', body: '[]' })
		);
		await page.route('**/api/models', (route) =>
			route.fulfill({ status: 200, contentType: 'application/json', body: '[]' })
		);
		await page.route('**/api/preferences', (route) =>
			route.fulfill({ status: 200, contentType: 'application/json', body: '{}' })
		);
		await page.route('**/api/projects', (route) =>
			route.fulfill({ status: 200, contentType: 'application/json', body: '[]' })
		);
		await page.route('**/api/events/**', (route) =>
			route.fulfill({ status: 200, contentType: 'text/event-stream', body: 'retry: 30000\n\n' })
		);

		await page.goto('/login');
		await page.fill('input[type="email"]', 'user@test.local');
		await page.fill('input[type="password"]', 'correctpassword');
		await page.locator('button[type="submit"]').click({ force: true });

		await expect(page).not.toHaveURL(/\/(login|setup)/);
	}

	test('successful login redirects to home', async ({ page }) => {
		await loginAndExpectHome(page);
	});

	test('login works with blocked storage and no cross-tab APIs', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (error) => errors.push(error.message));
		await page.addInitScript(() => {
			for (const key of ['localStorage', 'sessionStorage']) {
				Object.defineProperty(window, key, {
					get() {
						throw new DOMException('Unavailable', 'SecurityError');
					}
				});
			}
			Object.defineProperty(window, 'BroadcastChannel', { value: undefined });
			Object.defineProperty(navigator, 'locks', { value: undefined });
		});
		await loginAndExpectHome(page);
		await expect(page.locator('body')).not.toHaveText('');
		expect(errors).toEqual([]);
	});

	test('redirects to /setup when setup is required', async ({ page }) => {
		await mockSetupRequiredApi(page);
		await page.goto('/login');
		await expect(page).toHaveURL(/\/setup/);
	});
});

test.describe('Setup page', () => {
	test.beforeEach(async ({ page }) => {
		await mockSetupRequiredApi(page);
	});

	test('renders setup form fields', async ({ page }) => {
		await page.goto('/setup');
		await expect(page.locator('input[autocomplete="name"]')).toBeVisible();
		await expect(page.locator('input[type="email"]')).toBeVisible();
		await expect(page.locator('input[autocomplete="new-password"]').first()).toBeVisible();
		await expect(page.locator('button[type="submit"]')).toHaveText(/create account/i);
	});

	test('submit is disabled with empty fields', async ({ page }) => {
		await page.goto('/setup');
		const submitBtn = page.locator('button[type="submit"]');
		await expect(submitBtn).toBeDisabled();
	});

	test('validates password length', async ({ page }) => {
		await page.goto('/setup');
		await page.fill('input[autocomplete="name"]', 'Test Admin');
		await page.fill('input[type="email"]', 'admin@test.local');

		const passwordFields = page.locator('input[autocomplete="new-password"]');
		await passwordFields.first().fill('short');
		await passwordFields.nth(1).fill('short');

		// Submit should remain disabled due to password length
		await expect(page.locator('button[type="submit"]')).toBeDisabled();
	});

	test('validates password confirmation match', async ({ page }) => {
		await page.goto('/setup');
		await page.fill('input[autocomplete="name"]', 'Test Admin');
		await page.fill('input[type="email"]', 'admin@test.local');

		const passwordFields = page.locator('input[autocomplete="new-password"]');
		await passwordFields.first().fill('goodpassword123');
		await passwordFields.nth(1).fill('differentpassword');

		await expect(page.locator('button[type="submit"]')).toBeDisabled();
	});

	test('successful setup redirects to home', async ({ page }) => {
		await page.route('**/api/setup', (route) =>
			route.fulfill({
				status: 201,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Setup complete' })
			})
		);
		await page.route('**/api/auth/refresh', (route) =>
			route.fulfill({ status: 401, contentType: 'application/json', body: '{}' })
		);

		await page.goto('/setup');
		await page.fill('input[autocomplete="name"]', 'Admin User');
		await page.fill('input[type="email"]', 'admin@test.local');

		const passwordFields = page.locator('input[autocomplete="new-password"]');
		await passwordFields.first().fill('securepassword123');
		await passwordFields.nth(1).fill('securepassword123');

		await page.locator('button[type="submit"]').click({ force: true });

		// Should redirect to / or /login after setup
		await expect(page).not.toHaveURL(/\/setup/);
	});

	test('shows error on 403 (network restriction)', async ({ page }) => {
		await page.route('**/api/setup', (route) =>
			route.fulfill({
				status: 403,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Setup access restricted' })
			})
		);

		await page.goto('/setup');
		await page.fill('input[autocomplete="name"]', 'Admin');
		await page.fill('input[type="email"]', 'admin@test.local');

		const passwordFields = page.locator('input[autocomplete="new-password"]');
		await passwordFields.first().fill('securepassword123');
		await passwordFields.nth(1).fill('securepassword123');

		await page.locator('button[type="submit"]').click({ force: true });

		await expect(page.locator('[role="alert"]')).toBeVisible();
		await expect(page.locator('[role="alert"]')).toContainText(/restricted|trusted/i);
	});

	test('redirects to /login when setup not required', async ({ page }) => {
		await mockUnauthenticatedApi(page);
		await page.goto('/setup');
		await expect(page).toHaveURL(/\/login/);
	});
});

test.describe('Forgot password page', () => {
	test.beforeEach(async ({ page }) => {
		await mockUnauthenticatedApi(page);
	});

	test('renders email input and submit button', async ({ page }) => {
		await page.goto('/forgot-password');
		await expect(page.locator('input[type="email"]')).toBeVisible();
		await expect(page.locator('button[type="submit"]')).toHaveText(/send reset link/i);
	});

	test('back link returns to login', async ({ page }) => {
		await page.goto('/forgot-password');
		await page.locator('a[href="/login"]').click({ force: true });
		await expect(page).toHaveURL(/\/login/);
	});

	test('shows confirmation after submit', async ({ page }) => {
		await page.route('**/api/auth/password-reset/request', (route) =>
			route.fulfill({ status: 200, contentType: 'application/json', body: '{}' })
		);

		await page.goto('/forgot-password');
		await page.fill('input[type="email"]', 'user@test.local');
		await page.locator('button[type="submit"]').click({ force: true });

		await expect(page.getByText(/check your email/i)).toBeVisible();
	});

	test('shows error when service unavailable', async ({ page }) => {
		await page.route('**/api/auth/password-reset/request', (route) =>
			route.fulfill({
				status: 503,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Password reset not configured' })
			})
		);

		await page.goto('/forgot-password');
		await page.fill('input[type="email"]', 'user@test.local');
		await page.locator('button[type="submit"]').click({ force: true });

		await expect(page.locator('[role="alert"]')).toBeVisible();
		await expect(page.locator('[role="alert"]')).toContainText(/not configured|administrator/i);
	});
});

for (const path of ['/login', '/setup']) {
	test(`brand and heading stay centered on one line at ${path}`, async ({ page }) => {
		if (path === '/login') await mockUnauthenticatedApi(page);
		else await mockSetupRequiredApi(page);
		await page.goto(path);
		const heading = page.getByRole('heading', { name: /Nyravio/ });
		await expect(heading).toBeVisible();
		for (const width of [1920, 390, 320]) {
			await page.setViewportSize({ width, height: 844 });
			const offsets = await heading.evaluate((h) => {
				const logo = h.querySelector('svg')!.getBoundingClientRect();
				const label = h.querySelector('span')!;
				const range = document.createRange();
				range.selectNodeContents(label);
				const text = label.getBoundingClientRect();
				return {
					lines: range.getClientRects().length,
					vertical: Math.abs(logo.top + logo.height / 2 - text.top - text.height / 2),
					center: Math.abs((logo.left + text.right - innerWidth) / 2)
				};
			});
			expect(offsets.lines).toBe(1);
			expect(offsets.vertical).toBeLessThan(1);
			expect(offsets.center).toBeLessThan(1);
		}
	});
}
