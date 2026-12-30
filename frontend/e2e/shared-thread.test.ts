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

const example = 'a'.repeat(36);
const routePath = '/shared/view#' + example;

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

	test('never combines pages from different revisions captured at the same instant', async ({
		page
	}) => {
		await page.route('**/api/shared/view?*', (route) => {
			const next = new URL(route.request().url()).searchParams.get('page') === '1';
			if (next) expect(route.request().headers()['x-snapshot-revision']).toBe('first');
			const updatedAt = '2026-11-01T02:03:04Z';
			return route.fulfill({
				json: {
					thread: { title: 'Pages', updatedAt, snapshotRevision: next ? 'second' : 'first' },
					more: !next,
					content: [
						{
							role: 'user',
							content: next ? 'Different edition' : 'First page',
							createdAt: updatedAt,
							reactions: []
						}
					]
				}
			});
		});
		await page.goto(routePath);
		await expect(page.getByText('First page')).toBeVisible();
		await page.getByRole('button', { name: 'Load more messages' }).click();
		await expect(page.getByText('Failed to load shared conversation.')).toBeVisible();
		await expect(page.getByText('Different edition')).toHaveCount(0);
	});

	test('renders shared thread with messages', async ({ page }) => {
		await page.route('**/api/shared/view?*', (route) => {
			expect(route.request().url().includes(example)).toBe(false);
			expect(route.request().headers()['x-share-key'] === example).toBe(true);
			expect(route.request().headers().referer).toBeUndefined();
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					thread: { title: 'Shared Discussion' },
					more: false,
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
			});
		});

		const unsolicited: string[] = [];
		await page.route('https://**/*', (route) => {
			unsolicited.push(route.request().url());
			return route.abort();
		});
		await page.goto(routePath);

		await expect(page.getByText('Shared Discussion')).toBeVisible();
		expect(unsolicited).toEqual([]);
		await expect(page.getByText('What is machine learning?')).toBeVisible();
		await expect(
			page.getByText('Machine learning is a branch of artificial intelligence.')
		).toBeVisible();
	});

	test('shows shared conversation badge', async ({ page }) => {
		await page.route('**/api/shared/view?*', (route) => {
			expect(route.request().url().includes(example)).toBe(false);
			expect(route.request().headers()['x-share-key'] === example).toBe(true);
			expect(route.request().headers().referer).toBeUndefined();
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					thread: { title: 'Shared Discussion' },
					more: false,
					content: [],
					totalPages: 0,
					totalElements: 0,
					number: 0
				})
			});
		});

		await page.goto(routePath);
		await expect(page.getByText(/shared conversation/i)).toBeVisible();
	});

	test('shows CTA to start own conversation', async ({ page }) => {
		await page.route('**/api/shared/view?*', (route) => {
			expect(route.request().url().includes(example)).toBe(false);
			expect(route.request().headers()['x-share-key'] === example).toBe(true);
			expect(route.request().headers().referer).toBeUndefined();
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					thread: { title: 'Shared Discussion' },
					more: false,
					content: [],
					totalPages: 0,
					totalElements: 0,
					number: 0
				})
			});
		});

		await page.goto(routePath);
		const cta = page.getByText(/start your own conversation/i);
		await expect(cta).toBeVisible();
	});

	test('shows error for invalid share link', async ({ page }) => {
		await page.route('**/api/shared/view?*', (route) =>
			route.fulfill({
				status: 404,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Not found' })
			})
		);

		await page.goto(routePath);
		// Should show an error state — page remains visible (no crash)
		await expect(page.getByText(/share link has been revoked/)).toBeVisible();
	});

	test('shared view is read-only — no composer visible', async ({ page }) => {
		await page.route('**/api/shared/view?*', (route) => {
			expect(route.request().url().includes(example)).toBe(false);
			expect(route.request().headers()['x-share-key'] === example).toBe(true);
			expect(route.request().headers().referer).toBeUndefined();
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					thread: { title: 'Shared Discussion' },
					more: false,
					content: [],
					totalPages: 0,
					totalElements: 0,
					number: 0
				})
			});
		});

		await page.goto(routePath);

		// Composer should NOT be present in shared view
		const composer = page.locator('textarea, [contenteditable="true"]');
		await expect(composer).toHaveCount(0);
	});
});
