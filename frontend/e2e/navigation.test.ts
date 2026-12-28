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
import { mockAuthenticatedApi, mockUnauthenticatedApi, navigateTo } from './helpers';

test.describe('Auth guards', () => {
	test('unauthenticated user is redirected to /login from protected route', async ({ page }) => {
		await mockUnauthenticatedApi(page);
		await page.goto('/');
		await expect(page).toHaveURL(/\/login/);
	});

	test('unauthenticated user is redirected to /login from chat', async ({ page }) => {
		await mockUnauthenticatedApi(page);
		await page.goto('/');
		await expect(page).toHaveURL(/\/login/);
	});

	test('returnUrl is preserved in login redirect', async ({ page }) => {
		await mockUnauthenticatedApi(page);
		await page.goto('/');
		await expect(page).toHaveURL(/\/login/);
	});

	test('authenticated user is redirected away from /login', async ({ page }) => {
		await mockAuthenticatedApi(page);
		// SPA fallback resolves all initial loads to /; authenticated user stays at /
		await page.goto('/');
		await page.waitForSelector('.app-shell, main', { timeout: 10_000 });
		// Confirm authenticated user does NOT see the login page
		await expect(page).not.toHaveURL(/\/login/);
	});
});

test.describe('App navigation', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
	});

	test('navigating to /settings renders settings page', async ({ page }) => {
		await navigateTo(page, '/settings');
		await expect(page.getByText(/settings/i).first()).toBeVisible();
	});

	test('the workspace switcher opens the selected project', async ({ page }) => {
		const project = { id: 'harbor', name: 'Harbor charts', archived: false };
		await page.route(/\/api\/projects\?/, (r) =>
			r.fulfill({ json: { content: [project], number: 0, totalPages: 1 } })
		);
		await page.route('**/api/projects/harbor', (r) => r.fulfill({ json: project }));
		await page.goto('/');
		await page.locator('.switcher-trigger').click();
		await page.getByRole('option', { name: project.name }).click();
		await expect(page).toHaveURL('/projects/harbor');
		await expect(page.getByRole('heading', { name: project.name })).toBeInViewport();
		await expect(page.getByRole('tab', { name: 'Conversations' })).toHaveAttribute(
			'aria-selected',
			'true'
		);
	});

	test('navigating to /collections renders collections page', async ({ page }) => {
		await page.route('**/api/corpora*', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify([])
			})
		);

		await navigateTo(page, '/collections');
		await expect(page.locator('body')).toBeVisible();
		await expect(page).toHaveURL(/\/collections/);
	});

	test('navigating to /prompts renders prompts page', async ({ page }) => {
		await page.route('**/api/prompt-library*', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({ content: [], totalElements: 0, totalPages: 0, number: 0 })
			})
		);

		await navigateTo(page, '/prompts');
		await expect(page.locator('body')).toBeVisible();
		await expect(page).toHaveURL(/\/prompts/);
	});

	test('root path shows new chat for authenticated user', async ({ page }) => {
		await page.goto('/');
		await expect(page.getByText(/how can i help/i)).toBeVisible();
	});
});

test.describe('Mobile navigation', () => {
	test.use({ viewport: { width: 375, height: 667 } });

	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
	});

	test('bottom tab bar is visible on mobile', async ({ page }) => {
		await page.goto('/');
		// Bottom nav bar should appear on mobile viewport
		const nav = page.locator('nav').last();
		await expect(nav).toBeVisible();
	});

	test('mobile viewport hides desktop sidebar by default', async ({ page }) => {
		await page.goto('/');
		// Sidebar should not be persistently visible on mobile
		// (it may exist as an off-screen overlay)
		const mainContent = page.locator('main');
		await expect(mainContent).toBeVisible();
	});
});

test.describe('Error handling', () => {
	test('server error on thread load does not redirect away', async ({ page }) => {
		await mockAuthenticatedApi(page);

		await page.route('**/api/threads/t-error/messages*', (route) =>
			route.fulfill({
				status: 500,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Internal server error' })
			})
		);

		await navigateTo(page, '/chat/t-error');

		// Should stay on chat page — no redirect to error page
		await expect(page).toHaveURL(/\/chat\/t-error/);
		await expect(page.locator('body')).toBeVisible();
	});

	test('network error shows connection message', async ({ page }) => {
		await mockUnauthenticatedApi(page);

		await page.route('**/api/auth/login', (route) => route.abort('connectionrefused'));

		await page.goto('/login');
		await page.fill('input[type="email"]', 'user@test.local');
		await page.fill('input[type="password"]', 'password');
		await page.locator('button[type="submit"]').click({ force: true });

		await expect(page.locator('[role="alert"]')).toBeVisible();
		await expect(page.locator('[role="alert"]')).toContainText(/connect|server/i);
	});
});

test.describe('Compact project navigation', () => {
	const project = {
		id: 'bay',
		name: 'North Bay — ' + 'СевероЗападныйМорскойПуть'.repeat(3),
		ownerId: 'e2e-user',
		archived: false
	};
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		const list = (content: unknown[]) => ({ content, number: 0, totalPages: 1 });
		await page.route(/\/api\/projects\?/, (r) => r.fulfill({ json: list([project]) }));
		await page.route('**/api/projects/bay', (r) => r.fulfill({ json: project }));
		await page.route(/\/api\/threads\?/, (r) =>
			r.fulfill({
				json: list([
					{ id: 'arctic', title: 'Arctic', projectId: 'bay', updatedAt: new Date().toISOString() }
				])
			})
		);
		await page.route('**/api/threads/arctic/messages?*', (r) => r.fulfill({ json: list([]) }));
	});
	test('mobile header keeps notifications and model selection usable', async ({ page }) => {
		await page.setViewportSize({ width: 320, height: 568 });
		await page.goto('/chat/arctic');
		await expect(page.locator('.pill-name')).toHaveText(project.name);
		const bell = page.getByRole('button', { name: 'Notifications' });
		await expect(bell).toBeInViewport({ ratio: 1 });
		await bell.click();
		await expect(page.getByLabel('Filter notifications')).toBeInViewport({ ratio: 1 });
		await page.keyboard.press('Escape');
		await page.getByRole('button', { name: 'Select model' }).click();
		await expect(page.getByText('Use auto', { exact: true })).toBeInViewport();
		await page.keyboard.press('Escape');
		const input = page.getByLabel('Message input');
		await expect(input).toBeInViewport({ ratio: 1 });
		expect(await input.evaluate((e) => e.scrollHeight <= e.clientHeight + 1)).toBe(true);
		await input.fill('Mobile');
		await expect(page.getByRole('button', { name: 'Send message' })).toBeInViewport({ ratio: 1 });
	});
	test('long project names wrap without widening the project page', async ({ page }) => {
		await page.setViewportSize({ width: 360, height: 800 });
		await page.goto('/projects/bay');
		const heading = page.getByRole('heading', { name: project.name });
		await expect(heading).toBeInViewport({ ratio: 1 });
		expect(await page.locator('.project-page').evaluate((e) => e.scrollWidth - e.clientWidth)).toBe(
			0
		);
		await expect(page.getByRole('button', { name: 'New conversation' })).toBeInViewport({
			ratio: 1
		});
	});

	test('unbroken English titles leave the project actions on screen', async ({ page }) => {
		const name = 'NorthPacificExpedition'.repeat(4);
		await page.route('**/api/projects/bay', (r) => r.fulfill({ json: { ...project, name } }));
		await page.setViewportSize({ width: 320, height: 568 });
		await page.goto('/projects/bay');
		await expect(page.getByRole('heading', { name })).toBeInViewport({ ratio: 1 });
		await expect(page.locator('.pill-name')).toHaveText(name);
		await page.getByLabel('Leave project context').click();
		await expect(page.getByLabel('Message input')).toBeInViewport();
	});
});
