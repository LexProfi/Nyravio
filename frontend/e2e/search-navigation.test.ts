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
const project = {
	id: 'bay',
	name: 'North Bay — ' + 'СевероЗападныйМорскойПуть'.repeat(3),
	ownerId: 'e2e-user',
	archived: false
};
const thread = {
	id: 'arctic',
	title: 'Arctic',
	projectId: project.id,
	updatedAt: new Date().toISOString()
};
const row = (id: string, content: string) => ({
	id,
	threadId: thread.id,
	role: 'USER',
	content,
	createdAt: thread.updatedAt,
	siblingIds: [id]
});
const recent = Array.from({ length: 24 }, (_, i) => row('r' + i, 'Section ' + i));
const older = [row('second', 'Маяк742 repeated'), row('first', 'Маяк742 repeated')];

test.beforeEach(async ({ page }) => {
	await mockAuthenticatedApi(page);
	const list = (content: unknown[]) => ({ content, number: 0, totalPages: 1 });
	await page.route(/\/api\/projects\?/, (r) => r.fulfill({ json: list([project]) }));
	await page.route('**/api/projects/bay', (r) => r.fulfill({ json: project }));
	await page.route(/\/api\/threads\?/, (r) => r.fulfill({ json: list([thread]) }));
	await page.route('**/api/threads/arctic/messages?*', (r) => {
		const params = new URL(r.request().url()).searchParams;
		const past = params.has('around') || params.get('page') === '1';
		return r.fulfill({
			json: { content: past ? older : recent, number: past ? 1 : 0, totalPages: 2 }
		});
	});
	await page.route('**/api/search/conversations?*', (r) => {
		const word = new URL(r.request().url()).searchParams.get('q');
		const match = word === 'Маяк742';
		return r.fulfill({
			json: {
				results: [
					{
						...thread,
						threadId: thread.id,
						messageId: match ? 'first' : null,
						snippet: match ? 'Маяк742 repeated' : 'Arctic'
					}
				],
				total: 1
			}
		});
	});
});

test('changing the query disarms the selected result before Enter', async ({ page }) => {
	await page.goto('/');
	await page.getByRole('button', { name: 'Search conversations' }).click();
	const input = page.locator('.search-input');
	await input.fill('Arctic');
	await expect(page.locator('.search-result-item')).toBeVisible();
	await input.fill('Маяк742');
	await input.press('Enter');
	await expect(page.locator('.search-result-item')).toContainText('Маяк742');
	await expect(page).toHaveURL('/');
	await input.fill('');
	await expect(page.locator('.search-result-item')).toHaveCount(0);
	await input.press('Escape');
	await page.getByRole('button', { name: 'Search conversations' }).click();
	await expect(input).toHaveValue('');
	await input.fill('Arctic');
	await expect(page.locator('.search-result-item')).toBeVisible();
	await input.press('ArrowDown');
	await input.press('ArrowUp');
	await input.press('Enter');
	await expect(page).toHaveURL('/chat/arctic');
	await expect(page.getByText('Section 0', { exact: true })).toBeInViewport();
});

test('a search hit opens its exact older message even with identical text', async ({ page }) => {
	const calls: string[] = [];
	page.on('request', (req) => {
		if (req.url().includes('/arctic/messages')) calls.push(req.url());
	});
	await page.goto('/');
	await page.getByRole('button', { name: 'Search conversations' }).click();
	await page.locator('.search-input').fill('Маяк742');
	await page.locator('.search-result-item').click();
	await expect(page.locator('.switcher-trigger')).toContainText('North Bay');
	const hit = page.locator('[data-search-hit="first"]');
	await expect(hit).toContainText('Маяк742 repeated');
	await expect(hit).toBeInViewport({ ratio: 0.9 });
	await expect(page.locator('[data-search-hit]')).toHaveCount(1);
	expect(calls).toHaveLength(2);
	await page.getByRole('button', { name: /scroll to bottom/i }).click();
	await expect(page.getByText('Section 0', { exact: true })).toBeInViewport();
});

for (const reading of [false, true])
	test(
		'reconciliation preserves ' + (reading ? 'a reading position' : 'following a long turn'),
		async ({ page }) => {
			const text = Array.from({ length: 48 }, (_, i) => 'Pacific coast ' + i).join('\n\n');
			const initial = [row('start', 'First question')];
			let completed = false;
			let releasePage!: () => void;
			const persisted = new Promise<void>((resolve) => {
				releasePage = resolve;
			});
			await page.route('**/api/threads/arctic/messages?*', async (r) => {
				if (completed) await persisted;
				return r.fulfill({
					json: {
						content: completed
							? [
									{ ...row('answer', 'Harbor confirmed'), role: 'ASSISTANT' },
									row('long', text),
									...initial
								]
							: initial,
						number: 0,
						totalPages: 1
					}
				});
			});
			let finish!: () => void;
			const hold = new Promise<void>((resolve) => {
				finish = resolve;
			});
			await page.route('**/api/v1/chat/completions', async (r) => {
				await hold;
				completed = true;
				await r.fulfill({ contentType: 'text/event-stream', body: 'data: [DONE]\n\n' });
			});
			await page.goto('/chat/arctic');
			await page.getByLabel('Message input').fill(text);
			await page.getByRole('button', { name: 'Send message' }).click();
			await expect(page.getByText('Pacific coast 47', { exact: true })).toBeInViewport();
			const log = page.getByRole('log');
			if (reading) {
				await log.evaluate((e) => (e.scrollTop = 420));
				await expect(page.locator('.scroll-pill')).toBeVisible();
			}
			const refreshing = page.waitForRequest('**/api/threads/arctic/messages?*');
			finish();
			await refreshing;
			try {
				await expect(log).toBeInViewport();
				if (!reading)
					await expect(page.getByText('Pacific coast 47', { exact: true })).toBeInViewport();
			} finally {
				releasePage();
			}
			await expect(page.getByText('Harbor confirmed', { exact: true })).toBeAttached();
			if (reading) {
				await expect.poll(() => log.evaluate((e) => e.scrollTop)).toBe(420);
				await page.locator('.scroll-pill').click();
			}
			await expect(page.getByText('Harbor confirmed', { exact: true })).toBeInViewport();
			await expect
				.poll(() =>
					page.getByRole('log').evaluate((e) => e.scrollHeight - e.scrollTop - e.clientHeight)
				)
				.toBeLessThan(4);
		}
	);

test('switching projects during search keeps only the latest results selectable', async ({
	page
}) => {
	let release!: () => void;
	const pending = new Promise<void>((resolve) => {
		release = resolve;
	});
	await page.route('**/api/search/conversations?*', async (r) => {
		const url = new URL(r.request().url());
		const scoped = url.searchParams.get('projectId') === 'bay';
		if (!scoped) await pending;
		await r.fulfill({
			json: {
				results: [
					{
						...thread,
						threadId: scoped ? 'arctic' : 'port',
						title: scoped ? 'North only' : 'Old port',
						projectId: scoped ? 'bay' : null,
						snippet: 'Harbor'
					}
				],
				total: 1
			}
		});
	});
	await page.goto('/');
	await page.getByRole('button', { name: 'Search conversations' }).click();
	const first = page.waitForRequest('**/api/search/conversations?*');
	const input = page.locator('.search-input');
	await input.fill('Harbor');
	const request = await first;
	await page.getByLabel('Filter by project').selectOption('bay');
	await expect(page.locator('.search-result-item')).toContainText('North only');
	const returned = page.waitForResponse((r) => r.request() === request);
	release();
	await (await returned).finished();
	await expect(page.locator('.search-result-item')).toHaveCount(1);
	await expect(page.locator('.search-result-item')).toContainText('North only');
	await input.press('Enter');
	await expect(page).toHaveURL('/chat/arctic');
	await expect(page.locator('.switcher-trigger')).toContainText('North Bay');
	await expect(page.getByText('Section 0', { exact: true })).toBeInViewport();
});

test('paging preserves the visible row and a new search overrides its saved offset', async ({
	page
}) => {
	await page.goto('/chat/arctic');
	const log = page.getByRole('log');
	const top = page.getByText('Section 23', { exact: true });
	await expect(page.getByText('Section 0', { exact: true })).toBeInViewport();
	await log.evaluate((el) => (el.scrollTop = 0));
	await expect(top).toBeInViewport();
	const y = await top.evaluate((e) => e.getBoundingClientRect().top);
	await page.getByRole('button', { name: 'Load earlier messages' }).click();
	await expect(page.getByText('Маяк742 repeated', { exact: true })).toHaveCount(2);
	await expect
		.poll(() =>
			top.evaluate((e, expected) => Math.abs(e.getBoundingClientRect().top - expected), y)
		)
		.toBeLessThan(2);
	await page.locator('.scroll-pill').click();
	await expect(page.getByText('Section 0', { exact: true })).toBeInViewport();
	await page.getByLabel('Message input').fill('North only');
	await page.getByRole('button', { name: 'Search conversations' }).click();
	await page.locator('.search-input').fill('Маяк742');
	await page.locator('.search-result-item').click();
	await expect(page.locator('[data-search-hit="first"]')).toBeInViewport();
	await expect(page.getByLabel('Message input')).toHaveValue('North only');
});

test('a stale message target leaves the active branch usable', async ({ page }) => {
	await page.route('**/api/threads/arctic/messages?*around=*', (r) =>
		r.fulfill({ status: 404, json: {} })
	);
	await page.goto('/');
	await page.getByRole('button', { name: 'Search conversations' }).click();
	await page.locator('.search-input').fill('Маяк742');
	await page.locator('.search-result-item').click();
	await expect(page.getByText('Message unavailable in the active conversation')).toBeInViewport();
	await expect(page.locator('[data-search-hit]')).toHaveCount(0);
	await expect(page.getByText('Section 0', { exact: true })).toBeInViewport();
	await expect(page.getByLabel('Message input')).toBeEditable();
});

test('a distant match fetches one page and leaves the gap explicit', async ({ page }) => {
	const requests: string[] = [];
	await page.route('**/api/threads/arctic/messages?*', (r) => {
		const params = new URL(r.request().url()).searchParams;
		const number = params.has('around') ? 8 : Number(params.get('page'));
		requests.push(params.get('around') ?? String(number));
		return r.fulfill({
			json: {
				number,
				totalPages: 9,
				content: number === 8 ? older : number === 0 ? recent : [row('middle', 'Middle history')]
			}
		});
	});
	await page.goto('/');
	await page.getByRole('button', { name: 'Search conversations' }).click();
	await page.locator('.search-input').fill('Маяк742');
	await page.locator('.search-result-item').click();
	await expect(page.locator('[data-search-hit="first"]')).toBeInViewport();
	expect(requests).toEqual(['0', 'first']);
	await page.getByRole('button', { name: 'Load intervening messages' }).click();
	await expect(page.getByText('Middle history', { exact: true })).toBeVisible();
	await expect(page.locator('[data-search-hit="first"]')).toBeInViewport();
	expect(requests).toEqual(['0', 'first', '1']);
});
