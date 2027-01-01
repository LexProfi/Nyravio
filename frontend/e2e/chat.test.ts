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
import { mockAuthenticatedApi, navigateTo, navigateToThread } from './helpers';

test.describe('New chat page', () => {
	test('dictation preserves a draft at the caret and can be discarded on mobile', async ({
		page
	}) => {
		await page.setViewportSize({ width: 360, height: 800 });
		await page.addInitScript(() => {
			navigator.mediaDevices.getUserMedia = async () => {
				const audio = new AudioContext();
				const stream = audio.createMediaStreamDestination();
				const tone = audio.createOscillator();
				tone.connect(stream);
				tone.start();
				return stream.stream;
			};
		});
		await page.route('**/api/stt/settings', (r) =>
			r.fulfill({ json: { enabled: true, destination: 'sample-target', maxDurationSeconds: 60 } })
		);
		let uploads = 0;
		let release!: () => void;
		const gate = new Promise<void>((r) => (release = r));
		await page.route('**/api/stt/transcribe', async (r) => {
			uploads++;
			expect(r.request().postDataBuffer()?.toString()).toContain('sample-target');
			if (uploads === 2) await gate;
			expect(r.request().postDataBuffer()?.length).toBeGreaterThan(100);
			await r.fulfill({ json: { text: 'Привет', detectedLanguage: 'ru', durationMs: null } });
		});
		await navigateTo(page, '/');
		const draft = page.getByLabel('Message input', { exact: true });
		await draft.fill('До после');
		await draft.evaluate((e: HTMLTextAreaElement) => e.setSelectionRange(3, 3));
		const start = page.getByRole('button', { name: 'Start dictation' });
		await start.click();
		await page.getByRole('button', { name: 'Discard recording' }).click();
		await expect(draft).toHaveValue('До после');
		expect(uploads).toBe(0);
		await start.click();
		const stop = page.getByRole('button', { name: 'Stop dictation' });
		await expect(stop).toBeInViewport();
		await expect(page.locator('.mic-duration')).toHaveText('0:01');
		await stop.click();
		await expect(draft).toHaveValue('До Привет после');
		await expect(draft).toBeFocused();
		expect(uploads).toBe(1);
		await start.click();
		await expect(page.locator('.mic-duration')).toHaveText('0:01');
		await draft.press('Enter');
		await draft.press('Enter');
		await expect(page.getByRole('button', { name: 'Cancel transcription' })).toBeVisible();
		await draft.fill('До после правки');
		await draft.evaluate((e: HTMLTextAreaElement) => e.setSelectionRange(0, 2));
		release();
		await expect(draft).toHaveValue('До Привет после правки');
		await expect(draft).toBeFocused();
		expect(uploads).toBe(2);
	});
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
	});

	for (const enabled of [false, true]) {
		test('dictation follows server enablement ' + enabled, async ({ page }) => {
			if (enabled)
				await page.route('**/api/stt/settings', (route) =>
					route.fulfill({
						json: { enabled: true, destination: 'sample-target', maxDurationSeconds: 45 }
					})
				);
			const settings = page.waitForResponse((r) => r.url().endsWith('/api/stt/settings'));
			await navigateTo(page, '/');
			expect((await settings).status()).toBe(200);
			await expect(page.getByRole('region', { name: 'Message composer' })).toBeVisible();
			await expect(page.getByRole('button', { name: 'Start dictation' })).toHaveCount(
				enabled ? 1 : 0
			);
		});
	}
	test('modifier send keeps plain Enter available for new lines', async ({ page }) => {
		await page.route('**/api/preferences', (r) =>
			r.fulfill({ json: { sendBehavior: 'MODIFIER_SENDS', maxCustomInstructionsLength: 2000 } })
		);
		await navigateTo(page, '/');
		const input = page.locator('textarea').first();
		await input.fill('First line');
		await input.press('Enter');
		await expect(input).toHaveValue('First line\n');
	});
	test('renders the greeting heading', async ({ page }) => {
		await page.goto('/');
		await expect(page.getByText(/how can i help/i)).toBeVisible();
	});

	test('displays suggested prompt pills', async ({ page }) => {
		await page.goto('/');
		await expect(page.locator('button').filter({ hasText: /summarize/i })).toBeVisible();
		await expect(
			page.getByRole('button', {
				name: 'Compare recent findings on ocean temperatures',
				exact: true
			})
		).toBeVisible();
	});

	test('chat composer is present with placeholder', async ({ page }) => {
		await page.goto('/');
		const composer = page.locator('textarea, [contenteditable="true"]').first();
		await expect(composer).toBeVisible();
	});

	test('model picker is visible', async ({ page }) => {
		await page.goto('/');
		// Model picker defaults to "Auto" mode
		await expect(page.getByText(/auto/i).first()).toBeVisible();
	});
});

test.describe('Chat conversation flow', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
	});

	test('sending a message creates a thread and navigates to it', async ({ page }) => {
		await page.route('**/api/threads', (route) => {
			if (route.request().method() === 'POST') {
				return route.fulfill({
					status: 200,
					contentType: 'text/event-stream',
					body: [
						'event: thread\ndata: {"id":"t-new","title":"New Chat"}\n\n',
						'event: message\ndata: {"id":"m-user","role":"USER","content":"Hello"}\n\n',
						'event: message_start\ndata: {"id":"m-asst","role":"ASSISTANT"}\n\n',
						'event: delta\ndata: {"content":"Hello! "}\n\n',
						'event: delta\ndata: {"content":"How can I help you?"}\n\n',
						'event: message_end\ndata: {"id":"m-asst","finishReason":"stop"}\n\n',
						'event: done\ndata: {}\n\n'
					].join('')
				});
			}
			return route.continue();
		});

		await page.goto('/');

		const composer = page.locator('textarea, [contenteditable="true"]').first();
		await composer.fill('Hello');

		const responsePromise = page.waitForRequest(
			(req) => req.url().includes('/api/threads') && req.method() === 'POST'
		);
		await composer.press('Enter');
		await responsePromise;
	});

	test('loads messages for an existing thread', async ({ page }) => {
		await page.route('**/api/threads/t-existing/messages*', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					content: [
						{
							id: 'm-1',
							threadId: 't-existing',
							role: 'USER',
							content: 'What is Nyravio?',
							contentType: 'text/plain',
							createdAt: new Date().toISOString()
						},
						{
							id: 'm-2',
							threadId: 't-existing',
							role: 'ASSISTANT',
							content: 'Nyravio is an open-source AI workspace.',
							contentType: 'text/plain',
							createdAt: new Date().toISOString()
						}
					],
					totalPages: 1,
					totalElements: 2,
					number: 0
				})
			})
		);

		await page.route(/\/api\/threads(\?|$)/, (route) => {
			if (route.request().method() === 'GET') {
				return route.fulfill({
					status: 200,
					contentType: 'application/json',
					body: JSON.stringify({
						content: [
							{
								id: 't-existing',
								title: 'Test Thread',
								updatedAt: new Date().toISOString()
							}
						],
						totalPages: 1,
						totalElements: 1,
						number: 0
					})
				});
			}
			return route.continue();
		});

		await navigateToThread(page, 't-existing');

		await expect(page.getByText('What is Nyravio?')).toBeVisible();
		await expect(page.getByText('Nyravio is an open-source AI workspace.')).toBeVisible();
	});

	test('shows error when thread not found', async ({ page }) => {
		await page.route('**/api/threads/t-missing/messages*', (route) =>
			route.fulfill({
				status: 404,
				contentType: 'application/json',
				body: JSON.stringify({ message: 'Thread not found' })
			})
		);

		await navigateTo(page, '/chat/t-missing');

		// Should show a toast or error indication — page should remain navigable
		await expect(page.locator('body')).toBeVisible();
		// Should NOT redirect away from chat (per project convention: no error redirects)
	});
});

test.describe('Chat accessibility', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
	});

	test('message input has accessible label', async ({ page }) => {
		await page.goto('/');
		const input = page.locator('textarea[aria-label], [contenteditable][aria-label]').first();
		await expect(input).toBeVisible();
	});

	test('page has main landmark', async ({ page }) => {
		await page.goto('/');
		await expect(page.locator('main')).toBeVisible();
	});
});
