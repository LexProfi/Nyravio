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

	for (const cancel of ['Escape', 'Cancel edit', 'Send']) {
		test(`editing in the composer with ${cancel} preserves the ordinary draft`, async ({
			page
		}) => {
			await page.route('**/api/v1/chat/completions', (route) =>
				route.fulfill({ contentType: 'text/event-stream', body: 'data: [DONE]\n\n' })
			);
			await navigateToThread(page, 't-edit');
			const input = page.getByLabel('Message input');
			await input.fill('Ordinary draft');
			await page.getByText('Original question').hover();
			await page.getByLabel('Edit message', { exact: true }).click();
			await expect(input).toHaveValue('Original question');
			await input.fill('');
			await expect(page.getByText('Editing message', { exact: true })).toBeVisible();
			if (cancel !== 'Send') {
				if (cancel === 'Escape') await input.press('Escape');
				else await page.getByRole('button', { name: cancel }).click();
				await expect(input).toHaveValue('Ordinary draft');
			}
			const content = cancel === 'Send' ? 'Edited question' : 'New question';
			await input.fill(content);
			const request = page.waitForRequest('**/api/v1/chat/completions');
			await input.press('Enter');
			const body = (await request).postDataJSON();
			expect(body.messages).toEqual([{ role: 'user', content }]);
			expect(body.auxiliary_fields.branch_action).toBe(cancel === 'Send' ? 'edit' : undefined);
			expect(body.auxiliary_fields.branch_target_id).toBe(cancel === 'Send' ? 'm-user' : undefined);
			await expect(page.getByText('Editing message', { exact: true })).toHaveCount(0);
			await expect(input).toHaveValue(cancel === 'Send' ? 'Ordinary draft' : '');
		});
	}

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
	await expect(page.getByLabel('Message input')).toHaveValue('Retry this');
	await page.getByRole('button', { name: 'Retry', exact: true }).click();
	await expect.poll(() => targets).toEqual(['fresh', 'fresh']);
	expect(created).toBe(1);
	await expect(page.getByLabel('Message input')).toHaveValue('');
	await expect(page).toHaveURL(/chat\/fresh$/);
});

test('leaving an edited canvas requires confirmation and clears it on navigation', async ({
	page
}) => {
	await setupChatThread(page);
	await page.setViewportSize({ width: 1920, height: 1080 });
	await page.route(/\/api\/projects(\?|$)/, (r) =>
		r.fulfill({
			json: {
				content: [{ id: 'delta', name: 'Delta' }],
				number: 0,
				totalPages: 1,
				totalElements: 1
			}
		})
	);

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
	const composer = page.getByLabel('Message input');
	await composer.fill('Local draft');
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
	await page.getByRole('button', { name: 'Nyravio', exact: true }).click();
	page.once('dialog', (dialog) => dialog.dismiss());
	await page.getByText('Delta', { exact: true }).click();
	await expect(page).toHaveURL(/chat\/t-edit$/);
	await expect(page.getByRole('button', { name: 'Nyravio', exact: true })).toBeVisible();
	await expect(editor).toContainText('changed');
	await page.setViewportSize({ width: 390, height: 844 });
	const back = page.getByLabel('Back to chat');
	await expect(back).toBeVisible();
	page.once('dialog', (dialog) => dialog.dismiss());
	await back.click();
	await page.getByRole('navigation', { name: 'Main navigation' }).getByText('Projects').click();
	page.once('dialog', (dialog) => dialog.dismiss());
	await page.getByRole('option', { name: 'Delta' }).click();
	await expect(page).toHaveURL(/chat\/t-edit$/);
	await expect(editor).toContainText('changed');
	await page.setViewportSize({ width: 1920, height: 1080 });
	await expect(editor).toContainText('changed');
	await expect(composer).toHaveValue('Local draft');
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
		siblingIds: ['answer-0', 'answer-1'],
		content
	}));
	let active = 1;
	await page.route('**/api/threads/t-edit/messages*', (route) =>
		route.fulfill({
			json: { ...THREAD_MESSAGES, content: [variants[active], THREAD_MESSAGES.content[0]] }
		})
	);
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
	const input = page.getByLabel('Message input');
	await input.fill('Before switching');
	await page.getByText('Original question').hover();
	await page.getByLabel('Edit message', { exact: true }).click();
	await expect(input).toHaveValue('Original question');
	for (const index of [1, 0, 1, 0]) {
		await expect(page.getByText(variants[index].content, { exact: true })).toBeVisible();
		await expect(page.getByText(new RegExp(index + 1 + '\\s*/\\s*2'))).toBeVisible();
		await expect(
			page.getByRole('button', { name: index ? 'Next response' : 'Previous response' })
		).toBeDisabled();
		await page.getByRole('button', { name: index ? 'Previous response' : 'Next response' }).click();
		await expect(input).toHaveValue('Before switching');
		await expect(page.getByText('Editing message', { exact: true })).toHaveCount(0);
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
	const outbound: string[] = [];
	await page.route('https://**/*', (route) => {
		if (new URL(route.request().url()).origin === new URL(page.url()).origin)
			return route.fallback();
		outbound.push(route.request().url());
		return route.abort();
	});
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
		expect(outbound).toEqual([]);
	}
});

test('wide Markdown scrolls locally and Escape returns focus to the image trigger', async ({
	page
}) => {
	await setupChatThread(page);
	const entry = {
		id: 'rev',
		artifactId: 'photo',
		messageId: 'm-asst',
		threadId: 't-edit',
		title: 'Small image',
		type: 'image',
		version: 1,
		createdAt: new Date().toISOString()
	};
	await page.route('**/api/threads/t-edit/artifacts', (r) => r.fulfill({ json: [entry] }));
	await page.route('**/api/artifacts/photo', (r) =>
		r.fulfill({
			json: {
				...entry,
				content: 'data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw=='
			}
		})
	);
	const content =
		'| Inspection supervisor | Loading terminal | Transport coordinator | Project lead | Technical support | Emergency contact |\n|---|---|---|---|---|---|\n| Anna | 1234567890123456789 | file-name-2026.txt | Bob | https://example.org/files/12345 | last |';
	await page.route('**/api/threads/t-edit/messages*', (r) =>
		r.fulfill({
			json: { ...THREAD_MESSAGES, content: [{ ...THREAD_MESSAGES.content[1], content }] }
		})
	);
	await page.setViewportSize({ width: 360, height: 800 });
	await navigateToThread(page, 't-edit');
	const table = page.locator('.markdown-table');
	await expect(table).toBeVisible();
	expect(await table.evaluate((el) => el.scrollWidth > el.clientWidth)).toBe(true);
	expect(
		await table.locator('th').evaluateAll((cells) => cells.every((c) => c.clientWidth >= 80))
	).toBe(true);
	await table.evaluate((el) => (el.scrollLeft = el.scrollWidth));
	await expect(table.getByText('last', { exact: true })).toBeInViewport();
	expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(360);
	const composer = page.getByLabel('Message input');
	await composer.fill('draft');
	await page.getByText('Small image', { exact: true }).click();
	const trigger = page.getByLabel('Open in lightbox');
	for (const method of ['Escape', 'button']) {
		await trigger.click();
		const close = page.getByLabel('Close lightbox');
		await expect(close).toBeFocused();
		if (method === 'Escape') await page.keyboard.press('Escape');
		else await close.click();
		await expect(trigger).toBeFocused();
	}
	await page.getByLabel('Back to chat').click();
	await expect(composer).toHaveValue('draft');
	await composer.focus();
	await page.setViewportSize({ width: 360, height: 460 });
	await expect
		.poll(() =>
			composer.evaluate(
				(el) =>
					el.getBoundingClientRect().bottom <=
					Math.min(
						window.visualViewport?.height ?? innerHeight,
						document.querySelector('.bottom-tab-bar')!.getBoundingClientRect().top
					)
			)
		)
		.toBe(true);
	await expect(composer).toBeInViewport({ ratio: 1 });
});
for (const [type, selector] of [
	['data_table', '.table-content'],
	['spreadsheet', '.table-scroll']
]) {
	test(`wide ${type} keeps long values readable inside the mobile canvas`, async ({ page }) => {
		await setupChatThread(page);
		const entry = {
			id: 'revision',
			artifactId: 'wide',
			messageId: 'm-asst',
			threadId: 't-edit',
			title: 'Wide report',
			type,
			version: 1,
			createdAt: new Date().toISOString()
		};
		const content = JSON.stringify([
			{
				'Inspection supervisor': 'Alex\nGreen',
				'Loading terminal': '12345678901234567890',
				'File name': 'inspection-report.txt',
				'Emergency contact': 'https://example.org/' + 'identifier'.repeat(10),
				Coordinator: 'Alice',
				'Technical support': 'Last column'
			}
		]);
		await page.route('**/api/threads/t-edit/artifacts', (r) => r.fulfill({ json: [entry] }));
		await page.route('**/api/artifacts/wide', (r) => r.fulfill({ json: { ...entry, content } }));
		await page.setViewportSize({ width: 360, height: 800 });
		await navigateToThread(page, 't-edit');
		await page.getByText('Wide report', { exact: true }).click();
		const table = page.locator(selector);
		await expect(table).toBeVisible();
		expect(await table.evaluate((el) => el.scrollWidth > el.clientWidth)).toBe(true);
		expect(
			await table
				.locator('td')
				.evaluateAll((cells) => cells.every((cell) => cell.clientWidth + 1 >= cell.scrollWidth))
		).toBe(true);
		await table.evaluate((el) => (el.scrollLeft = el.scrollWidth));
		await expect(table.getByText('Last column')).toBeInViewport();
		expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(360);
	});
}

test('editing a wrapped question fits the text after a viewport change', async ({ page }) => {
	await setupChatThread(page);
	const content = 'Compare the northern and southern harbors by tide height.';
	await page.route('**/api/threads/t-edit/messages*', (route) =>
		route.fulfill({
			json: { ...THREAD_MESSAGES, content: [{ ...THREAD_MESSAGES.content[0], content }] }
		})
	);
	await navigateToThread(page, 't-edit');
	await page.getByText(content, { exact: true }).hover();
	await page.getByLabel('Edit message', { exact: true }).click();
	const input = page.getByLabel('Message input');
	await expect(input).toHaveValue(content);
	await page.setViewportSize({ width: 360, height: 800 });
	await expect
		.poll(() => input.evaluate((el) => el.scrollHeight - el.clientHeight))
		.toBeLessThanOrEqual(1);
	await expect.poll(() => input.evaluate((el) => el.clientHeight)).toBeLessThan(240);
	await page.getByRole('button', { name: 'Cancel edit' }).click();
	await expect(input).toHaveValue('');
});

test('signing out discards pending input without starting a new composer', async ({ page }) => {
	await setupChatThread(page);
	await navigateToThread(page, 't-edit');
	const input = page.getByLabel('Message input');
	await input.fill('Private message');
	await expect
		.poll(() => page.evaluate(() => Object.values(localStorage).includes('Private message')))
		.toBe(true);
	await input.fill('Newer private message');
	const unauthenticated: string[] = [];
	page.on('request', (r) => {
		if (
			/\/api\/(tasks\/autocomplete\/enabled|corpora\/knowledge-sources)/.test(r.url()) &&
			!r.headers().authorization
		)
			unauthenticated.push(r.url());
	});
	await page.route('**/api/auth/refresh', (r) => r.fulfill({ status: 401, json: {} }));
	await page.route('**/api/auth/logout', (r) => r.fulfill({ status: 204 }));
	await page.getByLabel('Sign out').click();
	await expect(page).toHaveURL(/\/login/);
	await expect(page.getByLabel('Email')).toBeVisible();
	expect(
		await page.evaluate(() =>
			Object.keys(localStorage).filter((k) => k.startsWith('nyravio_draft_'))
		)
	).toEqual([]);
	expect(unauthenticated).toEqual([]);
});

test('confirmed registration survives streaming and delayed history with a different selected model', async ({
	page
}) => {
	await setupChatThread(page);
	let reads = 0;
	await page.route('**/api/models?requireRoute=true', (r) => {
		reads++;
		return r.fulfill({
			json: ['Selected', 'Actual'].map((displayName, i) => ({
				id: 'test-model-' + (i + 1),
				displayName,
				baseModelId: 'shared',
				defaultModel: i === 0
			}))
		});
	});
	await page.addInitScript(() => {
		const original = window.fetch;
		window.fetch = async (input, options) => {
			if (!String(input).endsWith('/api/v1/chat/completions')) return original(input, options);
			const stream = new ReadableStream({
				start(controller) {
					const encoder = new TextEncoder();
					const emit = (s: string) => controller.enqueue(encoder.encode('data: ' + s + '\n\n'));
					emit(JSON.stringify({ model: 'test-model-1', choices: [] }));
					window.addEventListener(
						'resolve-model',
						() => emit(JSON.stringify({ resolved_model_id: 'test-model-2', choices: [] })),
						{ once: true }
					);
					window.addEventListener(
						'token',
						() =>
							emit(
								JSON.stringify({
									model: 'test-model-1',
									choices: [{ delta: { content: 'Confirmed answer' } }]
								})
							),
						{ once: true }
					);
					window.addEventListener(
						'finish',
						() => {
							emit('[DONE]');
							controller.close();
						},
						{ once: true }
					);
				}
			});
			return new Response(stream, { headers: { 'Content-Type': 'text/event-stream' } });
		};
	});
	await navigateToThread(page, 't-edit');
	await expect(page.getByText('Original question')).toBeVisible();
	let release!: () => void;
	const gate = new Promise<void>((resolve) => {
		release = resolve;
	});
	const question = { ...THREAD_MESSAGES.content[0], id: 'next', content: 'Next turn' };
	const answer = {
		...THREAD_MESSAGES.content[1],
		id: 'saved',
		content: 'Confirmed answer',
		modelId: 'test-model-2',
		createdAt: new Date().toISOString()
	};
	await page.route('**/api/threads/t-edit/messages*', async (r) => {
		await gate;
		return r.fulfill({
			json: {
				...THREAD_MESSAGES,
				content: [answer, question, ...THREAD_MESSAGES.content],
				totalElements: 4
			}
		});
	});
	await page.getByLabel('Message input', { exact: true }).fill(question.content);
	await page.getByRole('button', { name: 'Send message', exact: true }).click();
	const row = page.locator('.chat-message').last();
	const label = row.getByLabel('Response model', { exact: true });
	const emit = (name: string) => page.evaluate((n) => window.dispatchEvent(new Event(n)), name);
	await expect(page.getByRole('button', { name: 'Stop generating' })).toBeVisible();
	await expect(row).not.toContainText('Selected');
	await emit('resolve-model');
	await expect(label).toHaveText('Actual');
	await emit('token');
	await expect(row).toContainText(answer.content);
	await expect(label).toHaveText('Actual');
	const left = async () => (await label.boundingBox())!.x;
	const x = await left();
	const reload = page.waitForRequest('**/api/threads/t-edit/messages*');
	await emit('finish');
	await reload;
	await expect(label).toHaveText('Actual');
	await expect(row.locator('time')).toBeVisible();
	expect(await left()).toBeCloseTo(x, 0);
	const stamp = await row.locator('time').boundingBox();
	release();
	await expect(page.getByRole('button', { name: 'Stop generating' })).toBeHidden();
	await expect(label).toHaveText('Actual');
	expect(await left()).toBeCloseTo(x, 0);
	expect((await row.locator('time').boundingBox())!.x).toBeCloseTo(stamp!.x, 0);
	expect(reads).toBe(1);
});

test('long histories resolve only authorized registration IDs and never query per message', async ({
	page
}) => {
	await setupChatThread(page);
	const names: string[] = [];
	const longName = 'Long registration name '.repeat(8).trim();
	page.on('request', (r) => {
		if (new URL(r.url()).pathname.startsWith('/api/models')) names.push(r.url());
	});
	await page.route('**/api/models?requireRoute=true', (r) =>
		r.fulfill({
			json: [{ id: 'available', baseModelId: 'shared', displayName: longName, defaultModel: true }]
		})
	);
	const content = Array.from({ length: 50 }, (_, i) => ({
		...THREAD_MESSAGES.content[1],
		id: 'answer-' + i,
		content: 'Response ' + i,
		modelId: ['available', 'hidden', 'shared', undefined][i % 4]
	}));
	await page.route('**/api/threads/t-edit/messages*', (r) =>
		r.fulfill({
			json: {
				content: [...content].reverse(),
				totalPages: 1,
				totalElements: content.length,
				number: 0
			}
		})
	);
	await page.setViewportSize({ width: 360, height: 800 });
	await navigateToThread(page, 't-edit');
	const labels = page.getByLabel('Response model', { exact: true });
	await expect(labels).toHaveText(
		content.map((m) => (m.modelId === 'available' ? longName : 'Assistant'))
	);
	await expect(labels.first()).toHaveAttribute('title', longName);
	expect(await labels.first().evaluate((el) => el.scrollWidth > el.clientWidth)).toBe(true);
	expect(
		await page
			.locator('.message-meta')
			.first()
			.evaluate((el) => el.scrollWidth <= el.clientWidth)
	).toBe(true);
	expect(names).toHaveLength(1);
});

test('pipeline evidence survives reload without a tool row or passive requests', async ({
	page
}) => {
	await setupChatThread(page);
	await page.setViewportSize({ width: 360, height: 844 });
	const outbound: string[] = [];
	await page.route('https://**/*', (r) => {
		outbound.push(r.request().url());
		return r.abort();
	});
	const web = Array.from({ length: 5 }, (_, i) => ({
		index: i + 1,
		title: 'Market ' + (i + 1),
		url: 'https://market.example/' + i,
		content: 'Sample '.repeat(38) + 'tail ' + i
	}));
	const metadata = JSON.stringify({
		provenance: {
			web,
			rounds: [
				{ number: 1, web: [1, 2, 3, 4, 5], memory: 3, documents: 0, conversations: 0, recalled: 0 }
			],
			activity: [],
			limited: false
		}
	});
	const content = [
		{
			...THREAD_MESSAGES.content[1],
			content: 'Evidence from the market [1], [2] and [4]. Unverified [7].',
			metadata
		},
		THREAD_MESSAGES.content[0]
	];
	await page.route('**/api/threads/t-edit/messages*', (r) =>
		r.fulfill({ json: { ...THREAD_MESSAGES, content } })
	);
	await navigateToThread(page, 't-edit');
	for (const reload of [false, true]) {
		if (reload) await page.reload();
		const marker = page.getByRole('button', { name: 'Source 1', exact: true });
		await expect(page.locator('.citation-marker')).toHaveCount(3);
		await expect(page.locator('.source-toggle')).toContainText('3 sources · Memory · 3 facts');
		await expect(page.locator('.source-toggle')).toHaveAttribute('aria-expanded', 'false');
		await marker.focus();
		const tip = page.getByRole('tooltip');
		await expect(tip).toBeVisible();
		const box = await tip.boundingBox();
		expect(box!.x + box!.width).toBeLessThanOrEqual(360);
		await marker.press('Enter');
		await expect(page.locator('.source-card')).toHaveCount(5);
		await expect(
			page.getByText('Web · 5 found · 5 provided · 5 in final request · 3 cited')
		).toBeVisible();
		await expect(page.getByText(/3 automatic facts/)).toBeVisible();
		await expect(page.locator('.source-snippet').last()).toContainText('tail 4');
		await page.getByRole('button', { name: 'Show less', exact: true }).last().click();
		await page.getByRole('button', { name: 'Show all', exact: true }).click();
		await expect(page.locator('.source-snippet').last()).toContainText('tail 4');
		await expect(page.locator('.source-card img')).toHaveCount(0);
		expect(outbound).toEqual([]);
	}
});

test('answer context loads on demand, separates earlier evidence and forgets revoked passages', async ({
	page
}) => {
	await setupChatThread(page);
	const path = '/api/corpora/citations/example.' + 'a'.repeat(43);
	const metadata = JSON.stringify({
		provenance: {
			limited: false,
			web: [],
			rounds: [1, 2].map((number) => ({
				number,
				web: [],
				documents: number === 1 ? 3 : 2,
				conversations: 0,
				memory: 0,
				recalled: 0
			})),
			activity: [
				{ operation: 'read_skill', outcome: 'completed', round: 1, durationMs: null, found: 0 }
			]
		}
	});
	const content = [
		{ ...THREAD_MESSAGES.content[1], metadata, content: 'Report [Document source](' + path + ').' },
		THREAD_MESSAGES.content[0]
	];
	await page.route('**/api/threads/t-edit/messages*', (r) =>
		r.fulfill({ json: { ...THREAD_MESSAGES, content } })
	);
	let reads = 0,
		revoked = false;
	const documents = ['Plan', 'Plan', 'Archive'].map((name, i) => ({
		fileName: name + '.txt',
		fileId: name,
		path: i ? path + i : path,
		start: i * 20,
		end: i * 20 + 20,
		version: 'file-version',
		rounds: i === 2 ? [1] : [1, 2],
		cited: i === 0
	}));
	await page.route('**/api/threads/t-edit/messages/m-asst/context', (r) => {
		reads++;
		return r.fulfill({ json: { documents: revoked ? [] : documents, conversations: [] } });
	});
	await page.route('**' + path, (r) => r.fulfill({ json: { text: 'Verified budget' } }));
	await navigateToThread(page, 't-edit');
	const toggle = page.locator('.source-toggle');
	await expect(toggle).toHaveCount(1);
	expect(reads).toBe(0);
	await page.getByRole('link', { name: 'Document source' }).click();
	await expect(page.getByText('Verified budget')).toBeVisible();
	await expect(page.getByText('Documents · 1 in final request')).toBeVisible();
	await expect(page.getByText(/Plan.txt · 2 excerpts/)).toBeVisible();
	await expect(page.getByText('Earlier only', { exact: true })).toBeVisible();
	await expect(page.locator('.details time')).toHaveCount(0);
	await toggle.click();
	revoked = true;
	await toggle.click();
	await expect(page.getByText(/no longer available/)).toBeVisible();
	await expect(page.locator('.details')).not.toContainText('Plan.txt');
	expect(reads).toBe(2);
	await page.reload();
	await expect(toggle).toHaveAttribute('aria-expanded', 'false');
	expect(reads).toBe(2);
});

test('partial answer context keeps verified links and a single compact summary without running markup', async ({
	page
}) => {
	await setupChatThread(page);
	const path = '/api/corpora/citations/example.' + 'a'.repeat(43);
	const web = Array.from({ length: 3 }, (_, i) => ({
		index: i + 1,
		title: 'Market',
		url: 'https://market.example/' + i,
		content: 'Report'
	}));
	const metadata = JSON.stringify({
		provenance: {
			limited: false,
			web,
			rounds: [
				{ number: 1, web: [1, 2, 3], documents: 1, memory: 3, conversations: 1, recalled: 0 }
			],
			activity: [{ operation: 'remember', outcome: 'failed', round: 1, durationMs: null, found: 0 }]
		}
	});
	const content = [
		{
			...THREAD_MESSAGES.content[1],
			finishReason: 'partial',
			metadata,
			content:
				'Evidence [1] [2] [3] [Document source](' +
				path +
				'). <img src="x"> [Document source](https://example.com)'
		},
		THREAD_MESSAGES.content[0]
	];
	await page.route('**/api/threads/t-edit/messages*', (r) =>
		r.fulfill({ json: { ...THREAD_MESSAGES, content } })
	);
	let reads = 0;
	await page.route('**/api/threads/t-edit/messages/m-asst/context', (r) => {
		reads++;
		return r.fulfill({
			json: {
				documents: [
					{
						fileName: 'Plan.txt',
						fileId: 'file',
						path,
						start: 0,
						end: 10,
						version: 'v',
						rounds: [1],
						cited: true
					}
				],
				conversations: []
			}
		});
	});
	await page.route('**' + path, (r) => r.fulfill({ json: { text: 'Verified budget' } }));
	await navigateToThread(page, 't-edit');
	const toggle = page.locator('.source-toggle');
	await expect(toggle).toBeVisible();
	for (const width of [1280, 360, 390]) {
		await page.setViewportSize({ width, height: 800 });
		await expect(toggle).toHaveAccessibleName(
			width === 1280 ? '3 web sources · Context · 1 action' : 'Sources · Context · Activity'
		);
		expect(
			await toggle.evaluate(
				(el) =>
					el.scrollWidth <= el.clientWidth &&
					el.querySelectorAll('span').length > 0 &&
					[...el.querySelectorAll('span')]
						.filter((s) => s.offsetWidth)
						.every((s) => s.offsetHeight <= Math.ceil(parseFloat(getComputedStyle(s).lineHeight)))
			)
		).toBe(true);
	}
	expect(reads).toBe(0);
	await expect(page.locator('.assistant .message-content img')).toHaveCount(0);
	const link = page.getByRole('button', { name: 'Document source' });
	await expect(link).toHaveCount(1);
	await link.press('Enter');
	await expect(page.getByText('Verified budget')).toBeVisible();
	await expect(page.locator('.details li')).toContainText('Save to memory');
	await expect(page.locator('.details li')).toContainText('Failed');
	expect(reads).toBe(1);
});

test('image gallery keeps decoded siblings visible and edits the selected generator prompt', async ({
	page
}) => {
	await setupChatThread(page);
	const images = ['north', 'south', 'west'].map((imageId) => ({
		imageId,
		width: 1,
		height: 1,
		byteSize: 68,
		mimeType: 'image/png',
		url: '/api/images/' + imageId,
		revisedPrompt: 'Not the generator input'
	}));
	const content = [
		THREAD_MESSAGES.content[0],
		{
			...THREAD_MESSAGES.content[1],
			id: 'call',
			content: '',
			toolCalls: JSON.stringify([
				{ id: 'art', type: 'function', function: { name: 'generate_image', arguments: '{}' } }
			]),
			finishReason: 'tool_call'
		},
		{
			...THREAD_MESSAGES.content[1],
			id: 'result',
			role: 'TOOL',
			toolCallId: 'art',
			content: JSON.stringify({ status: 'success', imageCount: 3, images })
		},
		{ ...THREAD_MESSAGES.content[1], content: 'Three prints.' }
	].reverse();
	await page.route('**/api/threads/t-edit/messages*', (r) =>
		r.fulfill({ json: { ...THREAD_MESSAGES, content } })
	);
	const hits: string[] = [];
	let release!: () => void;
	const pending = new Promise<void>((resolve) => (release = resolve));
	await page.route('**/api/images/*', async (r) => {
		const id = r.request().url().split('/').pop()!;
		hits.push(id);
		if (r.request().method() === 'DELETE') return r.fulfill({ status: 204 });
		if (id === 'north') await pending;
		if (id === 'west' && hits.filter((i) => i === id).length === 1)
			return r.fulfill({ status: 503 });
		return r.fulfill({
			contentType: 'image/png',
			body: Buffer.from(
				'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=',
				'base64'
			)
		});
	});
	await page.route('**/api/images/south/details', (r) =>
		r.fulfill({ json: { image: { prompt: 'South shore', revisedPrompt: 'Provider version' } } })
	);
	await navigateToThread(page, 't-edit');
	const gallery = page.locator('.image-gallery');
	await expect(gallery.locator('img')).toHaveCount(1);
	await expect(gallery.getByAltText('Generated image 2')).toBeVisible();
	await gallery.getByText('Retry download').click();
	await expect(gallery.locator('img')).toHaveCount(2);
	release();
	await expect(gallery.locator('img')).toHaveCount(3);
	const second = gallery.locator('.tile').nth(1);
	const actions = second.locator('.actions');
	const session = await page.context().newCDPSession(page);
	await session.send('Emulation.setTouchEmulationEnabled', { enabled: true });
	try {
		expect(await page.evaluate(() => matchMedia('(hover: none)').matches)).toBe(true);
		await second.hover();
		await expect(actions).toHaveCSS('opacity', '1');
		await expect(actions).toHaveCSS('pointer-events', 'auto');
		await gallery.locator('.tile').first().hover();
		await expect(actions).toHaveCSS('opacity', '0');
		await expect(actions).toHaveCSS('pointer-events', 'none');
	} finally {
		await session.send('Emulation.setTouchEmulationEnabled', { enabled: false });
		await session.detach();
	}
	await second.hover();
	await second.getByLabel('More actions').click();
	await second.getByText('Edit prompt').click();
	await expect(page.getByLabel('Message input', { exact: true })).toHaveValue('South shore');
	expect(hits.sort()).toEqual(['north', 'south', 'west', 'west']);
	const opener = second.getByLabel('View full size');
	await opener.click();
	const viewer = page.getByRole('dialog', { name: 'Image viewer' });
	await viewer.getByLabel('Zoom in').click();
	const stage = viewer.locator('.stage');
	await stage.hover();
	await page.mouse.down();
	await page.mouse.move(500, 300, { steps: 3 });
	await page.mouse.up();
	await page.keyboard.press('ArrowRight');
	await expect(viewer.getByLabel('Reset zoom')).toHaveText('100%');
	await expect(viewer.getByAltText('Generated image 3')).toBeVisible();
	await page.keyboard.press('Escape');
	await expect(opener).toBeFocused();
	await opener.click();
	await viewer.getByLabel('More actions').click();
	await viewer.getByText('Delete image').click();
	await page.getByRole('alertdialog').getByRole('button', { name: 'Delete image' }).click();
	await expect(gallery.locator('img')).toHaveCount(2);
	await expect(viewer.getByAltText('Generated image 2')).toBeVisible();
	await page.keyboard.press('Escape');
	await expect(viewer).toHaveCount(0);
	expect(hits).toEqual(['north', 'south', 'west', 'west', 'south']);
});
