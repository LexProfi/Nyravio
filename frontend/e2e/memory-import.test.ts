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

test('memory preview keeps invalid rows and sends the original version for server validation', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	await page.route('**/api/memory/facts?*', (route) =>
		route.fulfill({
			json: { content: [], totalPages: 0, totalElements: 0, number: 0 }
		})
	);
	await page.route('**/api/memory/stats', (route) =>
		route.fulfill({
			json: {
				totalFacts: 0,
				maxFacts: 500,
				categoryCounts: {},
				recentlyAdded: 0,
				recentlyAccessed: 0
			}
		})
	);
	const requests: unknown[] = [];
	await page.route('**/api/memory/import', (route) => {
		requests.push(route.request().postDataJSON());
		return route.fulfill({
			json:
				requests.length === 1
					? { imported: 0, skipped: 0, failed: 2, message: 'Unsupported memory format version.' }
					: { imported: 1, skipped: 0, failed: 1, message: 'One memory imported, one invalid.' }
		});
	});
	await navigateTo(page, '/memory');
	await page.getByRole('button', { name: 'Import', exact: true }).click();
	const dialog = page.getByRole('dialog', { name: 'Import memories' });
	const submit = dialog.getByRole('button', { name: 'Import', exact: true });
	const facts = [null, { content: 'Tea', category: 'general' }];
	const select = (version?: number) =>
		dialog.locator('input[type=file]').setInputFiles({
			name: 'memories.json',
			mimeType: 'application/json',
			buffer: Buffer.from(JSON.stringify({ version, tenantId: 'workspace', facts }))
		});
	await select();
	await expect(page.getByText('Missing or invalid memory format version')).toBeVisible();
	await expect(submit).toBeDisabled();
	await select(99);
	await expect(dialog.getByText('Missing content')).toBeVisible();
	await expect(dialog.getByText('Tea')).toBeVisible();
	await submit.click();
	await expect(page.getByText('Unsupported memory format version.')).toBeVisible();
	await expect(dialog).toBeVisible();
	await select(1);
	await submit.click();
	await expect(page.getByText('One memory imported, one invalid.')).toBeVisible();
	await expect(dialog).toBeHidden();
	expect(requests).toEqual([99, 1].map((version) => ({ version, tenantId: 'workspace', facts })));
});
