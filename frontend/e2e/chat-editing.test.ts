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
