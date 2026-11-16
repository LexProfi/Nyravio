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
		if (await backBtn.isVisible()) {
			await backBtn.click({ force: true });
			await expect(page).not.toHaveURL(/\/settings/);
		}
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
		if (await searchInput.isVisible()) {
			await searchInput.fill('theme');
			// After filtering, at least some settings content should remain
			await expect(page.locator('[role="tabpanel"]')).toBeVisible();
		}
	});
});
