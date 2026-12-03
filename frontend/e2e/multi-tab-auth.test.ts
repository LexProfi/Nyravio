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

	test('simultaneous logout proves Web Locks serialization via sync barrier (AUD-R17-04)', async ({
		context
	}) => {
		// AUD-R17-04: Deterministic synchronization barrier proving Web Locks
		// serialization. The FIRST tab to reach the logout HTTP call is held —
		// this keeps the Web Lock occupied. While the lock is held, the other
		// tab must wait and NOT make its own logout HTTP call.
		//
		// Web Locks are non-deterministic — either tab may acquire the lock
		// first. This test is order-independent: it holds whichever tab reaches
		// the HTTP call first and verifies the other tab doesn't call during.
		const tab1 = await context.newPage();
		const tab2 = await context.newPage();

		await mockAuthenticatedApi(tab1);
		await mockAuthenticatedApi(tab2);

		// Track logout HTTP calls and hold the first one via a barrier.
		let totalLogoutCalls = 0;
		let resolveFirstLogout!: () => void;
		const firstLogoutBarrier = new Promise<void>((r) => {
			resolveFirstLogout = r;
		});

		// Both tabs use the same handler logic: the first call is held,
		// subsequent calls respond immediately.
		const logoutHandler = async (route: import('@playwright/test').Route) => {
			totalLogoutCalls++;
			if (totalLogoutCalls === 1) {
				// First call — hold it. This keeps the Web Lock occupied
				// because attemptServerLogout() awaits the fetch response,
				// and the lock callback is still running.
				await firstLogoutBarrier;
			}
			await route.fulfill({ status: 200, contentType: 'application/json', body: '{}' });
		};

		await tab1.route('**/api/auth/logout', logoutHandler);
		await tab2.route('**/api/auth/logout', logoutHandler);

		await tab1.goto('/');
		await expect(tab1.getByText(/how can i help/i)).toBeVisible();
		await tab2.goto('/');
		await expect(tab2.getByText(/how can i help/i)).toBeVisible();

		// AUD-R18-03: Verify Web Locks API is available — this is a prerequisite
		// for serialization. Without Web Locks, both tabs would use the in-page
		// fallback mutex independently and both could reach the HTTP layer.
		expect(await tab1.evaluate(() => 'locks' in navigator)).toBe(true);
		expect(await tab2.evaluate(() => 'locks' in navigator)).toBe(true);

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

		// AUD-R18-03: Deterministic wait until exactly one tab reaches the
		// logout HTTP endpoint. This replaces the previous arbitrary 2s delay
		// with an observable event: the route handler increments totalLogoutCalls
		// when the first request arrives. At that point, one tab holds the Web
		// Lock (blocked on the held HTTP response) and the other is queued.
		await expect.poll(() => totalLogoutCalls, { timeout: 15_000 }).toBe(1);

		// ═══ Serialization proof ═══
		// Exactly one tab reached the HTTP call (the lock holder).
		// Why BroadcastChannel alone cannot explain this: broadcastLogout()
		// fires BEFORE attemptServerLogout() (service.svelte.ts logout()).
		// If both tabs entered logout() without lock serialization, both
		// would call broadcastLogout() AND attemptServerLogout() — producing
		// totalLogoutCalls === 2. The fact that only 1 HTTP call occurred
		// proves a lock is serializing the logout() calls.
		expect(totalLogoutCalls).toBe(1);

		// AUD-R19-05: Direct proof via navigator.locks.query() — the
		// 'nyravio-auth' lock is held by the tab whose fetch is blocked
		// on the barrier. The other tab's logout() is pending for the lock.
		// Poll the pending count because the second tab's lock request
		// may still be in its microtask queue.
		await expect
			.poll(
				async () => {
					const state = await tab1.evaluate(async () => {
						const s = await navigator.locks.query();
						return {
							held: s.held?.filter((l) => l.name === 'nyravio-auth').length ?? 0,
							pending: s.pending?.filter((l) => l.name === 'nyravio-auth').length ?? 0
						};
					});
					return state.pending;
				},
				{ timeout: 5_000 }
			)
			.toBeGreaterThanOrEqual(1);

		const lockSnapshot = await tab1.evaluate(async () => {
			const s = await navigator.locks.query();
			return {
				held: s.held?.filter((l) => l.name === 'nyravio-auth').length ?? 0,
				pending: s.pending?.filter((l) => l.name === 'nyravio-auth').length ?? 0
			};
		});
		expect(lockSnapshot.held).toBe(1);
		expect(lockSnapshot.pending).toBeGreaterThanOrEqual(1);

		// Release the barrier — first tab's logout completes, lock is released.
		// First tab broadcasts logout via BroadcastChannel. Second tab acquires
		// the lock, runs the post-lock identity check, detects the session
		// generation changed (from the broadcast), and skips the redundant
		// server call.
		resolveFirstLogout();

		// Both tabs should navigate to /login.
		await expect(tab1).toHaveURL(/\/login/, { timeout: 15_000 });
		await expect(tab2).toHaveURL(/\/login/, { timeout: 15_000 });

		// Total: exactly 1 logout HTTP request across both tabs.
		// The second tab skipped its server call due to post-lock identity check.
		expect(totalLogoutCalls).toBe(1);

		expect(errors).toHaveLength(0);
	});
});
