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

	test('sequential cross-tab logout propagation does not cause errors', async ({ context }) => {
		// AUD-R16-03: Renamed from "concurrent sign-out" — this test is
		// actually sequential (tab 1 logs out, tab 2 observes via broadcast).
		const tab1 = await context.newPage();
		const tab2 = await context.newPage();

		await mockAuthenticatedApi(tab1);
		await mockAuthenticatedApi(tab2);

		// Mock logout endpoints on both tabs.
		for (const tab of [tab1, tab2]) {
			await tab.route('**/api/auth/logout', (route) =>
				route.fulfill({ status: 200, contentType: 'application/json', body: '{}' })
			);
		}

		await tab1.goto('/');
		await expect(tab1.getByText(/how can i help/i)).toBeVisible();
		await tab2.goto('/');
		await expect(tab2.getByText(/how can i help/i)).toBeVisible();

		// Register error collectors BEFORE triggering sign-out.
		const errors: string[] = [];
		tab1.on('pageerror', (err) => errors.push(`tab1: ${err.message}`));
		tab2.on('pageerror', (err) => errors.push(`tab2: ${err.message}`));

		// Sign out from tab 1 first; this triggers a BroadcastChannel
		// message that tab 2 receives, showing the session expired modal.
		await tab1.locator('button[aria-label="Sign out"]').click();
		await expect(tab1).toHaveURL(/\/login/);

		// Tab 2 receives the BroadcastChannel logout and shows the session
		// expired modal. The tab stays on its current URL — redirect
		// requires user interaction via the modal's "Sign in" button.
		await expect(tab2.getByText(/session expired/i)).toBeVisible({ timeout: 10_000 });

		// Verify no unhandled errors occurred during the cross-tab logout.
		expect(errors).toHaveLength(0);
	});

	test('simultaneous logout from both tabs completes without errors (AUD-R16-03)', async ({
		context
	}) => {
		// Genuine concurrent logout: both tabs dispatch the click event
		// simultaneously via page.evaluate() (bypasses Playwright
		// actionability checks). Web Locks API serializes the actual
		// auth state mutations — one tab performs the full logout while
		// the other's post-lock identity check detects the session is
		// already invalidated and skips the redundant server call.
		const tab1 = await context.newPage();
		const tab2 = await context.newPage();

		await mockAuthenticatedApi(tab1);
		await mockAuthenticatedApi(tab2);

		for (const tab of [tab1, tab2]) {
			await tab.route('**/api/auth/logout', (route) =>
				route.fulfill({ status: 200, contentType: 'application/json', body: '{}' })
			);
		}

		await tab1.goto('/');
		await expect(tab1.getByText(/how can i help/i)).toBeVisible();
		await tab2.goto('/');
		await expect(tab2.getByText(/how can i help/i)).toBeVisible();

		const errors: string[] = [];
		tab1.on('pageerror', (err) => errors.push(`tab1: ${err.message}`));
		tab2.on('pageerror', (err) => errors.push(`tab2: ${err.message}`));

		// Dispatch click events to both tabs concurrently. Each evaluate()
		// runs synchronously in its browser page — both clicks are queued
		// before either async handleLogout() chain completes.
		await Promise.all([
			tab1.evaluate(() =>
				(document.querySelector('button[aria-label="Sign out"]') as HTMLElement)?.click()
			),
			tab2.evaluate(() =>
				(document.querySelector('button[aria-label="Sign out"]') as HTMLElement)?.click()
			)
		]);

		// Both tabs should navigate to /login: the tab acquiring the lock
		// first does the full logout + broadcast; the second tab's logout
		// exits early (post-lock identity check), then both execute
		// window.location.href = '/login' in their handleLogout() chain.
		await expect(tab1).toHaveURL(/\/login/, { timeout: 15_000 });
		await expect(tab2).toHaveURL(/\/login/, { timeout: 15_000 });

		expect(errors).toHaveLength(0);
	});
});
