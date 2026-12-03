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
import { mockAuthenticatedApi } from './helpers';

/**
 * Multi-tab authentication tests (AUD-R15-05).
 *
 * These tests verify cross-tab auth coordination using real
 * BroadcastChannel and Web Locks APIs in a production Chromium
 * browser. The API layer is mocked; production HTTP security
 * header verification requires a real backend (see BLOCKED items
 * in the PR description).
 */
test.describe('Multi-tab auth coordination', () => {
	test('logout in tab 1 triggers session expired state in tab 2', async ({ context }) => {
		// Two pages in the same browser context share cookies,
		// localStorage, and BroadcastChannel — simulating two tabs.
		const tab1 = await context.newPage();
		const tab2 = await context.newPage();

		// Both tabs start authenticated.
		await mockAuthenticatedApi(tab1);
		await mockAuthenticatedApi(tab2);

		// Mock the logout endpoint on tab 1.
		await tab1.route('**/api/auth/logout', (route) =>
			route.fulfill({ status: 200, contentType: 'application/json', body: '{}' })
		);

		// Navigate both tabs to the authenticated main page.
		await tab1.goto('/');
		await expect(tab1.getByText(/how can i help/i)).toBeVisible();

		await tab2.goto('/');
		await expect(tab2.getByText(/how can i help/i)).toBeVisible();

		// Tab 1: sign out. handleLogout() calls authService.logout() which
		// broadcasts a logout message via BroadcastChannel and sets a
		// logout intent in localStorage, then does window.location.href = '/login'.
		await tab1.locator('button[aria-label="Sign out"]').click();
		await expect(tab1).toHaveURL(/\/login/);

		// Tab 2: should detect the logout via BroadcastChannel or storage
		// event and show the session expired modal (the tab stays on the
		// same URL — redirect requires user interaction via the modal).
		await expect(tab2.getByText(/session expired/i)).toBeVisible({ timeout: 10_000 });
	});

	test('concurrent sign-out from both tabs does not cause errors', async ({ context }) => {
		const tab1 = await context.newPage();
		const tab2 = await context.newPage();

		await mockAuthenticatedApi(tab1);
		await mockAuthenticatedApi(tab2);

		await tab1.goto('/');
		await expect(tab1.getByText(/how can i help/i)).toBeVisible();
		await tab2.goto('/');
		await expect(tab2.getByText(/how can i help/i)).toBeVisible();

		// After both tabs are authenticated, override refresh to 401 and
		// add logout mocks. The 401 refresh prevents re-authentication
		// after the hard redirect (window.location.href = '/login').
		for (const tab of [tab1, tab2]) {
			await tab.route('**/api/auth/logout', (route) =>
				route.fulfill({ status: 200, contentType: 'application/json', body: '{}' })
			);
			await tab.route('**/api/auth/refresh', (route) =>
				route.fulfill({ status: 401, contentType: 'application/json', body: '{}' })
			);
		}

		// Register error collectors BEFORE triggering sign-out.
		const errors: string[] = [];
		tab1.on('pageerror', (err) => errors.push(`tab1: ${err.message}`));
		tab2.on('pageerror', (err) => errors.push(`tab2: ${err.message}`));

		// Fire both sign-out clicks in parallel to avoid a race where the
		// BroadcastChannel message from the first click's logout covers
		// the second tab's UI with the SessionExpiredModal before that
		// tab's click can find the button.
		await Promise.all([
			tab1.locator('button[aria-label="Sign out"]').click({ noWaitAfter: true }),
			tab2.locator('button[aria-label="Sign out"]').click({ noWaitAfter: true })
		]);

		// Both tabs end up at /login via handleLogout() hard redirect.
		await expect(tab1).toHaveURL(/\/login/, { timeout: 15_000 });
		await expect(tab2).toHaveURL(/\/login/, { timeout: 15_000 });

		// Verify no unhandled errors occurred during the concurrent logout.
		expect(errors).toHaveLength(0);
	});
});
