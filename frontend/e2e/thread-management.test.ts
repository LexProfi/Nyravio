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

test('the first folder can be cancelled, created, deleted and replaced', async ({ page }) => {
	await mockAuthenticatedApi(page);
	const submitted = Promise.withResolvers<void>();
	const created = Promise.withResolvers<void>();
	let folders: { id: string; name: string; expanded: boolean }[] = [];
	await page.route('**/api/folders**', async (route) => {
		const request = route.request();
		if (request.method() === 'DELETE') {
			folders = [];
			return route.fulfill({ status: 204 });
		}
		if (request.method() === 'POST') {
			submitted.resolve();
			await created.promise;
			const folder = { id: 'folder', name: request.postDataJSON().name, expanded: true };
			folders.push(folder);
			return route.fulfill({ json: folder });
		}
		return route.fulfill({ json: folders });
	});
	await page.goto('/');
	const add = page.getByRole('button', { name: 'Create new folder' });
	const input = page.getByLabel('New folder name');
	for (const key of ['Escape', 'Enter']) {
		await add.click();
		await input.fill(key === 'Enter' ? '  ' : 'Cancelled');
		await input.press(key);
		await expect(input).toBeHidden();
		expect(folders).toHaveLength(0);
	}
	for (const name of ['Trips', 'Reports']) {
		await add.click();
		await input.fill(name);
		await input.press('Enter');
		await submitted.promise;
		if (name === 'Trips') {
			await expect(page.getByRole('tree').getByText(name)).toHaveCount(0);
			created.resolve();
		}
		await expect(page.getByRole('tree').getByText(name)).toBeVisible();
		await expect.poll(() => folders.map((f) => f.name)).toEqual([name]);
		await page.reload();
		await page.getByText(name, { exact: true }).click({ button: 'right' });
		await page.getByText('Delete', { exact: true }).click();
		await page.getByRole('button', { name: 'Delete', exact: true }).click();
		await expect.poll(() => folders).toHaveLength(0);
		await expect(add).toBeVisible();
	}
});

test('a thread can move into a renamed subfolder and survives reload', async ({ page }) => {
	await mockAuthenticatedApi(page);
	await mockThreadList(page);
	const root = { id: 'root', name: 'Regions', expanded: true };
	const child = {
		id: 'child',
		name: 'New folder',
		expanded: true,
		parentFolderId: 'root',
		items: ''
	};
	let created = false;
	await page.route('**/api/folders', (route) => {
		if (route.request().method() === 'GET')
			return route.fulfill({ json: created ? [root, child] : [root] });
		if (route.request().postDataJSON().parentFolderId !== root.id)
			return route.fulfill({ status: 404 });
		created = true;
		return route.fulfill({ status: 201, json: child });
	});
	await page.route('**/api/folders/child', (route) => {
		child.name = route.request().postDataJSON().name;
		return route.fulfill({ json: child });
	});
	await page.route('**/api/folders/child/items', (route) => {
		child.items = JSON.stringify([route.request().postDataJSON()]);
		return route.fulfill({ json: child });
	});
	await page.goto('/');
	await page.getByText('Regions', { exact: true }).click({ button: 'right' });
	await page.getByText('New subfolder', { exact: true }).click();
	const name = page.getByLabel('Rename folder');
	await name.fill('Europe');
	await name.press('Enter');
	await expect.poll(() => child.name).toBe('Europe');
	await page.getByText('First conversation').hover();
	await page.getByLabel('Thread actions for First conversation').click();
	await page.getByText('Move to folder', { exact: true }).click();
	await page.getByRole('listbox').getByText('Europe').click();
	await expect.poll(() => child.items).not.toBe('');
	await page.reload();
	await expect(page.getByRole('tree').getByText('First conversation')).toBeVisible();
});

test('share link is current in the open dialog and survives reopening', async ({ page }) => {
	await mockAuthenticatedApi(page);
	await mockThreadList(page);
	let createCount = 0;
	let failRevoke = true;
	await page.route('**/api/threads/t-1/share', (route) => {
		if (route.request().method() === 'DELETE') {
			if (failRevoke) return route.fulfill({ status: 409, json: { message: 'Conflict' } });
			return route.fulfill({ status: 204 });
		}
		createCount++;
		return route.fulfill({ json: { shareId: 'published' } });
	});
	await page.goto('/');
	const open = async () => {
		await page.getByText('First conversation').hover();
		await page.getByLabel('Thread actions for First conversation').click();
		await page.getByText('Share', { exact: true }).click();
	};
	await open();
	await page.getByText('Create share link').click();
	const url = page.getByLabel('Share URL');
	await expect(url).toHaveValue(/\/shared\/published$/);
	await page.getByText('Done', { exact: true }).click();
	await open();
	await expect(url).toBeVisible();
	expect(createCount).toBe(1);
	await page.getByText('Revoke link').click();
	await expect(page.getByText('Failed to revoke share link')).toBeVisible();
	await expect(url).toBeVisible();
	failRevoke = false;
	await page.getByText('Revoke link').click();
	await expect(page.getByText(/Link revoked/)).toBeVisible();
});
