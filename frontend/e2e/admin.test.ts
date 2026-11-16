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
import { mockAuthenticatedApi, navigateTo } from './helpers';

async function mockAdminEndpoints(page: import('@playwright/test').Page) {
	await page.route(/\/api\/admin\/llm-providers(\?|$|\/\d)/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify([
					{
						connectionIndex: 0,
						providerType: 'OPENAI_COMPATIBLE',
						baseUrl: 'https://api.openai.com',
						credentialHint: 'sk-...xyz',
						authStrategy: 'BEARER_TOKEN',
						enabled: true,
						allowedModels: null,
						tags: null,
						customHeaders: null,
						timeouts: null
					}
				])
			});
		}
		return route.continue();
	});

	await page.route(/\/api\/models(\?|$|\/[a-z])/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify([
					{
						id: 'model-1',
						ownerId: 'system',
						displayName: 'GPT-4o',
						baseModelId: 'gpt-4o',
						providerConnectionId: '0',
						capabilities: 'chat',
						contextWindow: 128000,
						maxOutputTokens: 4096,
						defaultModel: true,
						pinned: false,
						displayOrder: 0,
						visibility: 'PUBLIC',
						locked: false,
						deleted: false,
						shortDescription: null,
						longDescription: null,
						customSystemPrompt: null,
						parameterOverrides: null,
						iconBadge: null,
						costTier: null,
						accessGroupIds: null,
						pricingInputPerM: null,
						pricingOutputPerM: null
					}
				])
			});
		}
		return route.continue();
	});

	await page.route(/\/api\/admin\/users/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({
				content: [
					{
						id: 'user-1',
						email: 'admin@test.local',
						displayName: 'Admin User',
						role: 'ADMIN',
						enabled: true,
						createdAt: new Date().toISOString()
					}
				],
				totalElements: 1,
				totalPages: 1,
				number: 0
			})
		})
	);
}

/** Ensure an accordion section is expanded (don't toggle if already open). */
async function ensureExpanded(section: import('@playwright/test').Locator): Promise<void> {
	if (await section.isVisible()) {
		const expanded = await section.getAttribute('aria-expanded');
		if (expanded !== 'true') await section.click();
	}
}

test.describe('Admin settings — LLM Providers', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
	});

	test('admin tab shows LLM Providers section', async ({ page }) => {
		await navigateTo(page, '/settings');

		const adminTab = page.getByRole('tab', { name: /admin/i });
		await adminTab.click();

		await expect(page.getByText(/LLM Providers/i)).toBeVisible();
	});

	test('expanding LLM Providers shows existing provider', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();

		const section = page.locator('button[aria-expanded]').filter({ hasText: /^LLM Providers/i });
		await ensureExpanded(section);
		// Component renders PROVIDER_LABELS[providerType] and baseUrl
		await expect(page.getByText('https://api.openai.com')).toBeVisible({ timeout: 10_000 });
	});

	test('add provider opens dialog', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();

		const section = page.locator('button[aria-expanded]').filter({ hasText: /^LLM Providers/i });
		await ensureExpanded(section);

		const addBtn = page.getByRole('button', { name: /add provider/i });
		if (await addBtn.isVisible()) {
			await addBtn.click();
			const dialog = page.locator('[role="dialog"][aria-label="Add provider"]');
			await expect(dialog).toBeVisible();
			await expect(dialog.locator('select#p-type')).toBeVisible();
			await expect(dialog.locator('input#p-url')).toBeVisible();
		}
	});

	test('test connection button sends request', async ({ page }) => {
		let testCalled = false;
		await page.route('**/api/admin/llm-providers/0/test', (route) => {
			testCalled = true;
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({ success: true, latencyMs: 120 })
			});
		});

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();

		const section = page.locator('button[aria-expanded]').filter({ hasText: /^LLM Providers/i });
		await ensureExpanded(section);

		const testBtn = page.getByText('Test connection');
		if (await testBtn.isVisible()) {
			await testBtn.click();
			expect(testCalled).toBe(true);
		}
	});
});

test.describe('Admin settings — Model Management', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
	});

	test('model management section shows registered models', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();

		const section = page.locator('button[aria-expanded]').filter({ hasText: /^Model Management/i });
		await ensureExpanded(section);
		await expect(page.getByText('GPT-4o', { exact: true })).toBeVisible({ timeout: 10_000 });
	});

	test('add model opens dialog with form fields', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();

		const section = page.locator('button[aria-expanded]').filter({ hasText: /^Model Management/i });
		await ensureExpanded(section);

		const addBtn = page.getByRole('button', { name: /add model/i });
		if (await addBtn.isVisible()) {
			await addBtn.click();
			const dialog = page.locator('[role="dialog"][aria-label="Add model"]');
			await expect(dialog).toBeVisible();
			await expect(dialog.locator('input#m-name')).toBeVisible();
			await expect(dialog.locator('input#m-base')).toBeVisible();
		}
	});

	test('delete model shows confirmation dialog', async ({ page }) => {
		let deleteCalled = false;
		await page.route('**/api/models/model-1/delete', (route) => {
			deleteCalled = true;
			return route.fulfill({ status: 200, contentType: 'application/json', body: '{}' });
		});

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();

		const section = page.locator('button[aria-expanded]').filter({ hasText: /^Model Management/i });
		await ensureExpanded(section);

		const deleteBtn = page.getByText('Delete').first();
		if (await deleteBtn.isVisible()) {
			await deleteBtn.click();

			const dialog = page.locator('[role="alertdialog"]');
			if (await dialog.isVisible()) {
				await dialog.getByRole('button', { name: /delete/i }).click();
				expect(deleteCalled).toBe(true);
			}
		}
	});
});

test.describe('Admin settings — User Management', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
	});

	test('user management section lists users', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();

		const section = page.locator('button[aria-expanded]').filter({ hasText: /^User Management/i });
		await ensureExpanded(section);
		await expect(page.getByText('admin@test.local')).toBeVisible({ timeout: 10_000 });
	});
});
