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

test('web application starts and renders its login or setup screen', async ({ page }) => {
	await page.goto('/');
	await expect(page.locator('body')).toBeVisible();
	await expect(page).toHaveURL(/\/(?:login|setup|$)/);
});
