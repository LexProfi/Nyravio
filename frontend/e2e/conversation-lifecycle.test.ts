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
	const open = async (id: string) => {
		await page.getByText('Conversation ' + id, { exact: true }).click();
		await expect(page).toHaveURL(new RegExp('/chat/' + id + '$'));
	};
	await page.route(/\/api\/threads(\?|$)/, (r) =>
		r.fulfill({
			json: {
				content: ['alpha', 'beta'].map((id) => ({
					id,
					title: 'Conversation ' + id,
					updatedAt: now
				})),
				totalPages: 1,
				totalElements: 2,
				number: 0
			}
		})
	);
	await page.route('**/api/threads/*/messages?*', (r) => {
		const id = new URL(r.request().url()).pathname.split('/')[3];
		const content = saved.has(id)
			? ['question', saved.get(id)].map((content, i) => ({
					id: 'm' + i,
					threadId: id,
					role: i ? 'ASSISTANT' : 'USER',
					content,
					createdAt: now
				}))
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
	return { turns, cancels, emit, send, open, saved };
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
	await expect(page.locator('.tool-call-block')).toBeVisible();
	await open('beta');
	await expect(page.locator('.tool-call-block')).toHaveCount(0);
	await open('alpha');
	await expect(page.locator('.tool-call-block')).toContainText('lookup');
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
	await open('beta');
	await expect(page.getByText('Provider timed out', { exact: true })).toBeVisible();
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
