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

		await expect.poll(() => archived).toBe(true);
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
	const confirmation = 'a'.repeat(64);
	let stale = true;

	let published = false;
	const current = () => ({
		policy: { defaultHours: 168, shareEnabled: true, operatorEnabled: true, revision: 0 },
		status: published ? 'active' : 'none',
		publicationId: published ? 'public' : null,
		shareId: published ? 'published' : null,
		serverTime: new Date().toISOString(),
		expiresAt: new Date(Date.now() + 3600_000).toISOString()
	});
	await page.route(/\/api\/threads\/t-1\/share(?:\/review)?(?:\?.*)?$/, (route) => {
		if (route.request().url().includes('/share/review?'))
			return route.fulfill({
				json: {
					title: 'First conversation',
					previousTitle: 'Old title',
					confirmation,
					changes: [
						{
							status: 'Changed',
							before: { role: 'ASSISTANT', content: 'Old', reactions: [] },
							after: {
								role: 'ASSISTANT',
								content: 'Proposed text',
								reactions: [],
								canvases: [{ title: 'Report', version: 2, content: '<script>private</script>' }]
							}
						}
					]
				}
			});
		if (route.request().url().includes('action=CREATE'))
			expect(route.request().headers()['x-snapshot-review']).toBe(confirmation);
		if (route.request().url().includes('action=UPDATE')) {
			expect(route.request().headers()['x-snapshot-review']).toBe(confirmation);
			if (stale) return route.fulfill({ status: 409, json: {} });
		}
		if (route.request().method() === 'GET') return route.fulfill({ json: current() });
		if (route.request().method() === 'DELETE') {
			if (failRevoke) return route.fulfill({ status: 409, json: { message: 'Conflict' } });
			return route.fulfill({ status: 204 });
		}
		createCount++;
		published = true;
		return route.fulfill({ json: current() });
	});
	await page.goto('/');
	const open = async () => {
		await page.getByText('First conversation').hover();
		await page.getByLabel('Thread actions for First conversation').click();
		await page.getByText('Share', { exact: true }).click();
	};
	await open();
	await page.getByText('Review publication').click();
	await expect(page.getByRole('region', { name: 'Proposed public content' })).toContainText(
		'Proposed text'
	);
	await page.getByRole('button', { name: 'Cancel', exact: true }).click();
	await expect(page.getByLabel('Share URL')).toHaveCount(0);
	await page.getByText('Review publication').click();
	await page.getByRole('button', { name: 'Confirm publication' }).click();
	const url = page.getByLabel('Share URL');
	await expect(url).toHaveValue(/\/shared\/view#published$/);
	await page.getByText('Done', { exact: true }).click();
	await open();
	await expect(url).toBeVisible();
	expect(createCount).toBe(1);
	await page.getByLabel('Include Canvas source as read-only text').check();
	const preview = page.getByRole('button', { name: 'Update snapshot' });
	await preview.click();
	await expect(page.getByText('Proposed text')).toBeVisible();
	await expect(page.getByText('<script>private</script>')).toBeVisible();
	await page.getByRole('button', { name: 'Cancel', exact: true }).click();
	await expect(url).toBeVisible();
	expect(createCount).toBe(1);
	await preview.click();
	const confirm = page.getByRole('button', { name: 'Confirm update' });
	await confirm.click();
	await expect(page.getByText(/Update not confirmed/)).toBeVisible();
	const canvas = page.getByLabel('Include Canvas source as read-only text');
	await expect(canvas).toBeEnabled();
	await expect(canvas).not.toBeChecked();
	stale = false;
	await canvas.check();
	const update = page.waitForRequest((r) => r.url().includes('action=UPDATE'));
	await page.getByRole('button', { name: 'Update snapshot' }).click();
	await confirm.click();
	expect(new URL((await update).url()).searchParams.get('includeCanvas')).toBe('true');
	await page.getByText('Revoke link').click();
	await expect(page.getByText('Failed to revoke share link')).toBeVisible();
	await expect(url).toBeVisible();
	failRevoke = false;
	await page.getByText('Revoke link').click();
	await expect(page.getByText(/Link revoked/)).toBeVisible();
});

test('thread drafts survive quick navigation, history and reload without crossing contexts', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	await mockThreadList(page);
	await page.route('**/api/threads/*/messages*', (r) =>
		r.fulfill({ json: { content: [], number: 0, totalPages: 0 } })
	);
	await page.goto('/chat/t-1');
	const input = page.getByLabel('Message input');
	await input.fill('North unsent');
	await page.getByText('Second conversation', { exact: true }).click();
	await expect(input).toHaveValue('');
	await page.goBack();
	await expect(input).toHaveValue('North unsent');
	await input.fill('North latest');
	await page.goForward();
	await expect(page).toHaveURL(/chat\/t-2$/);
	await expect(input).toHaveValue('');
	await input.fill('South only');
	await page.reload();
	await expect(input).toHaveValue('South only');
	await page.getByText('First conversation', { exact: true }).click();
	await expect(input).toHaveValue('North latest');
});

test('deleting the active conversation allows immediate delivery to a fresh conversation', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	await mockThreadList(page);
	let deleted = false;
	await page.route('**/api/threads/t-1/messages*', (r) =>
		deleted
			? r.fulfill({ status: 404, json: {} })
			: r.fulfill({ json: { content: [], number: 0, totalPages: 0 } })
	);
	await page.route('**/api/threads/t-1', (r) => {
		deleted = true;
		return r.fulfill({ status: 204 });
	});
	await page.route('**/api/threads', (r) => r.fulfill({ json: { id: 'fresh', title: 'Fresh' } }));
	await page.route('**/api/v1/chat/completions', (r) =>
		r.fulfill({ contentType: 'text/event-stream', body: 'data: [DONE]\n\n' })
	);
	await page.route('**/api/threads/fresh/messages*', (r) =>
		r.fulfill({
			json: {
				content: [
					{ id: 'new', role: 'USER', content: 'After removal', createdAt: new Date().toISOString() }
				],
				number: 0,
				totalPages: 1
			}
		})
	);
	await page.goto('/chat/t-1');
	const input = page.getByLabel('Message input');
	await input.fill('Do not send');
	await page.getByLabel('Thread actions for First conversation').click();
	await page.locator('[role=menu]').getByText('Delete').click();
	await page
		.getByRole('alertdialog')
		.getByRole('button', { name: /delete/i })
		.click();
	await expect(page).toHaveURL('/');
	await expect(page.getByText('First conversation', { exact: true })).toHaveCount(0);
	await expect(input).toHaveValue('');
	await input.fill('After removal');
	const request = page.waitForRequest('**/api/v1/chat/completions');
	await input.press('Enter');
	expect((await request).postDataJSON()).toMatchObject({
		chat_id: 'fresh',
		messages: [{ content: 'After removal' }]
	});
	await expect(page).toHaveURL('/chat/fresh');
	await expect(page.getByText('After removal', { exact: true })).toBeVisible();
	await page.goto('/chat/t-1');
	await expect(page).toHaveURL('/');
	await expect(input).toHaveValue('');
});

test('restore refreshes the recent list before returning from the archive', async ({ page }) => {
	await mockAuthenticatedApi(page);
	let archived = true;
	await page.route(/\/api\/threads\?/, (r) => {
		const content = r.request().url().includes('archived=true') === archived ? [THREADS[0]] : [];
		return r.fulfill({ json: { content, number: 0, totalPages: 1 } });
	});
	await page.route('**/api/threads/batch/unarchive', (r) => {
		archived = false;
		return r.fulfill({ json: {} });
	});
	await page.goto('/archived');
	await page.getByRole('button', { name: 'Restore' }).click();
	await expect(page.getByText('No archived conversations')).toBeVisible();
	await page.getByLabel('Back to conversations').click();
	await expect(page.getByText('First conversation', { exact: true })).toBeVisible();
});

test('missing project ends loading and offers a way back', async ({ page }) => {
	await mockAuthenticatedApi(page);
	await page.route('**/api/projects/gone', (r) => r.fulfill({ status: 404, json: {} }));
	await page.goto('/projects/gone');
	await expect(page.getByText('Project unavailable')).toBeVisible();
	await page.getByRole('button', { name: 'Back to conversations' }).click();
	await expect(page).toHaveURL('/');
	await expect(page.getByLabel('Message input')).toBeEditable();
});

test('archiving a project returns new chats to the personal workspace', async ({ page }) => {
	await mockAuthenticatedApi(page);
	const project = { id: 'bay', name: 'North Bay', ownerId: 'e2e-user', archived: false };
	await page.route(/\/api\/projects\?/, (r) =>
		r.fulfill({ json: { content: project.archived ? [] : [project], number: 0, totalPages: 1 } })
	);
	await page.route('**/api/projects/bay', (r) => r.fulfill({ json: project }));
	await page.route('**/api/projects/bay/archive', (r) => {
		project.archived = true;
		return r.fulfill({ json: project });
	});
	await page.route('**/api/threads', (r) =>
		r.fulfill({ json: { id: 'personal', title: 'Personal' } })
	);
	await page.route('**/api/v1/chat/completions', (r) =>
		r.fulfill({ contentType: 'text/event-stream', body: 'data: [DONE]\n\n' })
	);
	await page.route('**/api/threads/personal/messages*', (r) =>
		r.fulfill({
			json: {
				content: [
					{
						id: 'posted',
						role: 'USER',
						content: 'Personal after archive',
						createdAt: new Date().toISOString()
					}
				],
				number: 0,
				totalPages: 1
			}
		})
	);
	await page.goto('/projects/bay');
	await page.getByRole('tab', { name: 'Settings' }).click();
	await page.getByRole('button', { name: 'Archive', exact: true }).click();
	await expect(page).toHaveURL('/');
	await expect(page.locator('.switcher-trigger')).toContainText('Nyravio');
	await page.reload();
	await expect(page.getByRole('heading', { name: 'How can I help you?' })).toBeVisible();
	const input = page.getByLabel('Message input');
	// Same-route navigation replaces the composer and invalidates an outstanding thread start.
	const previous = await input.evaluateHandle((element) => element);
	await page.getByRole('button', { name: 'New chat', exact: true }).click();
	await page.waitForFunction((element) => !element.isConnected, previous);
	await previous.dispose();
	await input.fill('Personal after archive');
	const request = page.waitForRequest('**/api/threads');
	await input.press('Enter');
	expect((await request).postDataJSON()).toEqual({ deferUntilFirstTurn: true });
	await expect(page).toHaveURL('/chat/personal');
	await expect(page.getByText('Personal after archive', { exact: true })).toBeVisible();
	await page.goto('/projects/bay');
	await expect(page.getByText('Archived', { exact: true })).toBeVisible();
	await expect(page.getByText('New conversation', { exact: true })).toHaveCount(0);
	await expect(page.locator('.switcher-trigger')).toContainText('Nyravio');
});

test('new conversations keep distinct drafts for personal and project workspaces', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	const projects = ['North Bay', 'South Bay'].map((name, i) => ({
		id: String(i),
		name,
		archived: false
	}));
	await page.route(/\/api\/projects\?/, (r) =>
		r.fulfill({ json: { content: projects, number: 0, totalPages: 1 } })
	);
	for (const project of projects)
		await page.route('**/api/projects/' + project.id, (r) => r.fulfill({ json: project }));
	await page.goto('/');
	const input = page.getByLabel('Message input');
	const switcher = page.locator('.switcher-trigger');
	await input.fill('Personal draft');
	for (const [name, expected, next] of [
		['North Bay', '', 'North draft'],
		['South Bay', '', 'South draft'],
		['North Bay', 'North draft', 'North latest']
	]) {
		await switcher.click();
		await page.getByRole('option', { name }).click();
		await expect(switcher).toHaveText(name);
		await page.getByRole('button', { name: 'New conversation' }).click();
		await expect(page).toHaveURL('/');
		await expect(switcher).toHaveText(name);
		await expect(input).toHaveValue(expected);
		await input.fill(next);
	}
	await expect(input).toHaveValue('North latest');
	await switcher.click();
	await page.getByRole('option', { name: 'Personal' }).click();
	await expect(switcher).toHaveText('Nyravio');
	await expect(input).toHaveValue('Personal draft');
	await input.clear();
	await page.reload();
	await expect(input).toHaveValue('');
});

test('search switches project, thread and draft together before sending', async ({ page }) => {
	await mockAuthenticatedApi(page);
	const projects = [
		{ id: 'north', name: 'North Bay' },
		{ id: 'south', name: 'South Bay' }
	];
	const threads = THREADS.map((t, i) => ({ ...t, projectId: projects[i].id }));
	const history = [['RavenA44'], ['EagleB87']];
	await page.route(/\/api\/projects\?/, (r) =>
		r.fulfill({ json: { content: projects, number: 0, totalPages: 1 } })
	);
	await page.route(/\/api\/threads\?/, (r) =>
		r.fulfill({ json: { content: threads, number: 0, totalPages: 1 } })
	);
	for (const [i, thread] of threads.entries()) {
		await page.route('**/api/threads/' + thread.id + '/messages*', (r) =>
			r.fulfill({
				json: {
					content: history[i]
						.map((content, j) => ({
							id: thread.id + '-' + j,
							role: 'USER',
							content,
							createdAt: thread.updatedAt
						}))
						.reverse(),
					number: 0,
					totalPages: 1
				}
			})
		);
	}
	await page.route('**/api/search/conversations?*', (r) => {
		const i = r.request().url().includes('EagleB87') ? 1 : 0;
		return r.fulfill({
			json: {
				results: [{ ...threads[i], threadId: threads[i].id, snippet: history[i][0] }],
				total: 1
			}
		});
	});
	await page.route('**/api/v1/chat/completions', (r) => {
		const body = r.request().postDataJSON();
		expect(body.chat_id).toBe('t-2');
		expect(body.messages).toEqual([{ role: 'user', content: 'South only' }]);
		expect(body.file_ids).toBeUndefined();
		history[1].push(body.messages[0].content);
		return r.fulfill({ contentType: 'text/event-stream', body: 'data: [DONE]\n\n' });
	});
	const jump = async (i: number) => {
		await page.getByRole('button', { name: 'Search conversations' }).click();
		await page.locator('.search-input').fill(history[i][0]);
		await page.locator('.search-result-item').getByText(threads[i].title).click();
		await expect(page).toHaveURL('/chat/' + threads[i].id);
		await expect(page.locator('.switcher-trigger')).toHaveText(projects[i].name);
		await expect(page.getByRole('listbox', { name: 'Search results' })).toBeHidden();
		await expect(page.getByText(history[i][0], { exact: true })).toBeVisible();
	};
	await page.goto('/chat/t-1');
	const input = page.getByLabel('Message input');
	await expect(page.locator('.switcher-trigger')).toHaveText('North Bay');
	await input.fill('North unsent 456');
	await expect
		.poll(() => page.evaluate(() => Object.values(localStorage).includes('North unsent 456')))
		.toBe(true);
	await page.reload();
	await expect(input).toHaveValue('North unsent 456');
	await input.fill('North latest');
	await jump(1);
	await expect(input).toHaveValue('');
	await input.fill('South only');
	await input.press('Enter');
	await expect.poll(() => history[1]).toEqual(['EagleB87', 'South only']);
	await page.reload();
	await expect(page.getByText('South only', { exact: true })).toBeVisible();
	await expect(input).toHaveValue('');
	await jump(0);
	await expect(input).toHaveValue('North latest');
	await expect(page.getByText('South only', { exact: true })).toHaveCount(0);
});
