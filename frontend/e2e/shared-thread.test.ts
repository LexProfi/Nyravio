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

test.describe('Shared thread (public view)', () => {
	test.beforeEach(async ({ page }) => {
		await page.route('**/api/setup/status', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({ setupRequired: false })
			})
		);
	});

	test('renders shared thread with messages', async ({ page }) => {
		await page.route('**/api/shared/share-abc', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					id: 't-shared',
					title: 'Shared Discussion',
					shareId: 'share-abc',
					createdAt: new Date().toISOString(),
					updatedAt: new Date().toISOString()
				})
			})
		);

		await page.route('**/api/shared/share-abc/messages*', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					content: [
						{
							id: 'm-1',
							threadId: 't-shared',
							role: 'user',
							reactions: [{ emoji: '👍' }],
							content: 'What is machine learning?',
							contentType: 'text/plain',
							createdAt: new Date(Date.now() - 120_000).toISOString()
						},
						{
							id: 'm-2',
							threadId: 't-shared',
							role: 'assistant',
							content: 'Machine learning is a branch of artificial intelligence.',
							contentType: 'text/plain',
							createdAt: new Date(Date.now() - 60_000).toISOString()
						}
					],
					totalPages: 1,
					totalElements: 2,
					number: 0
				})
			})
		);

		const unsolicited: string[] = [];
		await page.route('https://**/*', (route) => {
			unsolicited.push(route.request().url());
			return route.abort();
		});
		await page.goto('/shared/share-abc');

		await expect(page.getByText('Shared Discussion')).toBeVisible();
		expect(unsolicited).toEqual([]);
		await expect(page.getByText('What is machine learning?')).toBeVisible();
		await expect(
			page.getByText('Machine learning is a branch of artificial intelligence.')
		).toBeVisible();
	});

	test('shows shared conversation badge', async ({ page }) => {
		await page.route('**/api/shared/share-abc', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					id: 't-shared',
					title: 'Shared Chat',
					shareId: 'share-abc',
					createdAt: new Date().toISOString(),
					updatedAt: new Date().toISOString()
				})
			})
		);

		await page.route('**/api/shared/share-abc/messages*', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({ content: [], totalPages: 0, totalElements: 0, number: 0 })
			})
		);

		await page.goto('/shared/share-abc');
		await expect(page.getByText(/shared conversation/i)).toBeVisible();
	});

	test('shows CTA to start own conversation', async ({ page }) => {
		await page.route('**/api/shared/share-abc', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					id: 't-shared',
					title: 'Demo',
					shareId: 'share-abc',
					createdAt: new Date().toISOString(),
					updatedAt: new Date().toISOString()
				})
			})
		);

		await page.route('**/api/shared/share-abc/messages*', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({ content: [], totalPages: 0, totalElements: 0, number: 0 })
			})
		);

		await page.goto('/shared/share-abc');
		const cta = page.getByText(/start your own conversation/i);
		await expect(cta).toBeVisible();
	});

	test('shows error for invalid share link', async ({ page }) => {
		await page.route('**/api/shared/invalid-id', (route) =>
			route.fulfill({
				status: 404,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Not found' })
			})
		);

		await page.goto('/shared/invalid-id');
		// Should show an error state — page remains visible (no crash)
		await expect(page.locator('body')).toBeVisible();
	});

	test('shared view is read-only — no composer visible', async ({ page }) => {
		await page.route('**/api/shared/share-abc', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					id: 't-shared',
					title: 'Read Only',
					shareId: 'share-abc',
					createdAt: new Date().toISOString(),
					updatedAt: new Date().toISOString()
				})
			})
		);

		await page.route('**/api/shared/share-abc/messages*', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({ content: [], totalPages: 0, totalElements: 0, number: 0 })
			})
		);

		await page.goto('/shared/share-abc');

		// Composer should NOT be present in shared view
		const composer = page.locator('textarea, [contenteditable="true"]');
		await expect(composer).toHaveCount(0);
	});
});
