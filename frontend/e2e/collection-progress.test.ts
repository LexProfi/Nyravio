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

test('the open collection follows ingestion and stops at the final totals', async ({ page }) => {
	await mockAuthenticatedApi(page);
	await page.clock.install();
	let reads = 0;
	await page.route('**/api/corpora/manual/files?*', (route) => {
		reads++;
		const ingestionStatus = reads === 1 ? 'UPLOADED' : reads === 2 ? 'PROCESSING' : 'INDEXED';
		return route.fulfill({
			json: {
				content: [
					{
						id: 'one',
						originalFilename: 'guide.txt',
						fileSize: 51,
						contentType: 'text/plain',
						ingestionStatus,
						createdAt: new Date().toISOString()
					}
				],
				number: 0,
				totalElements: 1,
				totalPages: 1,
				size: 20
			}
		});
	});
	await page.route('**/api/corpora/manual', (route) =>
		route.fulfill({
			json: {
				id: 'manual',
				name: 'Guide'.repeat(24),
				enabled: true,
				scope: 'USER_PRIVATE',
				fileCount: 1,
				chunkCount: reads >= 3 ? 2 : 0,
				totalSizeBytes: 51,
				hasPendingFiles: reads < 3
			}
		})
	);
	await page.goto('/collections/manual');
	const status = page.locator('.file-status');
	await expect(status).toHaveText('Uploaded');
	await page.clock.fastForward(5000);
	await expect(status).toHaveText('Processing');
	await page.clock.fastForward(5000);
	await expect(status).toHaveText('Indexed');
	await expect(page.locator('.stat-value')).toHaveText(['1', '51 B', '2']);
	await page.clock.fastForward(30000);
	expect(reads).toBe(3);
	await page.setViewportSize({ width: 360, height: 800 });
	await expect(page.getByRole('button', { name: 'Delete', exact: true }).first()).toBeInViewport();
	expect(await page.locator('.collection-title').evaluate((el) => el.clientWidth)).toBeGreaterThan(
		120
	);
	expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(360);
});
