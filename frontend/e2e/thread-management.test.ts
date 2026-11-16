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

const THREADS = [
	{
		id: 't-1',
		title: 'First conversation',
		updatedAt: new Date().toISOString(),
		pinned: false,
		archived: false
	},
	{
		id: 't-2',
		title: 'Second conversation',
		updatedAt: new Date(Date.now() - 60_000).toISOString(),
		pinned: false,
		archived: false
	}
];

async function mockThreadList(page: import('@playwright/test').Page) {
	await page.route(/\/api\/threads(\?|$)/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					content: THREADS,
					totalPages: 1,
					totalElements: THREADS.length,
					number: 0
				})
			});
		}
		return route.continue();
	});
}

test.describe('Thread sidebar list', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockThreadList(page);
	});

	test('displays thread items in sidebar', async ({ page }) => {
		await page.goto('/');
		await expect(page.getByText('First conversation')).toBeVisible();
		await expect(page.getByText('Second conversation')).toBeVisible();
	});

	test('clicking a thread navigates to it', async ({ page }) => {
		await page.route('**/api/threads/t-1/messages*', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					content: [],
					totalPages: 0,
					totalElements: 0,
					number: 0
				})
			})
		);

		await page.goto('/');
		await page.getByText('First conversation').click();
		await expect(page).toHaveURL(/\/chat\/t-1/);
	});
});

test.describe('Thread context menu actions', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockThreadList(page);
	});

	test('rename thread via context menu', async ({ page }) => {
		let renamedTitle = '';
		await page.route('**/api/threads/t-1', (route) => {
			if (route.request().method() === 'PATCH') {
				const body = route.request().postDataJSON();
				renamedTitle = body.title;
				return route.fulfill({
					status: 200,
					contentType: 'application/json',
					body: JSON.stringify({ ...THREADS[0], title: body.title })
				});
			}
			return route.continue();
		});

		await page.goto('/');
		await page.locator('button[aria-label="Thread actions for First conversation"]').click();

		const menu = page.locator('[role="menu"][aria-label="Thread actions"]');
		await expect(menu).toBeVisible();
		await menu.getByText('Rename').click();

		const renameInput = page.locator('input[aria-label="Rename conversation"]');
		await expect(renameInput).toBeVisible();
		await renameInput.fill('Renamed thread');
		await renameInput.press('Enter');

		expect(renamedTitle).toBe('Renamed thread');
	});

	test('archive thread via context menu', async ({ page }) => {
		let archived = false;
		await page.route('**/api/threads/t-1/archive', (route) => {
			if (route.request().method() === 'POST') {
				archived = true;
				return route.fulfill({ status: 200, contentType: 'application/json', body: '{}' });
			}
			return route.continue();
		});

		await page.goto('/');
		await page.locator('button[aria-label="Thread actions for First conversation"]').click();
		await page.locator('[role="menu"]').getByText('Archive').click();

		expect(archived).toBe(true);
	});

	test('delete thread shows confirmation dialog', async ({ page }) => {
		let deleted = false;
		await page.route('**/api/threads/t-1', (route) => {
			if (route.request().method() === 'DELETE') {
				deleted = true;
				return route.fulfill({ status: 204 });
			}
			return route.continue();
		});

		await page.goto('/');
		await page.locator('button[aria-label="Thread actions for First conversation"]').click();
		await page.locator('[role="menu"]').getByText('Delete').click();

		// Confirm dialog should appear
		const dialog = page.locator('[role="alertdialog"]');
		await expect(dialog).toBeVisible();
		await dialog.getByRole('button', { name: /delete/i }).click();

		// Wait for the async DELETE request to complete
		await page.waitForTimeout(500);
		expect(deleted).toBe(true);
	});

	test('delete confirmation can be cancelled', async ({ page }) => {
		let deleted = false;
		await page.route('**/api/threads/t-1', (route) => {
			if (route.request().method() === 'DELETE') {
				deleted = true;
				return route.fulfill({ status: 204 });
			}
			return route.continue();
		});

		await page.goto('/');
		await page.locator('button[aria-label="Thread actions for First conversation"]').click();
		await page.locator('[role="menu"]').getByText('Delete').click();

		const dialog = page.locator('[role="alertdialog"]');
		await expect(dialog).toBeVisible();
		await dialog.getByRole('button', { name: /cancel/i }).click();

		await expect(dialog).not.toBeVisible();
		expect(deleted).toBe(false);
	});

	test('pin thread via context menu', async ({ page }) => {
		let pinned = false;
		await page.route('**/api/threads/t-1', (route) => {
			if (route.request().method() === 'PATCH') {
				const body = route.request().postDataJSON();
				if (body.pinned !== undefined) {
					pinned = body.pinned;
				}
				return route.fulfill({
					status: 200,
					contentType: 'application/json',
					body: JSON.stringify({ ...THREADS[0], pinned: body.pinned })
				});
			}
			return route.continue();
		});

		await page.goto('/');
		await page.locator('button[aria-label="Thread actions for First conversation"]').click();
		await page.locator('[role="menu"]').getByText('Pin').click();

		expect(pinned).toBe(true);
	});
});
