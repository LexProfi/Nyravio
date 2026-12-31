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
import { expect, test, type Page } from '@playwright/test';
import { mockAuthenticatedApi } from './helpers';

async function workspace(page: Page) {
	await mockAuthenticatedApi(page);
	const now = new Date().toISOString();
	const turns: string[] = [];
	const cancels: string[] = [];
	const saved = new Map<string, string>();
	const partial = new Map<string, string>();
	const reads: string[] = [];
	const summary = (id: string) => ({
		id,
		title: 'Conversation ' + id,
		updatedAt: now,
		readRevision: reads.includes(id) ? 2 : saved.has(id) ? 1 : 0,
		unreadAnswerId: saved.has(id) && !reads.includes(id) ? 'm1' : null
	});
	await page.route(/\/api\/threads\/(alpha|beta|gamma)$/, (r) =>
		r.fulfill({ json: summary(r.request().url().split('/').pop()!) })
	);
	await page.route('**/api/threads/*/read/*', (r) => {
		const id = new URL(r.request().url()).pathname.split('/')[3];
		reads.push(id);
		return r.fulfill({ json: summary(id) });
	});
	const open = async (id: string) => {
		await page.getByText('Conversation ' + id, { exact: true }).click();
		await expect(page).toHaveURL(new RegExp('/chat/' + id + '$'));
	};
	await page.route(/\/api\/threads(\?|$)/, (r) =>
		r.fulfill({
			json: {
				content: ['alpha', 'beta', 'gamma'].map(summary),
				totalPages: 1,
				totalElements: 3,
				number: 0
			}
		})
	);
	await page.route('**/api/threads/*/messages?*', (r) => {
		const id = new URL(r.request().url()).pathname.split('/')[3];
		const content = saved.has(id)
			? ['question', saved.get(id)]
					.map((content, i) => ({
						id: 'm' + i,
						...(i && partial.has(id) ? { finishReason: 'partial', metadata: partial.get(id) } : {}),
						threadId: id,
						role: i ? 'ASSISTANT' : 'USER',
						content,
						createdAt: now
					}))
					.reverse()
			: [];
		return r.fulfill({
			json: { content, totalPages: 1, totalElements: content.length, number: 0 }
		});
	});
	await page.route('**/api/chat/turns/*/cancel', (r) => {
		cancels.push(r.request().url());
		return r.fulfill({ status: 204 });
	});
	await page.route('**/api/v1/chat/completions', (r) => {
		const body = r.request().postDataJSON();
		turns.push(body.chat_id);
		return r.fulfill({
			headers: { 'Content-Type': 'text/event-stream', 'X-Test-Thread': body.chat_id },
			body: ''
		});
	});
	// Gate the response body while keeping real browser requests and abort signals observable.
	await page.addInitScript(() => {
		const original = window.fetch.bind(window);
		window.fetch = async (input, init) => {
			const response = await original(input, init);
			const id = response.headers.get('X-Test-Thread');
			if (!id) return response;
			const channel = 'test-stream-' + id;
			const stream = new ReadableStream<Uint8Array>({
				start(controller) {
					const emit = (event: Event) => {
						const data = (event as CustomEvent<string>).detail;
						controller.enqueue(new TextEncoder().encode('data: ' + data + '\n\n'));
						if (data === '[DONE]') {
							controller.close();
							window.removeEventListener(channel, emit);
						}
					};
					window.addEventListener(channel, emit);
					init?.signal?.addEventListener(
						'abort',
						() => {
							window.removeEventListener(channel, emit);
							document.body.dataset['aborted' + id] = 'yes';
							console.debug('request-aborted:' + id);
							controller.close();
						},
						{ once: true }
					);
					document.body.dataset['ready' + id] = 'yes';
				}
			});
			return new Response(stream, { headers: response.headers });
		};
	});
	const emit = (id: string, chunk: unknown) =>
		page.evaluate(
			([id, data]) => {
				window.dispatchEvent(new CustomEvent('test-stream-' + id, { detail: data }));
			},
			[id, chunk === '[DONE]' ? '[DONE]' : JSON.stringify(chunk)]
		);
	const send = async (id: string) => {
		await page.getByLabel('Message input', { exact: true }).fill('question');
		await page.getByRole('button', { name: 'Send message' }).click();
		await expect(page.locator('body')).toHaveAttribute('data-ready' + id, 'yes');
	};
	await page.goto('/');
	await open('alpha');
	return { turns, cancels, emit, send, open, saved, reads, partial };
}

test('waiting, tool progress, streaming text and completion survive repeated navigation', async ({
	page
}) => {
	const { turns, cancels, emit, send, open, saved } = await workspace(page);
	await send('alpha');
	for (let i = 0; i < 3; i++) {
		await open('beta');
		await expect(page.getByText('Waiting for model...')).toBeHidden();
		await open('alpha');
	}
	await expect(page.getByText(/Waiting for model/)).toBeVisible();
	await emit('alpha', {
		choices: [
			{
				index: 0,
				delta: {
					tool_calls: [{ index: 0, id: 'c', function: { name: 'lookup', arguments: '{}' } }]
				}
			}
		]
	});
	await expect(page.getByText('Preparing an action…')).toBeVisible();
	await emit('alpha', { status: { id: 'c', phase: 'started' } });
	await expect(page.getByText('Running an action…')).toBeVisible();
	await open('beta');
	await expect(page.locator('.status-indicator')).toHaveCount(0);
	await open('alpha');
	await expect(page.locator('.status-indicator')).toContainText('Running an action…');
	await emit('alpha', { tool_result: { tool_call_id: 'c', content: 'hidden output' } });
	await expect(page.getByText('Waiting for the next response…')).toBeVisible();
	await emit('alpha', { choices: [{ index: 0, delta: { content: 'First part' } }] });
	await expect(page.getByText('First part')).toBeVisible();
	await open('beta');
	await emit('alpha', { choices: [{ index: 0, delta: { content: ' and more' } }] });
	await expect(page.getByText(/First part/)).toHaveCount(0);
	await open('alpha');
	await expect(page.getByText('First part and more')).toBeVisible();
	await open('beta');
	saved.set('alpha', 'Saved final answer');
	await emit('alpha', { choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] });
	await emit('alpha', '[DONE]');
	await expect(page.getByText('Saved final answer')).toHaveCount(0);
	await open('alpha');
	await expect(page.getByText('Saved final answer')).toHaveCount(1);
	expect(turns).toEqual(['alpha']);
	expect(cancels).toHaveLength(0);
});
test('same artifact handle in two simultaneous streams, manual close, stop and background timeout', async ({
	page
}) => {
	const { turns, cancels, emit, send, open } = await workspace(page);
	const artifact = (title: string) => ({
		artifact: { id: 'shared', title, type: 'code', language: 'js', content_delta: title }
	});
	await send('alpha');
	await emit('alpha', artifact('Alpha file'));
	await expect(page.getByText('Alpha file').first()).toBeVisible();
	await open('beta');
	await expect(page.getByText('Alpha file')).toHaveCount(0);
	await send('beta');
	await emit('beta', artifact('Beta file'));
	await expect(page.getByText('Beta file').first()).toBeVisible();
	await open('alpha');
	await expect(page.getByText('Alpha file').first()).toBeVisible();
	await page.getByRole('button', { name: 'Close canvas', exact: true }).click();
	await open('beta');
	await emit('alpha', artifact('More'));
	await expect(page.getByText('Beta file').first()).toBeVisible();
	await open('alpha');
	await expect(page.getByRole('button', { name: 'Close canvas', exact: true })).toHaveCount(0);
	expect(cancels).toHaveLength(0);
	await page.getByRole('button', { name: 'Stop generating' }).click();
	await expect.poll(() => cancels.length).toBe(1);
	await expect(page.locator('body')).toHaveAttribute('data-abortedalpha', 'yes');
	await emit('beta', { error: { message: 'Provider timed out', type: 'provider_error' } });
	await expect(page.getByText('Provider timed out')).toHaveCount(0);
	await expect(page.locator('[data-activity=error]')).toHaveCount(1);
	await open('beta');
	await expect(page.getByText('Provider timed out', { exact: true })).toBeVisible();
	await expect(page.locator('[data-activity=error]')).toHaveCount(0);
	expect(turns).toEqual(['alpha', 'beta']);
	expect(cancels).toHaveLength(1);
});
test('sign out aborts hidden and visible requests', async ({ page }) => {
	const aborted: string[] = [];
	page.on('console', (m) => {
		if (m.text().startsWith('request-aborted:')) aborted.push(m.text().split(':')[1]);
	});
	const { send, open } = await workspace(page);
	await send('alpha');
	await open('beta');
	await send('beta');
	await page.route('**/api/auth/logout', (r) => r.fulfill({ json: {} }));
	await page.route('**/api/auth/refresh', (r) => r.fulfill({ status: 401, json: {} }));
	await page.getByRole('button', { name: 'Sign out' }).click();
	await expect(page).toHaveURL(/\/login/);
	await expect.poll(() => aborted.sort()).toEqual(['alpha', 'beta']);
});
test('all conversation actions have visible icon geometry', async ({ page }) => {
	await workspace(page);
	await page.getByLabel('Thread actions for Conversation alpha').click();
	const items = page.getByRole('menuitem');
	await expect(items.filter({ hasText: 'Move to folder' })).toBeVisible();
	for (const item of await items.all()) {
		await item.hover();
		await item.focus();
		await expect(item).toBeFocused();
		expect(
			await item.locator('svg').evaluate((svg) => (svg as SVGSVGElement).getBBox().width)
		).toBeGreaterThan(0);
	}
});

test('reopening an earlier artifact sends its handle and version after switching', async ({
	page
}) => {
	await page.setViewportSize({ width: 1800, height: 1000 });
	const { open, send } = await workspace(page);
	const now = new Date().toISOString();
	const records = ['Page draft', 'Sales line'].map((title, i) => ({
		id: 'row' + i,
		threadId: 'beta',
		messageId: 'msg' + i,
		artifactId: 'handle' + i,
		title,
		version: i ? 1 : 3,
		type: i ? 'chart' : 'document',
		language: i ? 'json' : 'html',
		createdAt: now
	}));
	await page.route('**/api/threads/beta/messages?*', (r) =>
		r.fulfill({
			json: {
				content: records.map((a) => ({
					id: a.messageId,
					threadId: 'beta',
					role: 'ASSISTANT',
					content: 'Ready',
					createdAt: now
				})),
				number: 0,
				totalPages: 1,
				totalElements: 2
			}
		})
	);
	await page.route('**/api/threads/beta/artifacts*', (r) => r.fulfill({ json: records }));
	await page.route('**/api/artifacts/handle0', (r) =>
		r.fulfill({ json: { ...records[0], content: '<main>Draft</main>' } })
	);
	await open('beta');
	await page.getByText('Page draft', { exact: true }).first().click();
	await expect(page.getByRole('button', { name: 'Close canvas', exact: true })).toBeVisible();
	await open('alpha');
	await open('beta');
	const sent = page.waitForRequest('**/api/v1/chat/completions');
	await send('beta');
	expect((await sent).postDataJSON().auxiliary_fields).toMatchObject({
		active_artifact_id: 'handle0',
		active_artifact_version: '3'
	});
});

test('three independent turns complete out of order and only visible saved replies are read', async ({
	page
}) => {
	const { open, send, saved, emit, reads, turns, cancels } = await workspace(page);
	const activity = (id: string) =>
		page
			.locator('.conversation-item')
			.filter({ hasText: 'Conversation ' + id })
			.locator('[data-activity]');
	const finish = async (id: string) => {
		saved.set(id, 'Saved ' + id);
		await emit(id, { choices: [{ index: 0, delta: { content: 'Draft ' + id } }] });
		await emit(id, { choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] });
		await emit(id, '[DONE]');
	};
	for (const id of ['alpha', 'beta', 'gamma']) {
		if (id !== 'alpha') await open(id);
		await send(id);
	}
	await expect(page.locator('[data-activity=running]')).toHaveCount(3);
	await finish('beta');
	await expect(activity('beta')).toHaveAttribute('data-activity', 'unread');
	await finish('alpha');
	await expect(activity('alpha')).toHaveAttribute('data-activity', 'unread');
	await expect(activity('gamma')).toHaveAttribute('data-activity', 'running');
	await page.evaluate(
		() =>
			Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' }) &&
			undefined
	);
	await open('beta');
	await expect(page.getByText('Saved beta')).toBeVisible();
	await expect(activity('beta')).toHaveAttribute('data-activity', 'unread');
	expect(reads).toEqual([]);
	await page.evaluate(() => {
		Reflect.deleteProperty(document, 'visibilityState');
		document.dispatchEvent(new Event('visibilitychange'));
	});
	await expect(activity('beta')).toHaveCount(0);
	expect(reads).toEqual(['beta']);
	await finish('gamma');
	await expect(activity('gamma')).toHaveAttribute('data-activity', 'unread');
	await page.reload();
	await expect(activity('alpha')).toHaveAttribute('data-activity', 'unread');
	await open('alpha');
	await expect(page.getByText('Saved alpha')).toHaveCount(1);
	await expect(activity('alpha')).toHaveCount(0);
	expect(reads).toEqual(['beta', 'alpha']);
	expect(turns).toEqual(['alpha', 'beta', 'gamma']);
	expect(cancels).toEqual([]);
});

test('DONE removes Stop before history resolves and failed synchronization can be retried without dispatch', async ({
	page
}) => {
	const { send, saved, emit, cancels, turns } = await workspace(page);
	await send('alpha');
	const gate = Promise.withResolvers<void>();
	await page.route(
		'**/api/threads/alpha/messages?*',
		async (r) => {
			await gate.promise;
			await r.abort();
		},
		{ times: 1 }
	);
	saved.set('alpha', 'Persisted');
	await emit('alpha', {
		choices: [{ index: 0, delta: { content: 'Finished' }, finish_reason: 'stop' }]
	});
	await emit('alpha', '[DONE]');
	await expect(page.getByRole('button', { name: 'Stop generating' })).toHaveCount(0);
	await expect(page.locator('[data-activity=running]')).toHaveCount(0);
	await expect(page.getByLabel('Message input', { exact: true })).toBeDisabled();
	gate.resolve();
	const error = page.getByText(/Could not synchronize conversation history/);
	await expect(error).toBeVisible();
	await error.getByRole('button').click();
	await expect(page.getByText('Persisted')).toBeVisible();
	expect(turns).toEqual(['alpha']);
	expect(cancels).toEqual([]);
});

test('a background artifact is read only when its persisted card is visible', async ({ page }) => {
	await page.setViewportSize({ width: 1280, height: 800 });
	const { send, open, emit, reads, saved } = await workspace(page);
	const item = {
		id: 'row',
		threadId: 'alpha',
		messageId: 'm1',
		artifactId: 'one',
		type: 'code',
		language: 'js',
		version: 1,
		title: 'Saved program',
		createdAt: new Date().toISOString()
	};
	const cards = Promise.withResolvers<void>();
	await page.route('**/api/threads/alpha/artifacts*', async (r) => {
		await cards.promise;
		await r.fulfill({ json: [item] });
	});
	await send('alpha');
	await open('beta');
	await emit('alpha', {
		artifact: {
			id: 'one',
			type: 'code',
			title: 'Program',
			content_delta: '1+1',
			version: 'complete'
		}
	});
	saved.set('alpha', '');
	await emit('alpha', { choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] });
	await emit('alpha', '[DONE]');
	await expect(page.locator('[data-activity=unread]')).toHaveCount(1);
	expect(reads).toEqual([]);
	cards.resolve();
	await open('alpha');
	await expect(page.getByRole('button', { name: 'Back to chat', exact: true })).toBeVisible();
	await expect(page.locator('.artifact-ref-card')).toBeHidden();
	expect(reads).toEqual([]);
	await page.getByRole('button', { name: 'Close canvas', exact: true }).click();
	await expect(
		page.locator('.artifact-ref-card').filter({ hasText: 'Saved program' })
	).toBeVisible();
	await expect.poll(() => reads).toEqual(['alpha']);
});

test('switching siblings closes the old Canvas and submits the visible branch revision', async ({
	page
}) => {
	await page.setViewportSize({ width: 1800, height: 1000 });
	const { open, send } = await workspace(page);
	const now = new Date().toISOString();
	let index = 1;
	const current = () => ({
		id: 'row' + index,
		threadId: 'beta',
		messageId: 'variant' + index,
		artifactId: 'same',
		type: 'code',
		language: 'js',
		version: index + 1,
		title: 'Variant ' + index,
		createdAt: now
	});
	await page.route('**/api/threads/beta/messages?*', (r) =>
		r.fulfill({
			json: {
				content: [
					{
						id: current().messageId,
						threadId: 'beta',
						role: 'ASSISTANT',
						content: 'Result',
						siblingIds: ['variant0', 'variant1'],
						createdAt: now
					}
				],
				totalElements: 1,
				totalPages: 1,
				number: 0
			}
		})
	);
	await page.route('**/messages/variant0/activate', (r) => {
		index = 0;
		return r.fulfill({ status: 204 });
	});
	await page.route('**/api/threads/beta/artifacts*', (r) => r.fulfill({ json: [current()] }));
	await page.route('**/api/artifacts/same', (r) =>
		r.fulfill({ json: { ...current(), content: 'const choice=' + index } })
	);
	await open('beta');
	const card = page.locator('.artifact-ref-card');
	await card.click();
	const close = page.getByRole('button', { name: 'Close canvas', exact: true });
	await expect(close).toBeVisible();
	await page.getByRole('button', { name: 'Previous response' }).click();
	await expect(close).toHaveCount(0);
	await expect(card).toContainText('Variant 0');
	await card.click();
	await expect(close).toBeVisible();
	await open('alpha');
	await open('beta');
	await expect(card).toContainText('Variant 0');
	const request = page.waitForRequest('**/api/v1/chat/completions');
	await send('beta');
	expect((await request).postDataJSON().auxiliary_fields).toMatchObject({
		active_artifact_id: 'same',
		active_artifact_version: '1'
	});
});

test('receipts converge between tabs without marking an offscreen answer read', async ({
	page,
	context
}) => {
	const other = await context.newPage();
	for (const tab of [page, other]) {
		await tab.addInitScript(() => {
			const original = window.fetch.bind(window);
			window.fetch = async (input, init) => {
				if (!String(input).includes('/api/events/stream') || init?.method === 'DELETE')
					return original(input, init);
				const stream = new ReadableStream<Uint8Array>({
					start(controller) {
						window.addEventListener('receipt', (event) => {
							const data = JSON.stringify({
								type: 'thread.read_state',
								timestamp: new Date().toISOString(),
								payload: (event as CustomEvent).detail
							});
							controller.enqueue(
								new TextEncoder().encode('event: thread.read_state\ndata: ' + data + '\n\n')
							);
						});
						document.documentElement.dataset.events = 'ready';
					}
				});
				return new Response(stream, { headers: { 'Content-Type': 'text/event-stream' } });
			};
		});
	}
	const first = await workspace(page);
	const second = await workspace(other);
	await first.open('beta');
	await other.bringToFront();
	for (const tab of [page, other])
		await expect(tab.locator('html')).toHaveAttribute('data-events', 'ready');
	const publish = async (readRevision: number, unreadAnswerId: string) => {
		for (const tab of [page, other])
			await tab.evaluate((detail) => window.dispatchEvent(new CustomEvent('receipt', { detail })), {
				threadId: 'alpha',
				readRevision,
				unreadAnswerId
			});
	};
	const question = Array.from({ length: 120 }, (_, i) => 'Paragraph ' + i).join('\n\n');
	const now = new Date().toISOString();
	await other.route('**/api/threads/alpha/messages?*', (r) =>
		r.fulfill({
			json: {
				content: [
					{ id: 'm1', role: 'ASSISTANT', content: 'New reply', threadId: 'alpha', createdAt: now },
					{ id: 'm0', role: 'USER', content: question, threadId: 'alpha', createdAt: now }
				],
				totalPages: 1,
				totalElements: 2,
				number: 0
			}
		})
	);
	await second.open('beta');
	await second.open('alpha');
	// Reload a long history before receiving the notification.
	await other.reload();
	const list = other.locator('.message-list');
	await expect(other.getByText('New reply', { exact: true })).toBeVisible();
	await expect(other.locator('html')).toHaveAttribute('data-events', 'ready');
	await list.evaluate((el) => el.scrollTo({ top: 0, behavior: 'instant' }));
	await expect(other.getByText('New reply', { exact: true })).not.toBeInViewport();
	await publish(1, 'm1');
	for (const tab of [page, other])
		await expect(tab.locator('[data-activity=unread]')).toHaveCount(1);
	await expect(other.locator('[data-unread=m1]')).not.toBeInViewport();
	expect(second.reads).toEqual([]);
	await list.evaluate((el) => el.scrollTo({ top: el.scrollHeight, behavior: 'instant' }));
	await expect.poll(() => second.reads).toEqual(['alpha']);
	await publish(2, '');
	await publish(1, 'm1');
	for (const tab of [page, other])
		await expect(tab.locator('[data-activity=unread]')).toHaveCount(0);
	expect(first.reads).toEqual([]);
	await other.close();
});

for (const width of [390, 1440]) {
	test(
		'pinned, recent and nested unread indicators share the navigation layout at ' + width + 'px',
		async ({ page }) => {
			await page.setViewportSize({ width, height: 900 });
			await page.emulateMedia({ reducedMotion: 'reduce' });
			await mockAuthenticatedApi(page);
			const now = new Date().toISOString();
			const content = ['pin', 'recent', 'nested'].map((id) => ({
				id,
				title: id + ' conversation with a long name',
				updatedAt: now,
				pinned: id === 'pin',
				readRevision: 1,
				unreadAnswerId: 'answer-' + id
			}));
			await page.route(/\/api\/threads(\?|$)/, (r) =>
				r.fulfill({ json: { content, number: 0, totalPages: 1, totalElements: 3 } })
			);
			const root = { id: 'root', name: 'Regions', expanded: false };
			const child = {
				id: 'child',
				name: 'Coast',
				expanded: true,
				parentFolderId: 'root',
				items: JSON.stringify([{ type: 'conversation', id: 'nested' }])
			};
			await page.route('**/api/folders', (r) => r.fulfill({ json: [root, child] }));
			await page.route('**/api/folders/root', (r) =>
				r.fulfill({ json: { ...root, expanded: true } })
			);
			await page.goto('/');
			if (width < 600) await page.getByRole('button', { name: 'Open navigation' }).click();
			const folder = page.getByRole('button', { name: /Regions/ });
			await expect(folder.locator('[data-activity=unread]')).toBeVisible();
			const rows = page.locator('.conversation-item-wrapper');
			await expect(rows).toHaveCount(2);
			for (const row of await rows.all()) {
				await expect(row.getByRole('img', { name: 'Unread response' })).toBeVisible();
				await row.locator('.conversation-item').focus();
				const [title, dot, time, menu] = await row
					.locator('.conv-title,.dot,time,.kebab-button')
					.evaluateAll((els) => els.map((el) => el.getBoundingClientRect().toJSON()));
				expect(title.right).toBeLessThanOrEqual(dot.left);
				expect(dot.right).toBeLessThanOrEqual(time.left);
				expect(time.right).toBeLessThanOrEqual(menu.left);
			}
			await folder.click();
			await expect(page.locator('.folder-item [data-activity=unread]')).toBeVisible();
			await expect(folder.locator('[data-activity]')).toHaveCount(0);
			await page.locator('.group-header').first().click();
			await expect(page.locator('.group-header [data-activity=unread]')).toBeVisible();
		}
	);
}

test('a lost Stop acknowledgement survives navigation and reload without replaying tools', async ({
	page
}) => {
	const { send, open, emit, turns, saved } = await workspace(page);
	const attempts: string[] = [];
	await page.route('**/api/chat/turns/*/cancel', (route) => {
		expect(route.request().headers().prefer).toBe('settle-turn');
		attempts.push(route.request().url());
		if (attempts.length === 1) return route.abort('failed');
		if (attempts.length === 2) return route.fulfill({ status: 409 });
		saved.set('alpha', 'Committed before Stop');
		return route.fulfill({ json: { status: 'completed' } });
	});
	await send('alpha');
	await emit('alpha', {
		choices: [
			{
				index: 0,
				delta: {
					tool_calls: [{ index: 0, id: 'c', function: { name: 'lookup', arguments: '{}' } }]
				}
			}
		]
	});
	await expect(page.getByText('Preparing an action…')).toBeVisible();
	await emit('alpha', { status: { id: 'c', phase: 'started' } });
	await expect(page.getByText('Running an action…')).toBeVisible();
	await page.getByRole('button', { name: 'Stop generating' }).click();
	const recover = page.getByRole('button', { name: 'Check stop and reload' });
	await expect(recover).toBeVisible();
	await expect(page.getByRole('button', { name: /^(Retry|Keep partial)$/ })).toHaveCount(0);
	const input = page.getByLabel('Message input', { exact: true });
	await expect(input).toBeDisabled();
	await open('beta');
	await expect(input).toBeEditable();
	await open('alpha');
	await expect(recover).toBeVisible();
	await recover.click();
	await expect.poll(() => attempts.length).toBe(2);
	await expect(recover).toBeVisible();
	await page.reload();
	await expect(page.getByText('Committed before Stop', { exact: true })).toHaveCount(1);
	await expect(input).toBeEditable();
	expect(attempts).toEqual([attempts[0], attempts[0], attempts[0]]);
	expect(turns).toEqual(['alpha']);
});

test('context meter opens on the first click and distinguishes the latest window from total usage', async ({
	page
}) => {
	const { send, emit } = await workspace(page);
	await page.setViewportSize({ width: 390, height: 844 });
	await send('alpha');
	await emit('alpha', { choices: [], usage: { prompt_tokens: 10240, completion_tokens: 830 } });
	await emit('alpha', {
		choices: [],
		usage: {
			prompt_tokens: 12450,
			completion_tokens: 1200,
			reasoning_tokens: 327,
			cache_read_tokens: 4200,
			cache_write_tokens: 500
		}
	});
	const trigger = page.getByRole('button', { name: 'Context usage 11%' });
	await trigger.click();
	const panel = page.locator('.usage-panel');
	await expect(panel).toContainText('Reported across calls');
	await expect(panel).toContainText((24720).toLocaleString('en-US'));
	await expect(panel).toContainText('Cache read');
	await expect(panel).toContainText('Cache write');
	await expect(panel).toBeInViewport({ ratio: 1 });
	await trigger.press('Escape');
	await expect(panel).toBeHidden();
	await trigger.press('Enter');
	await expect(panel).toBeVisible();
});

test('persistent sidebar reports partial turns without stale occupancy', async ({ page }) => {
	const { send, emit } = await workspace(page);
	await page.setViewportSize({ width: 1366, height: 768 });
	await send('alpha');
	for (const [usage_call, usage] of [
		[0, { prompt_tokens: 5000, completion_tokens: 300 }],
		[1, { completion_tokens: 800 }],
		[1, { completion_tokens: 800 }],
		[2, { prompt_tokens: 8000, completion_tokens: 1000 }]
	] as const)
		await emit('alpha', { choices: [], usage_call, usage });
	const trigger = page.getByRole('button', { name: 'Context usage 7%' });
	await trigger.press('Enter');
	const panel = page.locator('.usage-panel');
	await expect(panel).toBeInViewport({ ratio: 1 });
	await expect(panel).toContainText('At least 15,100 tokens');
	await expect(panel).toContainText('At least 13,000');
	await expect(panel).toContainText('2,100');
	await emit('alpha', { choices: [], usage_call: 3, usage: {} });
	await expect(panel).toContainText('Context usage unavailable');
	await expect(panel).not.toContainText('Remaining window');
	await page.keyboard.press('Escape');
	await expect(panel).toBeHidden();
});

test('Stop preserves a selectable draft and keeps only the acknowledged answer', async ({
	page
}) => {
	const { send, emit, turns, saved } = await workspace(page);
	const text = 'Throughput rose by 18% while latency stayed flat.';
	let saves = 0;
	await page.route('**/api/chat/turns/*/partial', (r) => {
		expect(r.request().postDataJSON()).toEqual({ threadId: 'alpha', text, receipt: 'prefix' });
		saves++;
		saved.set('alpha', text);
		return r.fulfill({ status: 204 });
	});
	await send('alpha');
	await emit('alpha', {
		choices: [{ index: 0, delta: { content: text, partial_receipt: 'prefix' } }]
	});
	await expect(page.getByText(text)).toBeVisible();
	await page.getByRole('button', { name: 'Stop generating' }).click();
	const draft = page.getByLabel('Unsaved response');
	await expect(draft.getByText(text)).toBeVisible();
	await expect(draft.getByRole('button', { name: 'Copy' })).toBeVisible();
	await draft.getByRole('button', { name: 'Keep partial' }).press('Enter');
	await expect(draft).toHaveCount(0);
	await expect(page.getByText(text)).toHaveCount(1);
	await page.reload();
	await expect(page.getByText(text)).toHaveCount(1);
	expect(saves).toBe(1);
	expect(turns).toEqual(['alpha']);
});

test('an open usage update is replaced once and its lower bound survives reload', async ({
	page
}) => {
	const { send, emit, partial, saved } = await workspace(page);
	await send('alpha');
	await emit('alpha', {
		choices: [],
		usage_call: 0,
		usage: {
			prompt_tokens: 100,
			completion_tokens: 40,
			cache_read_tokens: 20,
			reasoning_tokens: 10
		}
	});
	const next = { prompt_tokens: 30 };
	await emit('alpha', { choices: [], usage_call: 1, usage_progress: next });
	const meter = page.getByRole('button', { name: 'Partial usage' });
	await meter.click();
	const panel = page.locator('.usage-panel');
	await expect(panel).toContainText('At least 170 tokens');
	for (let i = 0; i < 2; i++) await emit('alpha', { choices: [], usage_call: 1, usage: next });
	await expect(panel).toContainText('At least 170 tokens');
	partial.set(
		'alpha',
		JSON.stringify({
			usage: {
				last: { promptTokens: 30 },
				totals: {
					promptTokens: 130,
					completionTokens: 40,
					cacheReadTokens: 20,
					reasoningTokens: 10
				},
				callIndex: 1,
				missing: ['OUTPUT']
			}
		})
	);
	saved.set('alpha', 'Retained answer');
	await page.reload();
	await expect(page.getByText('Retained answer')).toBeVisible();
	await meter.click();
	await expect(panel).toContainText('At least 170 tokens');
	await expect(panel).toContainText('Context usage unavailable');
});

test('a saved prefix restores later outcomes without running another turn', async ({ page }) => {
	const { partial, saved, turns } = await workspace(page);
	partial.set(
		'alpha',
		JSON.stringify({
			provenance: {
				rounds: [],
				web: [],
				limited: false,
				activity: [
					{
						operation: 'external',
						outcome: 'completed',
						position: 'UNKNOWN',
						found: 0
					},
					{ operation: 'external', outcome: 'completed', afterPrefix: false, found: 0 },
					{ operation: 'external', outcome: 'completed', position: 'WITHIN', found: 0 },
					{
						operation: 'remember',
						outcome: 'completed',
						position: 'AFTER',
						round: 1,
						found: 0,
						durationMs: null
					},
					{
						operation: 'forget',
						outcome: 'unknown',
						afterPrefix: true,
						round: 1,
						found: 0,
						durationMs: null
					}
				]
			}
		})
	);
	saved.set('alpha', 'Budget 🌍 <script>bad()</script>');
	await page.goto('/chat/alpha');
	for (let i = 0; i < 2; i++) {
		await expect(page.getByText('Partial response · Saved')).toBeVisible();
		await expect(page.getByText('Budget 🌍 <script>bad()</script>')).toBeVisible();
		await page.getByRole('button', { name: /5 actions/i }).click();
		await expect(page.getByText('Timing unknown')).toHaveCount(2);
		await expect(page.getByText('Within saved text')).toBeVisible();
		await expect(page.getByText('After saved text')).toHaveCount(2);
		await expect(page.getByText(/Saved to memory/)).toBeVisible();
		await expect(page.getByText(/Update memory.*Outcome unknown/)).toBeVisible();
		if (!i) await page.reload();
	}
	expect(turns).toEqual([]);
});

test('a disconnected draft stays local until discarded', async ({ page }) => {
	const { send, emit, turns } = await workspace(page);
	await send('alpha');
	await emit('alpha', {
		choices: [{ index: 0, delta: { content: 'Visible excerpt', partial_receipt: 'prefix' } }]
	});
	await emit('alpha', { error: { message: 'Interrupted', type: 'provider_error' } });
	const draft = page.getByLabel('Unsaved response');
	await expect(draft.getByRole('button', { name: 'Keep partial' })).toBeVisible();
	await draft.getByRole('button', { name: 'Discard' }).click();
	await expect(page.getByText('Visible excerpt')).toHaveCount(0);
	expect(turns).toEqual(['alpha']);
});

async function observedWideCall(page: Page) {
	const { send, emit, saved, turns, open } = await workspace(page);
	await page.route(/\/api\/models(\?|$)/, (r) =>
		r.fulfill({
			json: [
				{
					id: 'wide',
					displayName: 'Wide',
					contextWindow: 256000,
					capabilities: 'CHAT,FUNCTION_CALLING',
					defaultModel: true
				},
				{
					id: 'small',
					displayName: 'Small',
					contextWindow: 8000,
					automaticReserve: 2000,
					capabilities: 'CHAT'
				}
			]
		})
	);
	await page.reload();
	await send('alpha');
	saved.set('alpha', 'Ready');
	await emit('alpha', { resolved_model_id: 'wide', effective_window: 128000, choices: [] });
	await emit('alpha', { choices: [{ index: 0, delta: { content: 'Ready' } }] });
	await emit('alpha', { choices: [], usage: { prompt_tokens: 8000, completion_tokens: 1000 } });
	await emit('alpha', { choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] });
	await emit('alpha', '[DONE]');
	const meter = page.getByRole('button', { name: 'Context usage 7%' });
	await expect(meter).toBeVisible();
	return { meter, send, emit, turns, open };
}

test('automatic routing compares against the last input before resetting counters', async ({
	page
}) => {
	const { send, emit, turns, open } = await observedWideCall(page);
	await page.locator('body').evaluate((el) => el.removeAttribute('data-readyalpha'));
	await send('alpha');
	await open('beta');
	await emit('alpha', { resolved_model_id: 'small', effective_window: 8000, choices: [] });
	await expect(page.getByText(/Some history may be excluded/)).toHaveCount(0);
	await open('alpha');
	await expect(page.getByText(/Some history may be excluded/)).toBeVisible();
	expect(turns).toEqual(['alpha', 'alpha']);
});

test('a stopped response needs a decision before another generation', async ({ page }) => {
	const { send, emit, turns, open } = await workspace(page);
	await send('alpha');
	await emit('alpha', {
		choices: [{ index: 0, delta: { content: 'First excerpt', partial_receipt: 'first' } }]
	});
	await expect(page.getByText('First excerpt')).toBeVisible();
	await page.getByRole('button', { name: 'Stop generating' }).click();
	const draft = page.getByRole('region', { name: 'Unsaved response' });
	await expect(draft.getByRole('button', { name: 'Keep partial' })).toBeVisible();
	await open('beta');
	const unloadCancelled = await page.evaluate(
		() => !window.dispatchEvent(new Event('beforeunload', { cancelable: true }))
	);
	expect(unloadCancelled).toBe(true);
	await open('alpha');
	await send('alpha');
	const dialog = page.getByRole('alertdialog');
	await expect(dialog).toBeVisible();
	expect(turns).toEqual(['alpha']);
	await page.keyboard.press('Escape');
	await expect(dialog).toBeHidden();
	await expect(page.getByLabel('Message input', { exact: true })).toHaveValue('question');
	await expect(draft.getByRole('button', { name: 'Keep partial' })).toBeVisible();
	await page.getByRole('button', { name: 'Send message' }).click();
	await page.locator('body').evaluate((el) => el.removeAttribute('data-readyalpha'));
	await dialog.getByRole('button', { name: 'Discard' }).click();
	await expect(page.locator('body')).toHaveAttribute('data-readyalpha', 'yes');
	expect(turns).toEqual(['alpha', 'alpha']);
	await emit('alpha', {
		choices: [{ index: 0, delta: { content: 'Second excerpt', partial_receipt: 'second' } }]
	});
	await expect(page.getByText('Second excerpt')).toBeVisible();
	await page.getByRole('button', { name: 'Stop generating' }).click();
	await expect(draft).toContainText('Second excerpt');
});

test('a failed save never replays an interrupted turn or erases the draft', async ({ page }) => {
	const { send, emit, turns } = await workspace(page);
	let saves = 0;
	await page.route('**/api/chat/turns/*/partial', (r) =>
		++saves === 1 ? r.abort() : r.fulfill({ status: 409, json: { message: 'Changed' } })
	);
	await send('alpha');
	await emit('alpha', {
		choices: [{ index: 0, delta: { content: 'Interrupted text', partial_receipt: 'signed' } }]
	});
	await emit('alpha', { error: { message: 'Interrupted', type: 'provider_error' } });
	const draft = page.getByRole('region', { name: 'Unsaved response' });
	const dialog = page.getByRole('alertdialog');
	await expect(draft.getByRole('button', { name: 'Keep partial' })).toBeVisible();
	await page.getByRole('button', { name: 'Retry', exact: true }).click();
	await dialog.getByRole('button', { name: 'Keep partial' }).click();
	await expect(draft).toContainText('Save not confirmed');
	await draft.getByRole('button', { name: 'Keep partial' }).click();
	await expect(draft).toContainText('History changed');
	await send('alpha');
	await expect(dialog).toContainText('Cancel to copy');
	await expect(dialog.getByRole('button', { name: 'Keep partial' })).toHaveCount(0);
	await dialog.getByRole('button', { name: 'Cancel' }).click();
	await expect(draft).toContainText('Interrupted text');
	expect(turns).toEqual(['alpha']);
	expect(saves).toBe(2);
});

test('a smaller selection cannot change the observed window or replay a turn', async ({ page }) => {
	const { meter, turns } = await observedWideCall(page);
	await page.getByRole('button', { name: 'Select model', exact: true }).click();
	await page.getByText('Small', { exact: true }).first().click();
	await expect(page.getByRole('alertdialog')).toContainText('Some history may be excluded');
	await page.getByRole('button', { name: 'Switch model', exact: true }).click();
	await meter.click();
	const panel = page.locator('.usage-panel');
	await expect(panel).toContainText('Last call · Wide');
	await expect(panel).toContainText('128,000 tokens');
	expect(turns).toEqual(['alpha']);
});

test('Cancel and Keep partial preserve the next question and uploaded file without sending', async ({
	page
}) => {
	const { send, emit, turns, saved } = await workspace(page);
	const text = 'The first two measurements were stable.';
	let keeps = 0;
	await page.route('**/api/chat/turns/*/partial', (r) => {
		expect(r.request().postDataJSON()).toEqual({ threadId: 'alpha', text, receipt: 'prefix' });
		keeps++;
		saved.set('alpha', text);
		return r.fulfill({ status: 204 });
	});
	await page.route('**/api/files', (r) =>
		r.fulfill({
			status: 201,
			json: { id: 'file-next', filename: 'data.txt', size: 4, contentType: 'text/plain' }
		})
	);
	await send('alpha');
	await emit('alpha', {
		choices: [{ index: 0, delta: { content: text, partial_receipt: 'prefix' } }]
	});
	await expect(page.getByText(text)).toBeVisible();
	await page.getByRole('button', { name: 'Stop generating' }).click();
	await expect(page.getByRole('region', { name: 'Unsaved response' })).toBeVisible();
	const input = page.getByLabel('Message input', { exact: true });
	await input.fill('Compare these samples');
	const uploaded = page.waitForResponse('**/api/files');
	await page
		.locator('input[type=file]')
		.first()
		.setInputFiles({ name: 'data.txt', mimeType: 'text/plain', buffer: Buffer.from('data') });
	await uploaded;
	for (const decision of ['Cancel', 'Keep partial']) {
		await page.getByRole('button', { name: 'Send message', exact: true }).click();
		const dialog = page.getByRole('alertdialog');
		await dialog.getByRole('button', { name: decision, exact: true }).click();
		await expect(dialog).toBeHidden();
		if (decision === 'Keep partial')
			await expect(page.getByRole('region', { name: 'Unsaved response' })).toHaveCount(0);
		await expect(input).toHaveValue('Compare these samples');
		await expect(page.getByText('data.txt', { exact: true })).toBeVisible();
		expect(turns).toEqual(['alpha']);
		expect(keeps).toBe(decision === 'Cancel' ? 0 : 1);
	}
	await expect(page.getByText(text)).toHaveCount(1);
});

const textChunk = (content: string) => ({ choices: [{ index: 0, delta: { content } }] });
const callChunk = (id: string, name: string, index = 0) => ({
	choices: [
		{
			index: 0,
			delta: { tool_calls: [{ index, id, function: { name, arguments: '{"private":true}' } }] }
		}
	]
});
const startedChunk = (id: string) => ({ status: { id, phase: 'started' } });
const resultChunk = (id: string, failed = false) => ({
	tool_result: { tool_call_id: id, content: 'private tool output', failed }
});

test('one activity row replaces the text cursor and clears after continuation and reload', async ({
	page
}) => {
	const { send, emit, saved, turns } = await workspace(page);
	await send('alpha');
	const push = (chunk: unknown) => emit('alpha', chunk);
	const cursor = page.locator('.streaming-cursor'),
		row = page.locator('.status-indicator');
	await push(textChunk('Introduction.'));
	await expect(cursor).toHaveCount(1);
	for (const [id, label] of [
		['web_search', 'Searching the web'],
		['read_artifact', 'Reading document'],
		['read_skill', 'Loading guidance']
	]) {
		await push(callChunk(id, id));
		await expect(cursor).toHaveCount(0);
		await push(startedChunk(id));
		await expect(row).toHaveCount(1);
		await expect(row).toContainText(label);
		await expect(page.locator('.chat-message.assistant')).not.toContainText('private tool output');
		await push(resultChunk(id));
		await expect(row).toContainText('Waiting for the next response');
		await expect(cursor).toHaveCount(0);
	}
	await push(textChunk(' Conclusion.'));
	await expect(cursor).toHaveText('Introduction. Conclusion.');
	await expect(row).toHaveCount(0);
	saved.set('alpha', 'Introduction. Conclusion.');
	await push({ choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] });
	await push('[DONE]');
	await expect(page.getByText('Introduction. Conclusion.')).toHaveCount(1);
	await page.reload();
	await expect(page.getByText('Introduction. Conclusion.')).toBeVisible();
	await expect(page.locator('.tool-call-block,.status-indicator,.streaming-cursor')).toHaveCount(0);
	expect(turns).toEqual(['alpha']);
});

test('parallel calls share one clock across navigation and stop', async ({ page }) => {
	const { send, emit, open, cancels } = await workspace(page);
	await send('alpha');
	for (const index of [0, 1, 2]) {
		await emit('alpha', callChunk('call' + index, 'read_skill', index));
		await emit('alpha', startedChunk('call' + index));
	}
	const row = page.locator('.status-indicator');
	await expect(row).toContainText('Running 3 actions');
	await expect(row.locator('.elapsed-time')).toHaveText('1s');
	await open('beta');
	await expect(row).toHaveCount(0);
	await open('alpha');
	await expect(row.locator('.elapsed-time')).not.toHaveText('0s');
	await emit('alpha', resultChunk('call0'));
	await expect(row).toContainText('Running 2 actions');
	await page.getByRole('button', { name: 'Stop generating' }).click();
	await expect(row).toHaveCount(0);
	await expect.poll(() => cancels.length).toBe(1);
});

test('approval decisions keep the panel and redact failed tool diagnostics', async ({ page }) => {
	const { send, emit } = await workspace(page);
	const decisions: string[] = [];
	await page.route('**/api/tool-approvals/*', (r) => {
		decisions.push(r.request().postDataJSON().decision);
		return r.fulfill({ status: 204 });
	});
	await send('alpha');
	for (const [index, choice] of ['Allow once', 'Decline'].entries()) {
		const id = 'a' + index,
			name = 'personal::Calendar::add_event';
		await emit('alpha', callChunk(id, name));
		await emit('alpha', {
			approval_required: {
				approval_id: id,
				tool_call_id: id,
				tool_name: name,
				arguments: '{}',
				server_name: 'Calendar',
				is_personal: true,
				trust_ceiling: 'ALWAYS'
			}
		});
		await expect(page.locator('.approval-panel')).toBeVisible();
		await expect(page.locator('.status-indicator,.streaming-cursor')).toHaveCount(0);
		await page.getByRole('button', { name: choice, exact: true }).click();
		await expect(page.locator('.approval-panel')).toHaveCount(0);
		if (!index) await expect(page.locator('.status-indicator')).toContainText('Using Calendar');
		await emit('alpha', resultChunk(id, !!index));
	}
	expect(decisions).toEqual(['APPROVED', 'REJECTED']);
	await expect(page.locator('.chat-message .failure')).toHaveCount(1);
	await expect(page.locator('.chat-message.assistant')).not.toContainText('private');
});

for (const width of [360, 390]) {
	test('visual fences retain the shared mask until ready at ' + width + 'px', async ({ page }) => {
		const { send, emit } = await workspace(page);
		await page.setViewportSize({ width, height: 810 });
		if (width === 360) await page.emulateMedia({ reducedMotion: 'reduce' });
		await send('alpha');
		const add = (s: string) => emit('alpha', textChunk(s));
		const mask = page.locator('.inline-visual .glass');
		await add('Trend\n\n```chart\n');
		await expect(mask).toHaveCount(1);
		const original = await mask.elementHandle();
		await add('{"kind":"line","series":[{"values":[1,2,3]}]}\n');
		await expect(page.locator('.streaming-cursor,.inline-visual pre')).toHaveCount(0);
		expect(await original!.evaluate((el) => el.isConnected)).toBe(true);
		expect(await mask.locator('.ice').evaluate((el) => getComputedStyle(el).animationName)).toMatch(
			width === 360 ? /^none$/ : /illuminate$/
		);
		await add('```\n');
		await expect(mask).toHaveCount(0);
		const chart = page.locator('.inline-visual canvas');
		await expect(chart).toBeVisible();
		const first = await chart.elementHandle();
		await add('\nSteps\n\n```mermaid\nflowchart LR\n');
		await expect(mask).toHaveCount(1);
		const renderer = Promise.withResolvers<void>();
		await page.route('**/*.js', async (route) => {
			await renderer.promise;
			await route.continue();
		});
		try {
			await add('A-->B\n```\n\nConclusion');
			await expect(page.getByText('Conclusion')).toBeVisible();
			await expect(mask).toHaveCount(1);
			await expect(page.locator('.streaming-cursor')).toHaveCount(0);
		} finally {
			renderer.resolve();
		}
		await expect(mask).toHaveCount(0);
		await expect(page.locator('.streaming-cursor')).toHaveText('Conclusion');
		await expect(page.locator('.inline-visual img')).toBeVisible();
		expect(await first!.evaluate((el) => el.isConnected)).toBe(true);
		await add('\n```mermaid\nnot a diagram\n```\n');
		await expect(page.locator('.inline-visual pre')).toContainText('not a diagram');
		await expect(mask).toHaveCount(0);
		await add('\n```chart\n{');
		await expect(mask).toHaveCount(1);
		expect(
			await page.locator('.message-list').evaluate((el) => el.scrollWidth <= el.clientWidth + 1)
		).toBe(true);
		await page.getByRole('button', { name: 'Stop generating' }).click();
		await expect(mask).toHaveCount(0);
	});
}

test('a finished plot remains mounted through tool use and durable history synchronization', async ({
	page
}) => {
	const { emit, send, saved, turns } = await workspace(page);
	const source = 'Results\n\n```chart\n{"kind":"bar","series":[{"values":[3,5]}]}\n```\n';
	await send('alpha');
	await emit('alpha', textChunk(source));
	const chart = page.locator('.inline-visual canvas');
	await expect(chart).toBeVisible();
	const original = await chart.elementHandle();
	await emit('alpha', callChunk('a', 'read_skill'));
	await emit('alpha', startedChunk('a'));
	await expect(page.locator('.status-indicator')).toContainText('Loading guidance');
	await emit('alpha', resultChunk('a'));
	await emit('alpha', textChunk('Done.'));
	saved.set('alpha', source + 'Done.');
	await emit('alpha', { choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] });
	await emit('alpha', '[DONE]');
	await expect(page.getByLabel('Open in Canvas')).toBeVisible();
	await expect(page.getByLabel('Message input', { exact: true })).toBeEditable();
	expect(await original!.evaluate((el) => el.isConnected)).toBe(true);
	await expect(page.locator('.streaming-cursor,.status-indicator,.generation')).toHaveCount(0);
	expect(turns).toEqual(['alpha']);
});

test('mobile activity respects a reader who has scrolled away', async ({ page }) => {
	const { send, emit } = await workspace(page);
	await page.setViewportSize({ width: 390, height: 844 });
	await send('alpha');
	const list = page.locator('.message-list');
	await emit('alpha', textChunk('Summary paragraph.\n\n'.repeat(70)));
	await expect.poll(() => list.evaluate((el) => el.scrollTop)).toBeGreaterThan(200);
	await list.evaluate((el) => (el.scrollTop = 50));
	await expect.poll(() => list.evaluate((el) => el.scrollTop)).toBe(50);
	await emit('alpha', callChunk('a', 'search_conversations'));
	await emit('alpha', startedChunk('a'));
	const row = page.locator('.status-indicator');
	await expect(row).toContainText('Searching conversations');
	const height = await row.evaluate((el) => el.clientHeight);
	await expect(row.locator('.elapsed-time')).toHaveText(/^[1-9]\d*s$/);
	expect(await row.evaluate((el) => el.clientHeight)).toBe(height);
	expect(await row.evaluate((el) => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
	expect(await list.evaluate((el) => el.scrollTop)).toBe(50);
});

test('approval queue resets scope, handles failed submission and cancels outstanding calls', async ({
	page
}) => {
	const { send, emit } = await workspace(page);
	const decisions: unknown[] = [];
	await page.route('**/api/tool-approvals/*', (r) => {
		if (r.request().method() === 'GET') return r.fulfill({ json: { state: 'PENDING' } });
		decisions.push(r.request().postDataJSON());
		return r.fulfill({ status: decisions.length === 1 ? 409 : 204 });
	});
	await send('alpha');
	const panel = page.locator('.approval-panel');
	for (let i = 0; i < 3; i++) {
		const id = 'approval' + i,
			name = 'personal::Archive::search_conversations';
		await emit('alpha', callChunk(id, name, i));
		await emit('alpha', {
			approval_required: {
				approval_id: id,
				tool_call_id: id,
				tool_name: name,
				server_name: 'Archive',
				arguments: JSON.stringify({ query: 'Aurora ' + i }),
				is_personal: true,
				trust_ceiling: 'ALWAYS'
			}
		});
	}
	await expect(panel).toHaveCount(1);
	await expect(panel).toContainText('Aurora 0');
	const button = (name: string) => panel.getByRole('button', { name, exact: true });
	await button('Allow once').click();
	await expect(panel.getByRole('alert')).toContainText('Decision not confirmed');
	const duration = button('Permission duration');
	await duration.focus();
	await page.keyboard.press('Enter');
	await expect(panel.getByRole('radio', { name: 'Allow once' })).toBeFocused();
	await page.keyboard.press('ArrowDown');
	await page.keyboard.press('Escape');
	await expect(duration).toBeFocused();
	expect(decisions).toHaveLength(1);
	await button('Allow for this conversation').click();
	await expect(panel).toContainText('Aurora 1');
	await expect(button('Allow once')).toBeVisible();
	await button('Cancel all (2)').click();
	await expect(panel).toHaveCount(0);
	expect(decisions).toEqual([
		{ decision: 'APPROVED', trustLevelGrant: null },
		{ decision: 'APPROVED', trustLevelGrant: 'SESSION' },
		...Array(2).fill({ decision: 'CANCELLED', trustLevelGrant: null })
	]);
});

for (const width of [360, 390]) {
	test(
		'approval details wrap and persistent consent requires a separate click at ' + width + 'px',
		async ({ page }) => {
			const { send, emit } = await workspace(page);
			await page.setViewportSize({ width, height: 810 });
			await page.emulateMedia({
				reducedMotion: 'reduce',
				colorScheme: width === 360 ? 'dark' : 'light'
			});
			const grants: string[] = [];
			await page.route('**/api/tool-approvals/*', (r) => {
				grants.push(r.request().postDataJSON().trustLevelGrant);
				return r.fulfill({ status: 204 });
			});
			await send('alpha');
			const id = 'doc',
				name = 'personal::Archive::read_document';
			await emit('alpha', callChunk(id, name));
			const path = 'Aurora'.repeat(100);
			await emit('alpha', {
				approval_required: {
					approval_id: id,
					tool_call_id: id,
					tool_name: name,
					server_name: 'Archive',
					arguments: JSON.stringify({ path }),
					tool_description: path,
					is_personal: true,
					trust_ceiling: 'ALWAYS'
				}
			});
			const panel = page.locator('.approval-panel');
			await panel.getByRole('button', { name: 'Details' }).click();
			await expect(panel.locator('pre')).toHaveText(JSON.stringify({ path }));
			expect(
				await panel.evaluate(
					(el) => el.scrollWidth <= el.clientWidth && el.getBoundingClientRect().right <= innerWidth
				)
			).toBe(true);
			await panel.getByRole('button', { name: 'Permission duration' }).click();
			await panel.getByRole('radio', { name: 'Always allow' }).check();
			expect(grants).toHaveLength(0);
			await panel.getByRole('button', { name: 'Always allow' }).click();
			await expect(panel).toHaveCount(0);
			expect(grants).toEqual(['ALWAYS']);
		}
	);
}

test('external approval presents flat inputs and preserves ambiguous input on mobile', async ({
	page
}) => {
	const { send, emit } = await workspace(page);
	const decisions: string[] = [];
	await page.route('**/api/tool-approvals/*', (r) => {
		decisions.push(r.request().postDataJSON().decision);
		return r.fulfill({ status: 204 });
	});
	await send('alpha');
	await page.setViewportSize({ width: 360, height: 820 });
	const panel = page.locator('.approval-panel');
	const details = panel.getByRole('button', { name: 'Details' });
	const raw = JSON.stringify({
		record_id: '001',
		notifyOwner: false,
		recipients: ['alex@example.com', 'b'.repeat(100)],
		limit: 30
	});
	const duplicate = '{"target":"one","target":"two"}';
	for (const [index, args] of [raw, duplicate].entries()) {
		const id = 'op' + index,
			name = 'Projects::modify';
		await emit('alpha', callChunk(id, name, index));
		await emit('alpha', {
			approval_required: {
				approval_id: id,
				tool_call_id: id,
				tool_name: name,
				server_name: 'Projects',
				arguments: args,
				is_personal: false
			}
		});
		await expect(panel).toContainText('Projects');
		if (!index) {
			await expect(panel.getByRole('term')).toHaveText([
				'Record id',
				'Notify Owner',
				'Recipients',
				'Limit'
			]);
			await expect(panel.getByRole('listitem')).toHaveText(['alex@example.com', 'b'.repeat(100)]);
			await expect(panel.locator('pre')).toHaveCount(0);
			expect(await panel.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(true);
			await details.press('Enter');
		}
		await expect(details).toHaveAttribute('aria-expanded', 'true');
		await expect(panel.locator('pre')).toHaveText(args);
		expect(decisions).toHaveLength(index);
		await panel.getByRole('button', { name: 'Decline' }).click();
		await expect(panel).toHaveCount(0);
		await emit('alpha', resultChunk(id, true));
	}
	expect(decisions).toEqual(['REJECTED', 'REJECTED']);
});

test('a visual stream keeps the same mask through a delayed sandbox acknowledgement', async ({
	page
}) => {
	await page.setViewportSize({ width: 1280, height: 800 });
	const { send, emit, saved } = await workspace(page);
	const item = {
		id: 'row',
		artifactId: 'one',
		threadId: 'alpha',
		messageId: 'm1',
		title: 'Polar',
		type: 'interactive_component',
		language: 'html',
		version: 1,
		createdAt: new Date().toISOString()
	};
	const content = '<!doctype html><html><body><main>Station</main></body></html>';
	await page.route('**/api/threads/alpha/artifacts*', (r) => r.fulfill({ json: [item] }));
	await page.route('**/api/artifacts/one', (r) => r.fulfill({ json: { ...item, content } }));
	let loads = 0;
	page.on('request', (r) => {
		if (r.url().includes('/_sandbox/runtime.html')) loads++;
	});
	await send('alpha');
	const delta = (fields: object) => emit('alpha', { artifact: { id: 'one', ...fields } });
	await delta({ title: 'Polar' });
	const canvas = page.locator('.canvas-content');
	const mask = canvas.locator('.generation .glass');
	await expect(mask).toBeVisible();
	await mask.evaluate((node) => {
		const sample = () => {
			const region = document.querySelector<HTMLElement>('.canvas-content');
			if (
				!node.isConnected ||
				!node.getClientRects().length ||
				/<!do|<html|<main/i.test(region?.innerText ?? '')
			)
				document.body.dataset.flash = 'yes';
			tick = requestAnimationFrame(sample);
		};
		let tick = requestAnimationFrame(sample);
		window.addEventListener(
			'message',
			function hold(event: MessageEvent) {
				if (event.data?.type !== 'nyravio:rendered') return;
				event.stopImmediatePropagation();
				window.removeEventListener('message', hold, true);
				document.body.dataset.held = 'yes';
				window.addEventListener(
					'release-preview',
					() => {
						cancelAnimationFrame(tick);
						window.dispatchEvent(
							new MessageEvent('message', { source: event.source, data: event.data })
						);
					},
					{ once: true }
				);
			},
			true
		);
	});
	await delta({ content_delta: '<!do' });
	await delta({ type: item.type, language: 'html', content_delta: content.slice(4) });
	await delta({ version: 'complete' });
	await expect(mask).toBeVisible();
	await expect(canvas.locator('iframe')).toHaveCount(0);
	saved.set('alpha', 'Saved');
	await emit('alpha', { choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] });
	await emit('alpha', '[DONE]');
	await expect(page.locator('body')).toHaveAttribute('data-held', 'yes');
	await expect(canvas.locator('iframe')).toBeHidden();
	await expect(mask).toBeVisible();
	await expect(page.locator('body')).not.toHaveAttribute('data-flash', 'yes');
	await page.evaluate(() => window.dispatchEvent(new Event('release-preview')));
	await expect(canvas.frameLocator('iframe').getByText('Station')).toBeVisible();
	await expect(mask).toHaveCount(0);
	expect(loads).toBe(1);
});

test('Stop leaves incomplete HTML inert and readable only on request', async ({ page }) => {
	await page.setViewportSize({ width: 1600, height: 900 });
	await page.emulateMedia({ reducedMotion: 'reduce' });
	const { send, emit } = await workspace(page);
	await send('alpha');
	await emit('alpha', {
		artifact: {
			id: 'one',
			title: 'Page',
			type: 'document',
			content_delta: '<html><main>unfinished'
		}
	});
	const canvas = page.locator('.canvas-content');
	await expect(canvas.locator('.generation .glass')).toBeVisible();
	await page.getByRole('button', { name: 'Stop generating' }).click();
	await expect(canvas.locator('.generation')).toHaveCount(0);
	await expect(canvas.getByText('unfinished', { exact: false })).toBeHidden();
	await canvas.getByText('View interrupted source').click();
	await expect(canvas.locator('pre')).toHaveText('<html><main>unfinished');
	await expect(canvas.locator('iframe')).toHaveCount(0);
});
