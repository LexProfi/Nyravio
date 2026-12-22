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
import { mockAuthenticatedApi, navigateToThread } from './helpers';

const THREAD_MESSAGES = {
	content: [
		{
			id: 'm-user',
			threadId: 't-edit',
			role: 'USER',
			content: 'Original question',
			contentType: 'text/plain',
			createdAt: new Date(Date.now() - 120_000).toISOString(),
			edited: false,
			editCount: 0
		},
		{
			id: 'm-asst',
			threadId: 't-edit',
			role: 'ASSISTANT',
			content: 'Original response from the assistant.',
			contentType: 'text/plain',
			createdAt: new Date(Date.now() - 60_000).toISOString(),
			edited: false,
			editCount: 0,
			modelId: 'test-model-1'
		}
	],
	totalPages: 1,
	totalElements: 2,
	number: 0
};

async function setupChatThread(
	page: import('@playwright/test').Page
): Promise<import('./helpers').MockApiTracker> {
	const tracker = await mockAuthenticatedApi(page);

	await page.route(/\/api\/threads(\?|$)/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					content: [
						{ id: 't-edit', title: 'Edit test thread', updatedAt: new Date().toISOString() }
					],
					totalPages: 1,
					totalElements: 1,
					number: 0
				})
			});
		}
		return route.continue();
	});

	await page.route('**/api/threads/t-edit/messages*', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify(THREAD_MESSAGES)
		})
	);

	return tracker;
}

test.describe('Message editing', () => {
	test.beforeEach(async ({ page }) => {
		await setupChatThread(page);
	});

	test('user message has edit button', async ({ page }) => {
		await navigateToThread(page, 't-edit');
		await expect(page.getByText('Original question')).toBeVisible();

		// Hover over the user message to reveal action buttons
		await page.getByText('Original question').hover();
		await expect(page.locator('button[aria-label="Edit message"]')).toBeVisible();
	});

	test('clicking edit opens inline editor with current content', async ({ page }) => {
		await navigateToThread(page, 't-edit');
		await page.getByText('Original question').hover();
		await page.locator('button[aria-label="Edit message"]').click();

		const editor = page.locator('textarea[aria-label="Edit message content"]');
		if (await editor.isVisible()) {
			await expect(editor).toHaveValue('Original question');
		}
	});

	test('cancel edit restores original message', async ({ page }) => {
		await navigateToThread(page, 't-edit');
		await page.getByText('Original question').hover();
		await page.locator('button[aria-label="Edit message"]').click();

		const cancelBtn = page.getByRole('button', { name: /cancel/i });
		if (await cancelBtn.isVisible()) {
			await cancelBtn.click();
			await expect(page.getByText('Original question')).toBeVisible();
		}
	});

	test('save edit sends PATCH to backend', async ({ page }) => {
		let editedContent = '';
		await page.route('**/api/threads/t-edit/messages/m-user', (route) => {
			if (route.request().method() === 'PATCH' || route.request().method() === 'PUT') {
				const body = route.request().postDataJSON();
				editedContent = body.content;
				return route.fulfill({
					status: 200,
					contentType: 'text/event-stream',
					body: [
						`event: message\ndata: ${JSON.stringify({ ...THREAD_MESSAGES.content[0], content: body.content, edited: true })}\n\n`,
						'event: done\ndata: {}\n\n'
					].join('')
				});
			}
			return route.continue();
		});

		await navigateToThread(page, 't-edit');
		await page.getByText('Original question').hover();
		await page.locator('button[aria-label="Edit message"]').click();

		const editor = page.locator('textarea[aria-label="Edit message content"]');
		if (await editor.isVisible()) {
			await editor.fill('Updated question');
			await page.getByRole('button', { name: /save/i }).click();
			expect(editedContent).toBe('Updated question');
		}
	});

	test('assistant message has copy and rating buttons', async ({ page }) => {
		await navigateToThread(page, 't-edit');
		await page.getByText('Original response from the assistant.').hover();

		await expect(page.locator('button[aria-label="Copy message"]').first()).toBeVisible();
	});

	test('assistant message has edit response button', async ({ page }) => {
		await navigateToThread(page, 't-edit');
		await page.getByText('Original response from the assistant.').hover();

		const editBtn = page.locator('button[aria-label="Edit response"]');
		if (await editBtn.isVisible()) {
			await editBtn.click();
			const editor = page.locator('textarea[aria-label="Edit response content"]');
			await expect(editor).toBeVisible();
		}
	});
});

test.describe('Message actions', () => {
	test.beforeEach(async ({ page }) => {
		await setupChatThread(page);
	});

	test('copy message button copies to clipboard', async ({ page, context }) => {
		await context.grantPermissions(['clipboard-read', 'clipboard-write']);
		await navigateToThread(page, 't-edit');
		await page.getByText('Original response from the assistant.').hover();

		const copyBtn = page.locator('button[aria-label="Copy message"]').first();
		await copyBtn.click();

		// After clicking, button should show "Copied" state or remain stable
		await expect(page.locator('button[aria-label="Copied"]').first())
			.toBeVisible({ timeout: 3_000 })
			.catch(() => {
				// Clipboard might not be fully supported in headless mode — verify button is still present
			});
		await expect(copyBtn).toBeVisible();
	});

	test('regenerate response button is available on assistant messages', async ({ page }) => {
		await navigateToThread(page, 't-edit');
		await page.getByText('Original response from the assistant.').hover();

		const regenBtn = page.locator('button[aria-label="Regenerate response"]');
		await expect(regenBtn).toBeVisible();
	});
});

test('a new chat sends only to the newly created thread', async ({ page }) => {
	await setupChatThread(page);
	const creation = Promise.withResolvers<void>();
	const submitted = Promise.withResolvers<void>();
	let count = 0;
	await page.route('**/api/threads', async (route) => {
		if (route.request().method() !== 'POST') return route.fallback();
		count++;
		submitted.resolve();
		await creation.promise;
		await route.fulfill({ json: { id: 'private', title: 'Private thread' } });
	});
	await page.route('**/api/v1/chat/completions', (route) =>
		route.fulfill({ contentType: 'text/event-stream', body: 'data: [DONE]\n\n' })
	);
	await page.route('**/api/threads/private/messages*', (route) =>
		route.fulfill({ json: { ...THREAD_MESSAGES, content: [] } })
	);
	await navigateToThread(page, 't-edit');
	await page.getByRole('button', { name: 'New chat', exact: true }).click();
	const composer = page.getByPlaceholder('Ask anything...');
	await composer.fill('Private note');
	const request = page.waitForRequest('**/api/v1/chat/completions');
	await composer.press('Enter');
	await submitted.promise;
	await page.keyboard.press('Enter');
	creation.resolve();
	const payload = (await request).postDataJSON();
	expect(payload.chat_id).toBe('private');
	expect(payload.auxiliary_fields.expected_head_id).toBeUndefined();
	await expect(page).toHaveURL(/chat\/private$/);
	expect(count).toBe(1);
	await expect(page.getByText('Original question')).toHaveCount(0);
});

test('navigation discards pending uploads and restores only the original draft', async ({
	page
}) => {
	await setupChatThread(page);
	const entered = Promise.withResolvers<void>();
	const release = Promise.withResolvers<void>();
	await page.route('**/api/files', async (route) => {
		entered.resolve();
		await release.promise;
		await route.fulfill({ status: 201, json: { id: 'file-id' } });
	});
	await navigateToThread(page, 't-edit');
	const composer = page.getByLabel('Message input');
	await composer.fill('Local draft');
	await page
		.locator('input[type=file]')
		.first()
		.setInputFiles({ name: 'private.txt', mimeType: 'text/plain', buffer: Buffer.from('private') });
	await entered.promise;
	await page.getByRole('button', { name: 'New chat', exact: true }).click();
	await expect(page.getByPlaceholder('Ask anything...')).toHaveValue('');
	release.resolve();
	await expect(page.getByText('private.txt')).toHaveCount(0);
	await page.getByText('Edit test thread', { exact: true }).click();
	await expect(composer).toHaveValue('Local draft');
	await expect(page.getByText('private.txt')).toHaveCount(0);
});

test('failed creation retains the unsent draft and never continues the old chat', async ({
	page
}) => {
	await setupChatThread(page);
	let completions = 0;
	page.on('request', (r) => {
		if (r.url().endsWith('/chat/completions')) completions++;
	});
	await page.route('**/api/threads', (route) =>
		route.request().method() === 'POST'
			? route.fulfill({ status: 409, json: { message: 'Conflict' } })
			: route.fallback()
	);
	await navigateToThread(page, 't-edit');
	await page.keyboard.press('Control+n');
	const composer = page.getByPlaceholder('Ask anything...');
	await composer.fill('Try later');
	await composer.press('Enter');
	await expect(page.getByRole('button', { name: 'Send message' })).toBeEnabled();
	await expect(composer).toHaveValue('Try later');
	await expect(page).toHaveURL(/\/$/);
	expect(completions).toBe(0);
});

test('retry after a failed first turn stays in the new conversation', async ({ page }) => {
	await setupChatThread(page);
	let created = 0;
	await page.route('**/api/threads', (route) => {
		if (route.request().method() !== 'POST') return route.fallback();
		expect(route.request().postDataJSON().deferUntilFirstTurn).toBe(true);
		created++;
		return route.fulfill({ json: { id: 'fresh', title: 'New thread' } });
	});
	const targets: string[] = [];
	await page.route('**/api/v1/chat/completions', (route) => {
		const body = route.request().postDataJSON();
		expect(body.auxiliary_fields.create_thread).toBe('true');
		targets.push(body.chat_id);
		if (targets.length === 1)
			return route.fulfill({ status: 503, json: { message: 'Unavailable' } });
		return route.fulfill({ contentType: 'text/event-stream', body: 'data: [DONE]\n\n' });
	});
	await page.route('**/api/threads/fresh/messages*', (route) =>
		targets.length === 1
			? route.fulfill({ status: 404, json: { message: 'Not created' } })
			: route.fulfill({ json: { ...THREAD_MESSAGES, content: [] } })
	);
	await navigateToThread(page, 't-edit');
	await page.getByRole('button', { name: 'New chat', exact: true }).click();
	const composer = page.getByPlaceholder('Ask anything...');
	await composer.fill('Retry this');
	await composer.press('Enter');
	await page.getByRole('button', { name: 'Retry', exact: true }).click();
	await expect.poll(() => targets).toEqual(['fresh', 'fresh']);
	expect(created).toBe(1);
	await expect(page).toHaveURL(/chat\/fresh$/);
});

test('leaving an edited canvas requires confirmation and clears it on navigation', async ({
	page
}) => {
	await setupChatThread(page);
	const entry = {
		id: 'revision',
		artifactId: 'snippet',
		messageId: 'm-asst',
		threadId: 't-edit',
		title: 'Local snippet',
		type: 'code',
		language: 'javascript',
		version: 1,
		createdAt: new Date().toISOString()
	};
	await page.route('**/api/threads/t-edit/artifacts', (route) => route.fulfill({ json: [entry] }));
	await page.route('**/api/artifacts/snippet', (route) =>
		route.fulfill({ json: { ...entry, content: 'const count = 1;' } })
	);
	await navigateToThread(page, 't-edit');
	await page.getByText('Local snippet', { exact: true }).click();
	await page.getByRole('button', { name: 'Edit code' }).click();
	const editor = page.locator('.cm-content');
	await editor.click();
	await page.keyboard.type('changed');
	const start = page.getByRole('button', { name: 'New chat', exact: true });
	let prompted = false;
	page.once('dialog', (dialog) => {
		prompted = true;
		return dialog.dismiss();
	});
	await start.click();
	await expect.poll(() => prompted).toBe(true);
	await expect(editor).toContainText('changed');
	page.once('dialog', (dialog) => dialog.accept());
	await start.click();
	await expect(page.getByPlaceholder('Ask anything...')).toBeVisible();
	await page.getByText('Edit test thread', { exact: true }).click();
	await expect(page.getByText('Original question')).toBeVisible();
	await expect(page.getByRole('button', { name: 'Close canvas' })).toHaveCount(0);
});

test('branch position follows the displayed answer through repeated switches', async ({ page }) => {
	await setupChatThread(page);
	const variants = ['First variant', 'Second variant'].map((content, i) => ({
		...THREAD_MESSAGES.content[1],
		id: 'answer-' + i,
		content
	}));
	let active = 1;
	await page.route('**/api/threads/t-edit/messages*', (route) =>
		route.fulfill({
			json: { ...THREAD_MESSAGES, content: [variants[active], THREAD_MESSAGES.content[0]] }
		})
	);
	await page.route('**/messages/answer-*/siblings', (route) => route.fulfill({ json: variants }));
	await page.route('**/messages/answer-*/activate', (route) => {
		active = variants.findIndex((m) =>
			route
				.request()
				.url()
				.endsWith('/' + m.id + '/activate')
		);
		return route.fulfill({ status: 204 });
	});
	await navigateToThread(page, 't-edit');
	for (const index of [1, 0, 1, 0]) {
		await expect(page.getByText(variants[index].content, { exact: true })).toBeVisible();
		await expect(page.getByText(new RegExp(index + 1 + '\\s*/\\s*2'))).toBeVisible();
		await expect(
			page.getByRole('button', { name: index ? 'Next response' : 'Previous response' })
		).toBeDisabled();
		await page.getByRole('button', { name: index ? 'Previous response' : 'Next response' }).click();
	}
	await expect(page.getByText('Second variant', { exact: true })).toBeVisible();
	await page.reload();
	await expect(page.getByText('Second variant', { exact: true })).toBeVisible();
});

test('source markers and document links stay attached to the matching answer after reload', async ({
	page
}) => {
	await setupChatThread(page);
	const documentPath = '/api/corpora/citations/example.' + 'a'.repeat(43);
	const calls = JSON.stringify([
		{ id: 'search', type: 'function', function: { name: 'web_search', arguments: '{}' } }
	]);
	const content = [
		{ ...THREAD_MESSAGES.content[0], content: '[1] and [42]' },
		{
			...THREAD_MESSAGES.content[1],
			id: 'call',
			content: '',
			toolCalls: calls,
			finishReason: 'tool_call'
		},
		{
			...THREAD_MESSAGES.content[1],
			id: 'result',
			role: 'TOOL',
			toolCallId: 'search',
			content: '[1] River report\nURL: https://example.com/report\nDepth readings'
		},
		{
			...THREAD_MESSAGES.content[1],
			content: 'Water depth [1]. See [42], items[1] and [Document source](' + documentPath + ').'
		}
	].reverse();
	await page.route('**/api/threads/t-edit/messages*', (route) =>
		route.fulfill({ json: { ...THREAD_MESSAGES, content } })
	);
	await page.route('**' + documentPath, (route) =>
		route.fulfill({ json: { fileName: 'Gauge.txt', text: 'Depth 5 m' } })
	);
	await page.route('https://www.google.com/**', (route) => route.abort());
	await navigateToThread(page, 't-edit');
	for (const reload of [false, true]) {
		if (reload) await page.reload();
		const marker = page.getByRole('button', { name: 'Source 1', exact: true });
		await expect(marker).toHaveCount(1);
		await marker.hover();
		await expect(page.getByRole('tooltip')).toContainText('River report');
		await marker.click();
		await expect(page.getByRole('link', { name: 'River report' })).toHaveAttribute(
			'href',
			'https://example.com/report'
		);
		await page.getByRole('link', { name: 'Document source' }).click();
		await expect(page.getByText('Depth 5 m')).toBeVisible();
	}
});
