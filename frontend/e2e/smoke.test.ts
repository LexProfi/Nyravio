// Copyright 2026 Aleksandr Listopad
// SPDX-License-Identifier: Apache-2.0
import { expect, test } from '@playwright/test';

test('home page loads', async ({ page }) => {
	await page.goto('/');
	await expect(page.locator('h1')).toHaveText('Nyravio');
});
