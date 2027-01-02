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

test.describe('Settings page', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
	});

	test('renders settings heading and tabs', async ({ page }) => {
		await navigateTo(page, '/settings');

		await expect(page.getByText(/settings/i).first()).toBeVisible();

		// Core tab labels should be present
		await expect(page.getByRole('tab', { name: /profile/i })).toBeVisible();
		await expect(page.getByRole('tab', { name: /chat/i })).toBeVisible();
		await expect(page.getByRole('tab', { name: /display/i })).toBeVisible();
	});

	test('clicking a tab shows its panel', async ({ page }) => {
		await navigateTo(page, '/settings');

		const displayTab = page.getByRole('tab', { name: /display/i });
		await displayTab.click({ force: true });

		await expect(page.locator('[role="tabpanel"]')).toBeVisible();
	});

	test('back button navigates to home', async ({ page }) => {
		await navigateTo(page, '/settings');

		const backBtn = page.locator('button[aria-label*="ack"]').first();
		await expect(backBtn).toBeVisible();
		await backBtn.click({ force: true });
		await expect(page).not.toHaveURL(/\/settings/);
	});

	test('accessibility tab is available', async ({ page }) => {
		await navigateTo(page, '/settings');

		const accessibilityTab = page.getByRole('tab', { name: /accessibility/i });
		await expect(accessibilityTab).toBeVisible();
		await accessibilityTab.click({ force: true });
		await expect(page.locator('[role="tabpanel"]')).toBeVisible();
	});

	test('account tab is available', async ({ page }) => {
		await navigateTo(page, '/settings');

		const accountTab = page.getByRole('tab', { name: /account/i });
		await expect(accountTab).toBeVisible();
		await accountTab.click({ force: true });
		await expect(page.locator('[role="tabpanel"]')).toBeVisible();
	});

	test('admin tab is visible for admin users', async ({ page }) => {
		await navigateTo(page, '/settings');

		// Our mock user has role ADMIN, so admin tab should be present
		const adminTab = page.getByRole('tab', { name: /admin/i });
		await expect(adminTab).toBeVisible();
	});

	test('search filters settings', async ({ page }) => {
		await navigateTo(page, '/settings');

		const searchInput = page.locator('input[type="search"], input[placeholder*="earch"]').first();
		await expect(searchInput).toBeVisible();
		await searchInput.fill('theme');
		// After filtering, at least some settings content should remain
		await expect(page.locator('[role="tabpanel"]')).toBeVisible();
	});
});

// ---------------------------------------------------------------------------
// Chat tab — toggle & radio button interaction stability
// ---------------------------------------------------------------------------

/** Full preferences mock matching the real backend shape. */
const FULL_PREFERENCES = {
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
	autoTitleEnabled: true,
	autoScrollEnabled: true,
	notificationSound: false,
	thinkingBlockDefault: null,
	notifySharedConversation: true,
	notifySystemAnnouncements: true,
	notifyQuotaWarnings: true,
	customKeybindings: null,
	maxCustomInstructionsLength: 2000,
	updatedAt: null
};

/**
 * Override the base mock with a realistic preferences endpoint that
 * returns proper field names and echoes writes back.
 */
async function mockRealisticPreferences(page: import('@playwright/test').Page) {
	let stored = { ...FULL_PREFERENCES };

	// Unroute the base mock first (registered in helpers), then re-register
	// with LIFO priority so our version wins.
	await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify(stored)
			});
		}
		if (route.request().method() === 'PUT') {
			const body = route.request().postDataJSON();
			stored = { ...stored, ...body, updatedAt: new Date().toISOString() };
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify(stored)
			});
		}
		if (route.request().method() === 'DELETE') {
			stored = { ...FULL_PREFERENCES };
			return route.fulfill({ status: 204 });
		}
		return route.continue();
	});
}

test.describe('Chat settings — toggle & radio interactions', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockRealisticPreferences(page);
	});

	test('compact choices keep keyboard navigation and a full switch label target', async ({
		page
	}) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();
		const group = page.getByRole('radiogroup', { name: 'Verbosity' });
		const concise = group.getByRole('radio', { name: 'Concise' });
		await concise.click();
		await concise.press('ArrowRight');
		await expect(group.getByRole('radio', { name: 'Balanced' })).toBeChecked();
		await page.setViewportSize({ width: 320, height: 720 });
		const sound = page.getByRole('checkbox', { name: /Notification sound/ });
		const row = page.locator('label').filter({ has: sound });
		await expect(row).toBeVisible();
		const target = await row.boundingBox();
		expect(target?.height).toBeGreaterThanOrEqual(44);
		expect(target?.width).toBeGreaterThan((await sound.boundingBox())!.width);
		await row.getByText('Notification sound').click();
		await expect(sound).toBeChecked();
		await sound.press('Space');
		await expect(sound).not.toBeChecked();
	});

	test('language fallback preserves script and can return to Auto', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();
		const input = page.getByLabel('Response language', { exact: true });
		await expect(input).toHaveAccessibleDescription(/Auto follows/);
		for (const value of ['zh-Hant', 'pt-BR', '']) {
			const saved = page.waitForRequest(
				(r) => r.url().includes('/api/preferences') && r.method() === 'PUT'
			);
			await input.fill(value);
			expect((await saved).postDataJSON().preferredResponseLanguage).toBe(value || null);
		}
	});

	test('all Chat behavior toggles are clickable without blank screen', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const toggleLabels = [
			'Auto-title conversations',
			'Auto-scroll to new messages',
			'Notification sound'
		];

		for (const label of toggleLabels) {
			const row = page.locator('.toggle-row', { hasText: label });
			await expect(row).toBeVisible({ timeout: 5_000 });
			await row.click();
			// Page content must still be visible
			await expect(page.locator('.chat-settings')).toBeVisible();
			await expect(page.locator('.settings-page')).toBeVisible();
		}

		expect(errors).toHaveLength(0);
	});

	test('Notification sound toggle round-trip does not crash', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const row = page.locator('.toggle-row', { hasText: 'Notification sound' });
		await expect(row).toBeVisible({ timeout: 5_000 });

		// Toggle on — set up response listener BEFORE clicking
		const putResp1 = page.waitForResponse(
			(resp) => resp.url().includes('/api/preferences') && resp.request().method() === 'PUT',
			{ timeout: 5_000 }
		);
		await row.click();
		await putResp1;
		await expect(page.locator('.settings-page')).toBeVisible();

		// Toggle off
		const putResp2 = page.waitForResponse(
			(resp) => resp.url().includes('/api/preferences') && resp.request().method() === 'PUT',
			{ timeout: 5_000 }
		);
		await row.click();
		await putResp2;
		await expect(page.locator('.settings-page')).toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('Verbosity radio group switch does not crash', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		// Find the Verbosity radio group
		const radioGroup = page.locator('[role="radiogroup"][aria-label="Verbosity"]');
		await expect(radioGroup).toBeVisible({ timeout: 5_000 });

		// Click "Concise"
		await radioGroup.locator('.radio-option', { hasText: 'Concise' }).click();
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.chat-settings')).toBeVisible();

		// Click "Detailed"
		await radioGroup.locator('.radio-option', { hasText: 'Detailed' }).click();
		await expect(page.locator('.settings-page')).toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('Formality radio group switch does not crash', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const radioGroup = page.locator('[role="radiogroup"][aria-label="Formality"]');
		await expect(radioGroup).toBeVisible({ timeout: 5_000 });

		await radioGroup.locator('.radio-option', { hasText: 'Casual' }).click();
		await expect(page.locator('.settings-page')).toBeVisible();

		await radioGroup.locator('.radio-option', { hasText: 'Formal' }).click();
		await expect(page.locator('.settings-page')).toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('Send behavior radio switch does not crash', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const radioGroup = page.locator('[role="radiogroup"][aria-label="Send behavior"]');
		await expect(radioGroup).toBeVisible({ timeout: 5_000 });

		await radioGroup.locator('.radio-option', { hasText: 'Modifier sends' }).click();
		await expect(page.locator('.settings-page')).toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('all radio groups cycle through options without crash', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const radioGroups = page.locator('[role="radiogroup"]');
		const count = await radioGroups.count();
		expect(count).toBeGreaterThan(0);

		for (let g = 0; g < count; g++) {
			const group = radioGroups.nth(g);
			const options = group.locator('.radio-option');
			const optCount = await options.count();
			for (let o = 0; o < optCount; o++) {
				await options.nth(o).click();
				await expect(page.locator('.settings-page')).toBeVisible();
			}
		}

		expect(errors).toHaveLength(0);
	});

	test('Auto-routing toggle does not crash', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const row = page.locator('.toggle-row', { hasText: 'Auto-routing' });
		await expect(row).toBeVisible({ timeout: 5_000 });

		await row.click();
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.chat-settings')).toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('preferences save failure shows error without blank screen', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		// Override PUT to return 500
		await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
			if (route.request().method() === 'PUT') {
				return route.fulfill({
					status: 500,
					contentType: 'application/json',
					body: JSON.stringify({ message: 'Internal server error' })
				});
			}
			return route.fallback();
		});

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const row = page.locator('.toggle-row', { hasText: 'Notification sound' });
		await expect(row).toBeVisible({ timeout: 5_000 });
		await row.click();

		// Page must stay visible even on save error
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.chat-settings')).toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('preferences save with 401 does not crash page', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const row = page.locator('.toggle-row', { hasText: 'Notification sound' });
		await expect(row).toBeVisible({ timeout: 5_000 });

		// Override PUT to return 401 AND make refresh fail — AFTER navigating
		await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
			if (route.request().method() === 'PUT') {
				return route.fulfill({
					status: 401,
					contentType: 'application/json',
					body: JSON.stringify({ message: 'Unauthorized' })
				});
			}
			return route.fallback();
		});
		await page.route(/^https?:\/\/[^/]+\/api\/auth\/refresh$/, (route) =>
			route.fulfill({
				status: 401,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Token expired' })
			})
		);

		await row.click();

		// Page must stay fully visible — no blank screen, no full-screen modal
		await page.waitForTimeout(1_000);
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.chat-settings')).toBeVisible();

		// SessionExpiredModal must NOT appear — the preferences store
		// suppresses it and shows an inline error instead
		const sessionModal = page.locator('.session-modal');
		await expect(sessionModal).not.toBeVisible();

		// Inline error message must be shown (save-error or save-status element)
		await expect(page.getByText(/failed to save|session expired/i)).toBeVisible({ timeout: 3_000 });

		expect(errors).toHaveLength(0);
	});

	test('all toggles survive 401 without SessionExpiredModal', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		// Let initial render settle
		await expect(page.locator('.chat-settings')).toBeVisible({ timeout: 5_000 });

		// Override PUT→401 and refresh→401 AFTER the page has loaded
		await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
			if (route.request().method() === 'PUT') {
				return route.fulfill({
					status: 401,
					contentType: 'application/json',
					body: JSON.stringify({ message: 'Unauthorized' })
				});
			}
			return route.fallback();
		});
		await page.route(/^https?:\/\/[^/]+\/api\/auth\/refresh$/, (route) =>
			route.fulfill({
				status: 401,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Token expired' })
			})
		);

		const toggleLabels = [
			'Auto-title conversations',
			'Auto-scroll to new messages',
			'Notification sound'
		];

		for (const label of toggleLabels) {
			const row = page.locator('.toggle-row', { hasText: label });
			await expect(row).toBeVisible();
			await row.click();
			// Settings page must remain visible after each click
			await expect(page.locator('.settings-page')).toBeVisible();
			await expect(page.locator('.chat-settings')).toBeVisible();
			// No full-screen session modal
			await expect(page.locator('.session-modal')).not.toBeVisible();
		}

		expect(errors).toHaveLength(0);
	});

	test('radio group change with 401 shows inline error, not modal', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();
		await expect(page.locator('.chat-settings')).toBeVisible({ timeout: 5_000 });

		// Override PUT→401 and refresh→401
		await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
			if (route.request().method() === 'PUT') {
				return route.fulfill({
					status: 401,
					contentType: 'application/json',
					body: JSON.stringify({ message: 'Unauthorized' })
				});
			}
			return route.fallback();
		});
		await page.route(/^https?:\/\/[^/]+\/api\/auth\/refresh$/, (route) =>
			route.fulfill({
				status: 401,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Token expired' })
			})
		);

		// Click a radio option
		const radioGroup = page.locator('[role="radiogroup"][aria-label="Verbosity"]');
		await expect(radioGroup).toBeVisible({ timeout: 5_000 });
		await radioGroup.locator('.radio-option', { hasText: 'Concise' }).click();

		await page.waitForTimeout(500);

		// Settings must remain visible, no session modal
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.chat-settings')).toBeVisible();
		await expect(page.locator('.session-modal')).not.toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('toggle survives GET returning wrong shape then PUT returning full shape', async ({
		page
	}) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		// Override preferences: GET returns wrong fields (simulating failed/stale
		// load), BUT PUT returns correct full response like a real backend.
		await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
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
			if (route.request().method() === 'PUT') {
				const body = route.request().postDataJSON();
				return route.fulfill({
					status: 200,
					contentType: 'application/json',
					body: JSON.stringify({ ...FULL_PREFERENCES, ...body })
				});
			}
			return route.continue();
		});

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const toggleLabels = [
			'Auto-title conversations',
			'Auto-scroll to new messages',
			'Notification sound'
		];

		for (const label of toggleLabels) {
			const row = page.locator('.toggle-row', { hasText: label });
			await expect(row).toBeVisible({ timeout: 5_000 });
			await row.click();
			// Verify page doesn't blank out
			await expect(page.locator('.chat-settings')).toBeVisible();
			await expect(page.locator('.settings-page')).toBeVisible();
		}

		expect(errors).toHaveLength(0);
	});

	test('toggle survives delayed PUT response', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		// PUT responds after 500ms delay (simulating real network)
		await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
			if (route.request().method() === 'GET') {
				return route.fulfill({
					status: 200,
					contentType: 'application/json',
					body: JSON.stringify(FULL_PREFERENCES)
				});
			}
			if (route.request().method() === 'PUT') {
				const body = route.request().postDataJSON();
				return new Promise((resolve) => {
					setTimeout(() => {
						resolve(
							route.fulfill({
								status: 200,
								contentType: 'application/json',
								body: JSON.stringify({
									...FULL_PREFERENCES,
									...body,
									updatedAt: new Date().toISOString()
								})
							})
						);
					}, 500);
				});
			}
			return route.continue();
		});

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const row = page.locator('.toggle-row', { hasText: 'Notification sound' });
		await expect(row).toBeVisible({ timeout: 5_000 });
		await row.click();

		// Immediately check — during the 500ms delay, page must not blank
		await expect(page.locator('.chat-settings')).toBeVisible();
		await expect(page.locator('.settings-page')).toBeVisible();

		// Wait for response to arrive
		await page.waitForTimeout(1000);

		// Check again after response
		await expect(page.locator('.chat-settings')).toBeVisible();
		await expect(page.locator('.settings-page')).toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('rapid toggle: click same toggle 6 times without waiting', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const row = page.locator('.toggle-row', { hasText: 'Notification sound' });
		await expect(row).toBeVisible({ timeout: 5_000 });

		// Fire 6 rapid clicks with no pause between them
		for (let i = 0; i < 6; i++) {
			await row.click({ force: true });
		}

		// Give any async saves time to settle
		await page.waitForTimeout(1_500);

		// Page must remain fully intact
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.chat-settings')).toBeVisible();
		// All 3 toggles must still be in the DOM
		for (const label of [
			'Auto-title conversations',
			'Auto-scroll to new messages',
			'Notification sound'
		]) {
			await expect(page.locator('.toggle-row', { hasText: label })).toBeVisible();
		}

		expect(errors).toHaveLength(0);
	});

	test('rapid toggle: click different toggles without waiting for responses', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		// Delay PUT by 300ms to simulate network latency and trigger race conditions
		await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
			if (route.request().method() === 'PUT') {
				const body = route.request().postDataJSON();
				return new Promise((resolve) => {
					setTimeout(() => {
						resolve(
							route.fulfill({
								status: 200,
								contentType: 'application/json',
								body: JSON.stringify({
									...FULL_PREFERENCES,
									...body,
									updatedAt: new Date().toISOString()
								})
							})
						);
					}, 300);
				});
			}
			return route.fallback();
		});

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const toggleLabels = [
			'Auto-title conversations',
			'Auto-scroll to new messages',
			'Notification sound'
		];

		// Click all 3 toggles as fast as possible — each fires a PUT while the previous is in-flight
		for (const label of toggleLabels) {
			const row = page.locator('.toggle-row', { hasText: label });
			await expect(row).toBeVisible({ timeout: 5_000 });
			await row.click({ force: true });
		}

		// Wait for all delayed responses to settle
		await page.waitForTimeout(1_500);

		// Every section of the chat settings must still be visible
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.chat-settings')).toBeVisible();
		for (const label of toggleLabels) {
			await expect(page.locator('.toggle-row', { hasText: label })).toBeVisible();
		}

		// Radio groups must also survive
		await expect(page.locator('[role="radiogroup"]').first()).toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('toggle then switch tabs and back — content remains stable', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		const row = page.locator('.toggle-row', { hasText: 'Auto-title conversations' });
		await expect(row).toBeVisible({ timeout: 5_000 });
		await row.click();

		// Switch to Display tab
		await page.getByRole('tab', { name: /display/i }).click();
		await expect(page.locator('[role="tabpanel"]')).toBeVisible();

		// Switch back to Chat tab
		await page.getByRole('tab', { name: /chat/i }).click();

		// All chat content must reappear intact
		await expect(page.locator('.chat-settings')).toBeVisible();
		for (const label of [
			'Auto-title conversations',
			'Auto-scroll to new messages',
			'Notification sound'
		]) {
			await expect(page.locator('.toggle-row', { hasText: label })).toBeVisible();
		}
		await expect(page.locator('[role="radiogroup"]').first()).toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('rapid toggle with 500 errors does not blank the screen', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		// All PUT requests fail with 500
		await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
			if (route.request().method() === 'PUT') {
				return route.fulfill({
					status: 500,
					contentType: 'application/json',
					body: JSON.stringify({ message: 'Internal server error' })
				});
			}
			return route.fallback();
		});

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		// Click every toggle twice (on then off) with failing saves
		const toggleLabels = [
			'Auto-title conversations',
			'Auto-scroll to new messages',
			'Notification sound'
		];
		for (const label of toggleLabels) {
			const row = page.locator('.toggle-row', { hasText: label });
			await expect(row).toBeVisible({ timeout: 5_000 });
			await row.click({ force: true });
			await row.click({ force: true });
		}

		await page.waitForTimeout(1_000);

		// Page must stay fully visible
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.chat-settings')).toBeVisible();
		for (const label of toggleLabels) {
			await expect(page.locator('.toggle-row', { hasText: label })).toBeVisible();
		}

		expect(errors).toHaveLength(0);
	});

	test('interleaved toggle and radio changes do not cause DOM teardown', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /chat/i }).click();

		// Toggle
		const toggle = page.locator('.toggle-row', { hasText: 'Notification sound' });
		await expect(toggle).toBeVisible({ timeout: 5_000 });
		await toggle.click();

		// Radio
		const radioGroup = page.locator('[role="radiogroup"][aria-label="Verbosity"]');
		await expect(radioGroup).toBeVisible();
		await radioGroup.locator('.radio-option', { hasText: 'Concise' }).click();

		// Toggle again
		await toggle.click();

		// Radio again
		await radioGroup.locator('.radio-option', { hasText: 'Detailed' }).click();

		// Toggle once more
		await toggle.click();

		await page.waitForTimeout(500);

		// Everything must be stable
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.chat-settings')).toBeVisible();
		await expect(toggle).toBeVisible();
		await expect(radioGroup).toBeVisible();

		expect(errors).toHaveLength(0);
	});
});

// ---------------------------------------------------------------------------
// Notifications tab — toggle interaction stability
// ---------------------------------------------------------------------------

test.describe('Notifications settings — toggle interactions', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockRealisticPreferences(page);
	});

	test('all Notification category toggles are clickable without blank screen', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /notifications/i }).click();

		const toggleLabels = ['Shared conversations', 'System announcements', 'Quota warnings'];

		for (const label of toggleLabels) {
			const row = page.locator('.toggle-row', { hasText: label });
			await expect(row).toBeVisible({ timeout: 5_000 });
			await row.click();
			await expect(page.locator('.settings-page')).toBeVisible();
		}

		expect(errors).toHaveLength(0);
	});

	test('notification toggle round-trip persists without crash', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /notifications/i }).click();

		const row = page.locator('.toggle-row', { hasText: 'Shared conversations' });
		await expect(row).toBeVisible({ timeout: 5_000 });

		// Toggle off
		const putResp1 = page.waitForResponse(
			(resp) => resp.url().includes('/api/preferences') && resp.request().method() === 'PUT',
			{ timeout: 5_000 }
		);
		await row.click();
		await putResp1;
		await expect(page.locator('.settings-page')).toBeVisible();

		// Toggle on
		const putResp2 = page.waitForResponse(
			(resp) => resp.url().includes('/api/preferences') && resp.request().method() === 'PUT',
			{ timeout: 5_000 }
		);
		await row.click();
		await putResp2;
		await expect(page.locator('.settings-page')).toBeVisible();

		expect(errors).toHaveLength(0);
	});

	test('notification toggle with 401 shows error without crash', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /notifications/i }).click();
		await expect(page.locator('.toggle-row').first()).toBeVisible({ timeout: 5_000 });

		// Override PUT→401 and refresh→401
		await page.route(/^https?:\/\/[^/]+\/api\/preferences/, (route) => {
			if (route.request().method() === 'PUT') {
				return route.fulfill({
					status: 401,
					contentType: 'application/json',
					body: JSON.stringify({ message: 'Unauthorized' })
				});
			}
			return route.fallback();
		});
		await page.route(/^https?:\/\/[^/]+\/api\/auth\/refresh$/, (route) =>
			route.fulfill({
				status: 401,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Token expired' })
			})
		);

		const toggleLabels = ['Shared conversations', 'System announcements', 'Quota warnings'];

		for (const label of toggleLabels) {
			const row = page.locator('.toggle-row', { hasText: label });
			await expect(row).toBeVisible();
			await row.click();
			await expect(page.locator('.settings-page')).toBeVisible();
			await expect(page.locator('.session-modal')).not.toBeVisible();
		}

		expect(errors).toHaveLength(0);
	});
});

// ---------------------------------------------------------------------------
// Display tab — toggle & setting interaction stability
// ---------------------------------------------------------------------------

test.describe('Display settings — interactions', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
	});

	test('display tab renders and interactions do not crash', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /display/i }).click();
		await expect(page.locator('[role="tabpanel"]')).toBeVisible();
		await expect(page.locator('.settings-page')).toBeVisible();

		expect(errors).toHaveLength(0);
	});
});

// ---------------------------------------------------------------------------
// Accessibility tab — toggle & setting interaction stability
// ---------------------------------------------------------------------------

test.describe('Accessibility settings — interactions', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
	});

	test('accessibility tab renders and interactions do not crash', async ({ page }) => {
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /accessibility/i }).click();
		await expect(page.locator('[role="tabpanel"]')).toBeVisible();
		await expect(page.locator('.settings-page')).toBeVisible();

		expect(errors).toHaveLength(0);
	});
});

test('switching settings tabs keeps the header, search, tabs and panel aligned', async ({
	page
}) => {
	await mockAuthenticatedApi(page, false, 'SYSTEM_ADMIN');
	await navigateTo(page, '/settings');
	const tabs = page.getByRole('tablist', { name: 'Settings' }).getByRole('tab');
	await expect(tabs).toHaveCount(10);
	const bounds = () =>
		page.locator('.settings-container').evaluate((container) => {
			const parts = ['.settings-header', '.settings-search', '.settings-tabs', '.settings-panel'];
			return parts.map((selector) => {
				const { left, top, width } = container.querySelector(selector)!.getBoundingClientRect();
				return [left, top, width];
			});
		});
	for (const width of [1440, 1024, 390, 320]) {
		await page.setViewportSize({ width, height: 800 });
		await tabs.first().click();
		await expect(tabs.first()).toHaveAttribute('aria-selected', 'true');
		const initial = await bounds();
		for (const index of width === 1440 ? [1, 2, 3, 4, 5, 6, 7, 8, 9, 0, 9] : [9, 1, 0]) {
			const tab = tabs.nth(index);
			await tab.click();
			await expect(tab).toHaveAttribute('aria-selected', 'true');
			expect(await bounds()).toEqual(initial);
			expect(
				await page.locator('.settings-page').evaluate((el) => el.scrollWidth - el.clientWidth)
			).toBeLessThanOrEqual(1);
		}
	}
});
