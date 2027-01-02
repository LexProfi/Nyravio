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
	await page.route('**/api/permissions/effective/me', (r) =>
		r.fulfill({ json: { userId: 'e2e-user', permissions: ['WRITE_MODELS'] } })
	);
	// Admin config — return 404 so config components apply safe defaults.
	// Without this, the base catch-all returns `[]` for /api/admin/config/*
	// and components crash reading .value on an array.
	await page.route(/\/api\/admin\/config\//, (route) =>
		route.fulfill({ status: 404, contentType: 'application/json', body: '{}' })
	);

	await page.route('**/api/admin/config/prompts/builtins', (r) =>
		r.fulfill({
			json: {
				profiles: [],
				core: '',
				behavior: '',
				background: {},
				preferences: { 'verbosity.concise': 'Use few words.', language: '{language}.' },
				memory: {
					memoryModuleEnabled: true,
					maxFactsPerUser: 500,
					minRelevanceScore: 0,
					topKRetrieval: 10,
					toolExposureEnabled: true,
					autoInjectionEnabled: true,
					perConversationMemoryExtractionDefault: true
				}
			}
		})
	);
	await page.route('**/api/admin/config/personal-tool-servers/defaults', (r) =>
		r.fulfill({
			json: {
				enabled: false,
				blanketApprovalRequired: true,
				maxServersPerUser: 10,
				trustLevelsEnabled: true,
				adminAuditVisible: false,
				complianceVisible: false
			}
		})
	);
	// Federation providers
	await page.route(/\/api\/admin\/federation\/providers(\?|$)/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([])
		})
	);

	// Tool servers
	await page.route(/\/api\/admin\/tool-servers(\?|$)/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([])
		})
	);

	// Context engine telemetry
	await page.route(/\/api\/admin\/context-engine\/telemetry/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({ enabled: false, records: [] })
		})
	);

	// Corpora admin — paginated (used by KnowledgeBase)
	await page.route(/\/api\/corpora\/admin/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify({
				content: [],
				totalPages: 0,
				totalElements: 0,
				number: 0,
				size: 20
			})
		})
	);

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

		await expect(page.getByRole('button', { name: /^LLM Providers/i })).toBeVisible();
	});

	test('expanding LLM Providers shows existing provider', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();

		const section = page.locator('button[aria-expanded]').filter({ hasText: /^LLM Providers/i });
		await ensureExpanded(section);
		const card = page.locator('.provider-card');
		await expect(card).toContainText('OpenAI compatible · api.openai.com', { timeout: 10_000 });
		await expect(card).not.toContainText('https://');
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
		await page.route('**/api/admin/llm-providers/0/test', (route) =>
			route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({ success: true, latencyMs: 120 })
			})
		);

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();

		const section = page.locator('button[aria-expanded]').filter({ hasText: /^LLM Providers/i });
		await ensureExpanded(section);

		await page.locator('.provider-card').getByRole('button', { name: 'More actions' }).click();
		const testBtn = page.getByText('Test connection');
		if (await testBtn.isVisible()) {
			const reqPromise = page.waitForRequest(
				(req) => req.url().includes('/api/admin/llm-providers/0/test'),
				{ timeout: 5_000 }
			);
			await testBtn.click();
			await reqPromise;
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

	test('model editor preserves edit fields and resets them for creation', async ({ page }) => {
		await page.route('**/api/models/model-1', (route) =>
			route.fulfill({ json: { id: 'model-1', ...route.request().postDataJSON() } })
		);
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();
		await ensureExpanded(
			page.locator('button[aria-expanded]').filter({ hasText: /^Model Management/i })
		);
		await page
			.locator('.model-card')
			.filter({ hasText: 'GPT-4o' })
			.getByRole('button', { name: 'Edit', exact: true })
			.click();
		const edit = page.getByRole('dialog', { name: 'Edit model' });
		await expect(edit.locator('#m-ctx')).toHaveValue('128000');
		await edit.locator('#m-name').fill('  Updated model  ');
		const patch = page.waitForRequest(
			(r) => r.method() === 'PATCH' && r.url().endsWith('/api/models/model-1')
		);
		await edit.getByRole('button', { name: 'Save changes' }).click();
		expect((await patch).postDataJSON()).toMatchObject({
			displayName: 'Updated model',
			baseModelId: 'gpt-4o',
			contextWindow: 128000,
			capabilities: 'chat',
			locked: false,
			pinned: false,
			displayOrder: 0
		});
		await expect(edit).toBeHidden();

		await page.route('**/api/models', (route) =>
			route.fulfill({ json: { id: 'model-2', ...route.request().postDataJSON() } })
		);
		await page.getByRole('button', { name: 'Add model' }).click();
		const add = page.getByRole('dialog', { name: 'Add model' });
		await expect(add.locator('#m-ctx')).toHaveValue('');
		await add.locator('#m-name').fill('New');
		await add.locator('#m-base').fill('base');
		await expect(add.getByRole('button', { name: 'Create', exact: true })).toBeDisabled();
		await add.getByLabel('Inherit global limit').check();
		const post = page.waitForRequest(
			(r) => r.method() === 'POST' && r.url().endsWith('/api/models')
		);
		await add.getByRole('button', { name: 'Create', exact: true }).click();
		expect((await post).postDataJSON()).toEqual({
			displayName: 'New',
			baseModelId: 'base',
			promptProfile: 'GENERAL',
			visibility: 'TENANT_WIDE'
		});
		await expect(add).toBeHidden();
	});

	test('delete model shows confirmation dialog', async ({ page }) => {
		await page.route('**/api/models/model-1/delete', (route) =>
			route.fulfill({ status: 200, contentType: 'application/json', body: '{}' })
		);

		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();

		const section = page.locator('button[aria-expanded]').filter({ hasText: /^Model Management/i });
		await ensureExpanded(section);

		await page.locator('.model-card').first().getByRole('button', { name: 'More actions' }).click();
		const deleteBtn = page.getByText('Delete').first();
		if (await deleteBtn.isVisible()) {
			await deleteBtn.click();

			const dialog = page.locator('[role="alertdialog"]');
			if (await dialog.isVisible()) {
				const reqPromise = page.waitForRequest(
					(req) => req.url().includes('/api/models/model-1/delete'),
					{ timeout: 5_000 }
				);
				await dialog.getByRole('button', { name: /delete/i }).click();
				await reqPromise;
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

// ---------------------------------------------------------------------------
// Config-based sections — blank screen regression tests
// ---------------------------------------------------------------------------

/** Navigate to admin settings and expand a section by title. */
async function goToAdminAndExpand(page: import('@playwright/test').Page, title: string) {
	await navigateTo(page, '/settings');
	const adminTab = page.getByRole('tab', { name: /admin/i });
	await expect(adminTab).toBeVisible({ timeout: 10_000 });
	await adminTab.click();
	await expect(page.locator('.admin-notice')).toBeVisible({ timeout: 5_000 });

	const header = page
		.locator('button[aria-expanded]')
		.filter({ hasText: new RegExp(`^${title}`, 'i') });
	await expect(header).toBeVisible();
	const expanded = await header.getAttribute('aria-expanded');
	if (expanded !== 'true') await header.click();
}

test.describe('Admin config sections — expand without blank screen', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
	});

	const configSections = [
		'Background Tasks',
		'System Prompt',
		'Personal Memory',
		'Personal Tool Servers',
		'Web Search',
		'Image Generation',
		'Speech-to-Text'
	];

	for (const title of configSections) {
		test(`"${title}" section expands and renders without crash`, async ({ page }) => {
			await goToAdminAndExpand(page, title);

			// Wait for config component to finish loading
			const spinner = page.locator('.config-panel .loading-state');
			await expect(spinner).not.toBeVisible({ timeout: 8_000 });

			// Settings page must still be visible — not a blank screen
			await expect(page.locator('.settings-page')).toBeVisible();
			await expect(page.locator('.admin-notice')).toBeVisible();
		});
	}

	const otherSections = ['Federation Providers', 'Tool Servers', 'Knowledge Base'];

	for (const title of otherSections) {
		test(`"${title}" section expands without crash`, async ({ page }) => {
			await goToAdminAndExpand(page, title);
			await expect(page.locator('.settings-page')).toBeVisible();
			await expect(page.locator('.admin-notice')).toBeVisible();
		});
	}
});

test.describe('Admin — SystemPromptConfig radio buttons', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
	});

	test('radio buttons render with Append pre-selected by default', async ({ page }) => {
		await goToAdminAndExpand(page, 'System Prompt');
		await expect(page.locator('.config-panel .loading-state')).not.toBeVisible({ timeout: 8_000 });

		const replaceRadio = page.locator('input[type="radio"][value="replace"]');
		const appendRadio = page.locator('input[type="radio"][value="append"]');

		await expect(replaceRadio).toBeVisible();
		await expect(appendRadio).toBeVisible();
		await expect(appendRadio).toBeChecked();
		await expect(replaceRadio).not.toBeChecked();
	});

	test('switching inherited legacy Replace to Append keeps the editor usable', async ({ page }) => {
		await page.route('**/api/admin/config/llm.system-prompt', (route) =>
			route.fulfill({ json: { configKey: 'llm.system-prompt', value: { default: 'Inherited' } } })
		);
		await goToAdminAndExpand(page, 'System Prompt');
		await expect(page.locator('.config-panel .loading-state')).not.toBeVisible({ timeout: 8_000 });

		const appendRadio = page.locator('input[type="radio"][value="append"]');
		await expect(page.locator('input[value="replace"]')).toBeChecked();
		await appendRadio.click();

		// Page must remain intact
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.admin-notice')).toBeVisible();
		await expect(appendRadio).toBeChecked();

		// Save button should be enabled after the change
		const saveBtn = page.getByRole('button', { name: /save changes/i });
		await expect(saveBtn).toBeEnabled();
	});

	test('switching radio buttons back and forth keeps page stable', async ({ page }) => {
		await goToAdminAndExpand(page, 'System Prompt');
		await expect(page.locator('.config-panel .loading-state')).not.toBeVisible({ timeout: 8_000 });

		const replaceRadio = page.locator('input[type="radio"][value="replace"]');
		const appendRadio = page.locator('input[type="radio"][value="append"]');

		await appendRadio.click();
		await expect(appendRadio).toBeChecked();

		await replaceRadio.click();
		await expect(replaceRadio).toBeChecked();

		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.admin-notice')).toBeVisible();
	});

	test('textarea is editable and enables save', async ({ page }) => {
		await goToAdminAndExpand(page, 'System Prompt');
		await expect(page.locator('.config-panel .loading-state')).not.toBeVisible({ timeout: 8_000 });

		const textarea = page.locator('#sp-default-prompt');
		await expect(textarea).toBeVisible();
		await textarea.fill('Test system instructions');
		await expect(textarea).toHaveValue('Test system instructions');

		const saveBtn = page.getByRole('button', { name: /save changes/i });
		await expect(saveBtn).toBeEnabled();
	});
});

test.describe('Admin — config sections checkbox interaction', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
	});

	test('Background Tasks checkboxes are interactive without crash', async ({ page }) => {
		await goToAdminAndExpand(page, 'Background Tasks');
		await expect(page.locator('.config-panel .loading-state')).not.toBeVisible({ timeout: 8_000 });

		const checkboxes = page.locator('.section-body:visible input[type="checkbox"]');
		const count = await checkboxes.count();
		expect(count).toBeGreaterThan(0);

		const first = checkboxes.first();
		const wasChecked = await first.isChecked();
		await first.click();
		if (wasChecked) {
			await expect(first).not.toBeChecked();
		} else {
			await expect(first).toBeChecked();
		}

		await expect(page.locator('.settings-page')).toBeVisible();
	});

	test('a personal server limit change preserves the installation approval policy', async ({
		page
	}) => {
		let saved: unknown;
		await page.route('**/api/admin/config/personal-tool-servers', (r) => {
			if (r.request().method() === 'GET') return r.fulfill({ status: 404, json: {} });
			saved = r.request().postDataJSON().value;
			return r.fulfill({ json: { value: saved } });
		});
		await goToAdminAndExpand(page, 'Personal Tool Servers');
		const limit = page.locator('#pts-max-servers');
		await expect(limit).toHaveValue('10');
		await limit.fill('11');
		await page
			.locator('.config-panel')
			.getByRole('button', { name: 'Save changes', exact: true })
			.click();
		await expect.poll(() => saved).toEqual({ maxServersPerUser: 11 });
	});
	test('reviewing a concurrent change preserves the draft and original revision', async ({
		page
	}) => {
		const revisions: string[] = [];
		const original = '1'.repeat(8) + '-1234-4567-8901-123456789abc';
		await page.route('**/api/admin/config/background-tasks**', (route) => {
			if (route.request().method() === 'PUT') {
				revisions.push(route.request().postDataJSON().expectedVersion);
				return route.fulfill({ status: 409, json: { message: 'Changed elsewhere' } });
			}
			return route.fulfill({
				json: {
					version: revisions.length ? original.replace('1', '2') : original,
					value: { syncTimeoutSeconds: revisions.length ? 51 : 44 }
				}
			});
		});
		await goToAdminAndExpand(page, 'Background Tasks');
		const input = page.locator('#bt-timeout');
		await expect(input).toHaveValue('44');
		await input.fill('49');
		const save = page
			.locator('.config-panel')
			.getByRole('button', { name: 'Save changes', exact: true });
		await save.click();
		await page.getByRole('button', { name: 'Review saved settings' }).click();
		await expect(page.locator('.config-panel pre')).toContainText('51');
		await expect(input).toHaveValue('49');
		await save.click();
		await expect.poll(() => revisions).toEqual([original, original]);
		await expect(input).toHaveValue('49');
	});
	for (const [title, key, selector, field, legacy, initial, latest] of [
		[
			'Background Tasks',
			'background-tasks',
			'#bt-timeout',
			'syncTimeoutSeconds',
			'voiceModePromptOverride',
			'old voice',
			'new voice'
		],
		[
			'Image Generation',
			'image_generation',
			'#ig-call-timeout',
			'callTimeoutSeconds',
			'downloadTimeoutSeconds',
			26,
			79
		],
		[
			'Web Search',
			'web_search',
			'#ws-timeout',
			'timeoutSeconds',
			'selfHostedUrl',
			'https://old.invalid',
			'https://new.invalid'
		]
	] as const) {
		test(title + ' omits inactive fields when saving a reviewed draft', async ({ page }) => {
			let version = 'initial';
			const writes: Record<string, unknown>[] = [];
			await page.route('**/api/admin/config/' + key, (route) => {
				const current = { [field]: 20, [legacy]: version === 'initial' ? initial : latest };
				if (route.request().method() === 'GET')
					return route.fulfill({ json: { version, value: current } });
				const { expectedVersion, value } = route.request().postDataJSON();
				writes.push(value);
				if (expectedVersion !== version)
					return route.fulfill({ status: 409, json: { message: 'Changed elsewhere' } });
				return route.fulfill({ json: { version: 'saved', value: { ...current, ...value } } });
			});
			await goToAdminAndExpand(page, title);
			const input = page.locator(selector);
			await expect(input).toHaveValue('20');
			version = 'concurrent';
			await input.fill('21');
			await page.getByRole('button', { name: 'Save changes', exact: true }).click();
			await expect.poll(() => writes.length).toBe(1);
			await page.getByRole('button', { name: 'Review saved settings' }).click();
			await expect(page.locator('.config-panel pre')).toContainText(String(latest));
			await page.getByRole('button', { name: 'Save draft against reviewed version' }).click();
			await page.getByRole('alertdialog').getByRole('button', { name: 'Replace settings' }).click();
			await expect.poll(() => writes.length).toBe(2);
			for (const write of writes) {
				expect(write[field]).toBe(21);
				expect(write).not.toHaveProperty(legacy);
			}
			await expect(page.getByRole('button', { name: 'Review saved settings' })).toBeHidden();
		});
	}
	test('retains a conflicting second draft and retries only outstanding edits', async ({
		page
	}) => {
		let prompts = 0,
			preferences = 0;
		for (const section of ['llm.system-prompt', 'user-preferences']) {
			await page.route('**/api/admin/config/' + section, (r) => {
				const put = r.request().method() === 'PUT';
				if (put) {
					if (section === 'llm.system-prompt') prompts++;
					else if (++preferences === 1)
						return r.fulfill({ status: 409, json: { message: 'Configuration changed' } });
				}
				return r.fulfill({ json: { value: put ? r.request().postDataJSON().value : {} } });
			});
		}
		await goToAdminAndExpand(page, 'System Prompt');
		await page.locator('#sp-default-prompt').fill('Example draft');
		await page.getByText('Personalization templates', { exact: true }).click();
		const field = page.getByLabel('Concise answers');
		await expect(field).toHaveValue('Use few words.');
		await field.fill('Short answers.');
		const leave = async () => {
			await page.getByRole('tab', { name: 'Display' }).click();
			await page
				.getByRole('dialog', { name: 'Unsaved changes' })
				.getByRole('button', { name: 'Save changes' })
				.click();
		};
		await leave();
		await expect.poll(() => [prompts, preferences]).toEqual([1, 1]);
		await expect(field).toHaveValue('Short answers.');
		await leave();
		await expect.poll(() => [prompts, preferences]).toEqual([1, 2]);
		await expect(field).toBeHidden();
	});
	test('personalization saves only against a deliberately reviewed revision', async ({ page }) => {
		let revision = 'initial';
		const writes: string[] = [];
		await page.route('**/api/admin/config/user-preferences', (r) => {
			if (r.request().method() === 'GET')
				return r.fulfill({
					json: { version: revision, value: { templates: { verbosity: { concise: revision } } } }
				});
			const { expectedVersion, value } = r.request().postDataJSON();
			writes.push(expectedVersion);
			if (expectedVersion !== revision)
				return r.fulfill({ status: 409, json: { message: 'Configuration changed' } });
			return r.fulfill({ json: { version: 'saved', value } });
		});
		await goToAdminAndExpand(page, 'System Prompt');
		await page.getByText('Personalization templates', { exact: true }).click();
		const input = page.getByLabel('Concise answers');
		await expect(input).toHaveValue('initial');
		revision = 'concurrent';
		await input.fill('My draft');
		const save = page.getByRole('button', { name: 'Save personalization' });
		await save.click();
		await expect(page.getByText(/Personalization settings changed elsewhere/)).toBeVisible();
		const review = page.getByRole('button', { name: 'Review saved settings', exact: true });
		const replace = page.getByRole('button', { name: 'Save draft against reviewed version' });
		await review.click();
		await expect(page.locator('pre').filter({ hasText: 'concurrent' })).toBeVisible();
		await save.click();
		await expect.poll(() => writes).toEqual(['initial', 'initial']);
		revision = 'newer';
		await replace.click();
		await page.getByRole('alertdialog').getByRole('button', { name: 'Replace settings' }).click();
		await expect(review).toBeVisible();
		await expect(input).toHaveValue('My draft');
		await review.click();
		await input.fill('My draft with edits');
		await replace.click();
		await page.getByRole('alertdialog').getByRole('button', { name: 'Replace settings' }).click();
		await expect.poll(() => writes).toEqual(['initial', 'initial', 'concurrent', 'newer']);
		await expect(input).toHaveValue('My draft with edits');
		await expect(review).toBeHidden();
	});
	test('template drafts survive navigation, editor expansion and a narrow viewport', async ({
		page
	}) => {
		await page.route('**/api/admin/config/user-preferences', (r) =>
			r.fulfill({ json: { value: {} } })
		);
		await goToAdminAndExpand(page, 'System Prompt');
		await page.getByText('Personalization templates', { exact: true }).click();
		const input = page.getByLabel('Concise answers', { exact: true });
		const draft = 'word'.repeat(500);
		await input.fill(draft);
		await page.getByRole('button', { name: 'Expand editor' }).click();
		await expect(input).toHaveAttribute('rows', '16');
		await page.getByRole('button', { name: 'Formal tone' }).click();
		await page.getByLabel('Formal tone', { exact: true }).fill('Formal draft');
		const jump = page.getByRole('combobox', { name: 'Jump to section' });
		await jump.selectOption('users');
		await expect(page.getByRole('button', { name: /^User Management/ })).toBeFocused();
		await page.setViewportSize({ width: 360, height: 740 });
		await jump.selectOption('system-prompt');
		const picker = page.getByRole('combobox', { name: 'Choose template' });
		await picker.selectOption('verbosity.concise');
		await expect(input).toHaveValue(draft);
		await expect(input).toHaveAttribute('rows', '8');
		expect(await input.evaluate((el) => el.clientWidth)).toBeGreaterThan(220);
		await picker.selectOption('formality.formal');
		await expect(page.getByLabel('Formal tone', { exact: true })).toHaveValue('Formal draft');
	});
	test('personalization displays a default, saves a custom template and restores inheritance', async ({
		page
	}) => {
		let saved: { templates?: { verbosity?: { concise?: string } } } = {};
		await page.route('**/api/admin/config/user-preferences', (r) => {
			if (r.request().method() === 'PUT') saved = r.request().postDataJSON().value;
			return r.fulfill({ json: { value: saved } });
		});
		await goToAdminAndExpand(page, 'System Prompt');
		await page.getByText('Personalization templates', { exact: true }).click();
		const input = page.getByLabel('Concise answers');
		await expect(input).toHaveValue('Use few words.');
		await input.fill('Short answers.');
		const save = page.getByRole('button', { name: 'Save personalization' });
		await save.click();
		await expect.poll(() => saved.templates?.verbosity?.concise).toBe('Short answers.');
		await page.getByRole('button', { name: 'Restore default', exact: true }).click();
		await expect(input).toHaveValue('Use few words.');
		await save.click();
		await expect.poll(() => saved.templates?.verbosity?.concise).toBe('');
	});
	test('Personal Memory checkboxes toggle without crash', async ({ page }) => {
		await goToAdminAndExpand(page, 'Personal Memory');
		await expect(page.locator('.config-panel .loading-state')).not.toBeVisible({ timeout: 8_000 });

		const checkboxes = page.locator('.section-body:visible input[type="checkbox"]');
		const count = await checkboxes.count();
		expect(count).toBeGreaterThan(0);

		await checkboxes.first().click();
		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.admin-notice')).toBeVisible();
	});

	test('search provider changes discard credentials and only a reviewed provider can be tested', async ({
		page
	}) => {
		let checks = 0;
		await page.route('**/api/admin/config/web_search', (route) =>
			route.fulfill({
				json: {
					version: 'saved',
					value: {
						enabled: true,
						provider: 'brave',
						credential: { $secret: 'redacted' },
						toolModeEnabled: false,
						pipelineModeEnabled: true
					}
				}
			})
		);
		await page.route('**/api/admin/web-search/check*', (route) => {
			checks++;
			expect(route.request().method()).toBe('POST');
			expect(new URL(route.request().url()).searchParams.get('version')).toBe('saved');
			return route.fulfill({ json: { success: true, message: 'Search returned a valid result.' } });
		});
		await goToAdminAndExpand(page, 'Web Search');
		await expect(page.getByLabel('Allow model searches')).not.toBeChecked();
		const check = page.getByRole('button', { name: 'Test saved provider' });
		await expect(check).toBeEnabled();
		await expect(page.getByText('Pipeline mode', { exact: true })).toHaveCount(0);
		expect(checks).toBe(0);
		await check.click();
		await expect(page.getByText('Search returned a valid result.')).toBeVisible();
		expect(checks).toBe(1);
		await page.locator('#ws-credential').fill('env:TEST');
		await page.locator('#ws-provider').selectOption('searxng');
		await expect(page.locator('#ws-credential')).toHaveCount(0);
		await expect(check).toBeDisabled();
		await page.locator('#ws-provider').selectOption('tavily');
		await expect(page.locator('#ws-credential')).toHaveValue('');
		expect(checks).toBe(1);
	});

	test('Web Search checkboxes toggle without crash', async ({ page }) => {
		await goToAdminAndExpand(page, 'Web Search');
		await expect(page.locator('.config-panel .loading-state')).not.toBeVisible({ timeout: 8_000 });

		const checkboxes = page.locator('.section-body:visible input[type="checkbox"]');
		const count = await checkboxes.count();
		expect(count).toBeGreaterThan(0);

		await checkboxes.first().click();
		await expect(page.locator('.settings-page')).toBeVisible();
	});

	test('image generation binds the model to an explicit destination before saving', async ({
		page
	}) => {
		await goToAdminAndExpand(page, 'Image Generation');
		await expect(page.locator('#ig-connection')).toHaveValue('');
		await page.locator('#ig-connection').selectOption('0');
		await expect(page.getByText(/Prompt destination/)).toContainText(
			'https://api.openai.com/v1/images/generations'
		);
		await expect(page.locator('#ig-model')).toHaveValue('gpt-image-2.6-flare');
		await page.getByText('Image generation enabled', { exact: true }).click();
		await page.route('**/api/admin/config/image_generation', (route) =>
			route.fulfill({ json: { version: 'saved', value: route.request().postDataJSON().value } })
		);
		const request = page.waitForRequest(
			(r) => r.method() === 'PUT' && r.url().endsWith('/config/image_generation')
		);
		await page
			.locator('.config-panel:has(#ig-provider)')
			.getByRole('button', { name: 'Save changes' })
			.click();
		expect((await request).postDataJSON()).toMatchObject({
			expectedVersion: 'absent',
			value: {
				enabled: true,
				providerConnectionId: '0',
				endpoint: 'https://api.openai.com',
				modelId: 'gpt-image-2.6-flare',
				outputFormat: 'png'
			}
		});
	});

	test('Image Generation checkboxes toggle without crash', async ({ page }) => {
		await goToAdminAndExpand(page, 'Image Generation');
		await expect(page.locator('.config-panel .loading-state')).not.toBeVisible({ timeout: 8_000 });

		const checkboxes = page.locator('.section-body:visible input[type="checkbox"]');
		const count = await checkboxes.count();
		expect(count).toBeGreaterThan(0);

		await checkboxes.first().click();
		await expect(page.locator('.settings-page')).toBeVisible();
	});
});

test.describe('Admin — section collapse/expand stability', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
	});

	test('collapsing and re-expanding System Prompt keeps form intact', async ({ page }) => {
		await goToAdminAndExpand(page, 'System Prompt');
		await expect(page.locator('.config-panel .loading-state')).not.toBeVisible({ timeout: 8_000 });

		const textarea = page.locator('#sp-default-prompt');
		await expect(textarea).toBeVisible();

		// Collapse
		const header = page.locator('button[aria-expanded]').filter({ hasText: /^System Prompt/i });
		await header.click();
		await expect(textarea).not.toBeVisible();

		// Re-expand
		await header.click();
		await expect(page.locator('#sp-default-prompt')).toBeVisible({ timeout: 8_000 });
		await expect(page.locator('.settings-page')).toBeVisible();
	});

	test('expanding multiple config sections simultaneously', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();
		await expect(page.locator('.admin-notice')).toBeVisible({ timeout: 5_000 });

		// Expand three config-based sections
		for (const title of ['System Prompt', 'Background Tasks', 'Web Search']) {
			const header = page
				.locator('button[aria-expanded]')
				.filter({ hasText: new RegExp(`^${title}`, 'i') });
			const expanded = await header.getAttribute('aria-expanded');
			if (expanded !== 'true') await header.click();
		}

		// All should have section bodies visible
		const bodies = page.locator('.section-body');
		const count = await bodies.count();
		// At least 3 (models default + our 3)
		expect(count).toBeGreaterThanOrEqual(3);

		await expect(page.locator('.settings-page')).toBeVisible();
		await expect(page.locator('.admin-notice')).toBeVisible();
	});
});

test.describe('Admin — tab switching stability', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
	});

	test('switching away from admin and back preserves page', async ({ page }) => {
		await navigateTo(page, '/settings');
		const adminTab = page.getByRole('tab', { name: /admin/i });
		await expect(adminTab).toBeVisible({ timeout: 10_000 });
		await adminTab.click();
		await expect(page.locator('.admin-notice')).toBeVisible({ timeout: 5_000 });

		// Switch to Profile
		await page.getByRole('tab', { name: /profile/i }).click();
		await expect(page.locator('.admin-notice')).not.toBeVisible();

		// Switch back
		await adminTab.click();
		await expect(page.locator('.admin-notice')).toBeVisible({ timeout: 5_000 });
		await expect(page.locator('.settings-page')).toBeVisible();
	});

	test('switching from admin to each tab does not cause blank screen', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();
		await expect(page.locator('.admin-notice')).toBeVisible({ timeout: 5_000 });

		for (const tabName of [
			'Profile',
			'Chat',
			'Display',
			'Accessibility',
			'Account',
			'Shortcuts',
			'Notifications',
			'Tools',
			'API Keys'
		]) {
			const tab = page.getByRole('tab', { name: new RegExp(tabName, 'i') });
			await tab.click();
			await expect(page.locator('.settings-page')).toBeVisible();
		}
	});

	test('tenant administrators cannot access context telemetry', async ({ page }) => {
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();
		await expect(page.locator('.admin-section > button.section-header[aria-expanded]')).toHaveCount(
			16
		);
		await expect(page.getByText('Context Engine', { exact: true })).toHaveCount(0);
	});
});
test.describe('System administration', () => {
	test('all 17 admin section headers have aria-expanded attribute', async ({ page }) => {
		await mockAuthenticatedApi(page, false, 'SYSTEM_ADMIN');
		await mockAdminEndpoints(page);
		await navigateTo(page, '/settings');
		await page.getByRole('tab', { name: /admin/i }).click();
		await expect(page.locator('.admin-notice')).toBeVisible({ timeout: 5_000 });

		const headers = page.locator('.admin-section > button.section-header[aria-expanded]');
		await expect(headers).toHaveCount(17);
		await expect(headers.filter({ hasText: 'Public sharing' })).toHaveCount(1);
		const telemetry = headers.filter({ hasText: 'Context Engine' });
		await ensureExpanded(telemetry);
		await expect(telemetry).toHaveAttribute('aria-expanded', 'true');
		await expect(page.locator('.settings-page')).toBeVisible();
	});
});

test('model forms stay keyboard accessible without sideways scrolling', async ({ page }) => {
	await mockAuthenticatedApi(page);
	await mockAdminEndpoints(page);
	await goToAdminAndExpand(page, 'Model Management');
	const launch = page.getByRole('button', { name: 'Add model', exact: true });
	const dialog = page.getByRole('dialog', { name: 'Add model' });
	for (const [width, height] of [
		[1920, 1080],
		[1366, 768],
		[390, 844],
		[1280, 720],
		[768, 1024],
		[360, 800]
	]) {
		await page.setViewportSize({ width, height });
		await launch.click();
		const name = dialog.locator('#m-name');
		await expect(name).toBeFocused();
		await name.fill('Long model name '.repeat(7));
		await page.keyboard.press('Tab');
		await expect(dialog.locator('#m-base')).toBeFocused();
		await dialog.locator('#m-base').fill('model-v1');
		const card = dialog.locator('.form-card');
		expect(await card.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
		const last = dialog.locator('.form-row-pair input').last();
		await last.focus();
		await expect(last).toBeInViewport();
		await dialog.locator('.form-actions').scrollIntoViewIfNeeded();
		await expect(dialog.getByRole('button', { name: 'Create', exact: true })).toBeInViewport({
			ratio: 1
		});
		await expect(dialog.getByRole('button', { name: 'Cancel' })).toBeInViewport({ ratio: 1 });
		await page.keyboard.press('Escape');
		const decision = page.getByRole('dialog', { name: 'Unsaved changes' });
		await expect(decision).toBeVisible();
		await decision.getByRole('button', { name: 'Discard changes' }).click();
		await expect(dialog).toHaveCount(0);
		await expect(launch).toBeFocused();
	}
	await page
		.locator('.model-card')
		.filter({ hasText: 'GPT-4o' })
		.getByRole('button', { name: 'Edit', exact: true })
		.click();
	const edit = page.getByRole('dialog', { name: 'Edit model' });
	await edit.getByRole('button', { name: 'Save changes' }).scrollIntoViewIfNeeded();
	await expect(edit.getByRole('button', { name: 'Save changes' })).toBeInViewport({ ratio: 1 });
	await edit.getByRole('button', { name: 'Cancel' }).click();
	await expect(edit).toHaveCount(0);
});

test.describe('Related admin catalogs', () => {
	test.beforeEach(async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
	});

	test('the model form follows provider edits without reopening the section', async ({ page }) => {
		let reads = 0;
		const provider = {
			connectionIndex: 7,
			providerType: 'LOCAL',
			baseUrl: 'http://localhost:11434',
			authStrategy: 'NONE',
			enabled: true
		};
		await page.route('**/api/admin/llm-providers', (route) => {
			if (route.request().method() === 'POST')
				return route.fulfill({ status: 201, json: provider });
			reads++;
			return route.fulfill({ json: [] });
		});
		await page.route('**/api/admin/llm-providers/7', (route) =>
			route.fulfill({ json: { ...provider, enabled: route.request().postDataJSON().enabled } })
		);
		await goToAdminAndExpand(page, 'LLM Providers');
		await page.getByRole('button', { name: 'Add provider' }).click();
		await page.locator('#p-type').selectOption('GOOGLE');
		await expect(page.locator('#p-auth')).toHaveValue('CUSTOM_HEADER');
		await page.locator('#p-type').selectOption('LOCAL');
		await expect(page.locator('#p-auth')).toHaveValue('NONE');
		await page.locator('#p-url').fill(provider.baseUrl);
		await page.getByRole('dialog').getByRole('button', { name: 'Create' }).click();
		await expect(page.locator('.provider-card')).toContainText('Local · localhost:11434');
		for (const enabled of [true, false, true]) {
			await page.getByRole('button', { name: 'Add model' }).click();
			await expect(page.locator('#m-provider')).toBeVisible();
			const toggle = page.getByRole('button', { name: 'Provider', exact: true });
			await toggle.click();
			await expect(page.locator('#m-provider')).toBeHidden();
			await toggle.click();
			await expect(page.locator('#m-provider option[value="7"]')).toHaveCount(enabled ? 1 : 0);
			await page.getByRole('dialog').getByText('Cancel').click();
			await page.locator('.provider-card input[type=checkbox]').click();
			await expect(page.locator('.provider-card')).toContainText(enabled ? 'Disabled' : 'Enabled');
		}
		expect(reads).toBe(1);
	});

	test('task model selections distinguish registrations and can return to chat routing', async ({
		page
	}) => {
		const models = ['a', 'b'].map((id) => ({
			id,
			displayName: 'Registration ' + id,
			baseModelId: 'shared',
			visibility: 'TENANT_WIDE',
			capabilities: 'TEXT_INPUT',
			origin: 'MANUAL'
		}));
		await page.route(/\/api\/models(\?|$)/, (route) => route.fulfill({ json: models }));
		let value = {
			localTaskModel: 'shared',
			externalTaskModel: '',
			voiceModePromptOverride: '  legacy voice  '
		};
		await page.route('**/api/admin/config/background-tasks**', (route) => {
			if (route.request().method() === 'PUT') {
				const patch = route.request().postDataJSON().value;
				expect(patch).not.toHaveProperty('voiceModePromptOverride');
				value = { ...value, ...patch };
			}
			return route.fulfill({ json: { value } });
		});
		await goToAdminAndExpand(page, 'Background Tasks');
		const local = page.locator('#bt-local-model');
		await expect(local).toHaveValue('shared');
		await expect(page.locator('#bt-voice-prompt')).toHaveCount(0);
		const save = page
			.locator('.config-panel')
			.filter({ has: local })
			.getByText('Save changes', { exact: true });
		for (const id of ['b', '']) {
			await local.selectOption(id);
			await save.click();
			await expect.poll(() => value.localTaskModel).toBe(id);
			expect(value.voiceModePromptOverride).toBe('  legacy voice  ');
			// The mock receives the PUT before the form applies its response.
			await expect(
				page
					.locator('.config-panel')
					.filter({ has: local })
					.getByRole('button', { name: 'Reset to defaults' })
			).toBeEnabled();
			await expect(local).toHaveValue(id);
		}
	});

	test('renaming a model updates both open task selectors', async ({ page }) => {
		const model = {
			id: 'm',
			baseModelId: 'base',
			displayName: 'Old',
			visibility: 'TENANT_WIDE',
			capabilities: 'TEXT_INPUT',
			origin: 'MANUAL'
		};
		await page.route(/\/api\/models(\?|$)/, (route) => route.fulfill({ json: [model] }));
		await page.route('**/api/models/m', (route) => {
			model.displayName = 'New name';
			return route.fulfill({ json: model });
		});
		await goToAdminAndExpand(page, 'Background Tasks');
		await expect(page.locator('#bt-local-model')).toContainText('Old');
		await page.locator('.model-card').getByRole('button', { name: 'Edit', exact: true }).click();
		await page.locator('#m-name').fill('New name');
		await page.getByRole('dialog').getByText('Save changes').click();
		await expect(page.locator('.model-card')).toContainText('New name');
		for (const id of ['local', 'external'])
			await expect(page.locator('#bt-' + id + '-model')).toContainText('New name');
	});

	test('permission targets follow group creation and deletion', async ({ page }) => {
		let reads = 0;
		await page.route('**/api/groups', (route) => {
			if (route.request().method() === 'POST')
				return route.fulfill({
					json: { id: 'field', name: 'Field', memberCount: 0, createdAt: '2026-01-01' }
				});
			reads++;
			return route.fulfill({ json: [] });
		});
		await page.route('**/api/groups/field', (route) => route.fulfill({ status: 204 }));
		await goToAdminAndExpand(page, 'Permission Management');
		await page.getByText('Group', { exact: true }).click();
		await expect(page.getByText('No groups available.')).toBeVisible();
		await page.getByRole('button', { name: /^Group Management/ }).click();
		await page.getByRole('button', { name: 'Create group' }).click();
		await page.getByPlaceholder('Group name').fill('Field');
		await page.getByRole('dialog').getByRole('button', { name: 'Create' }).click();
		await expect(page.locator('#perm-group-select')).toContainText('Field');
		await page.locator('#perm-group-select').selectOption('field');
		const target = page.locator('#perm-group-select');
		await expect(target).toHaveValue('field');
		let release!: () => void;
		const held = new Promise<void>((resolve) => {
			release = resolve;
		});
		await page.route('**/api/permissions/grants?*', async (route) => {
			await held;
			await route.fulfill({ json: [] });
		});
		const started = page.waitForRequest('**/api/permissions/grants?*');
		await page.getByRole('button', { name: 'Load', exact: true }).click();
		await started;
		await page
			.getByRole('row')
			.filter({ hasText: 'Field' })
			.getByRole('button', { name: 'More actions' })
			.click();
		await page.getByRole('row').filter({ hasText: 'Field' }).getByText('Delete').click();
		await page.getByRole('alertdialog').getByRole('button', { name: 'Delete' }).click();
		await expect(target).toHaveCount(0);
		await expect(page.getByText('No groups available.')).toBeVisible();
		const done = page.waitForResponse('**/api/permissions/grants?*');
		release();
		await (await done).finished();
		await expect(page.getByRole('button', { name: 'Load', exact: true })).toBeDisabled();
		await expect(page.getByText('No permission grants for this group.')).toHaveCount(0);
		expect(reads).toBe(1);
	});

	test('editing the URL clears the previous connection result', async ({ page }) => {
		await page.route('**/api/admin/llm-providers/0/test', (route) =>
			route.fulfill({
				json: {
					success: true,
					statusCode: 200,
					responseTimeMs: 13,
					reason: 'OK',
					reachability: 'VERIFIED',
					protocol: 'VERIFIED',
					authentication: 'VERIFIED',
					permission: 'VERIFIED',
					model: 'NOT_APPLICABLE',
					generation: 'UNKNOWN'
				}
			})
		);
		await page.route('**/api/admin/llm-providers/0', (route) =>
			route.fulfill({ json: { ...route.request().postDataJSON(), connectionIndex: 0 } })
		);
		await goToAdminAndExpand(page, 'LLM Providers');
		await page.locator('.provider-card').getByRole('button', { name: 'More actions' }).click();
		await page.getByText('Test connection').click();
		await expect(page.getByText('Metadata verified. Generation was not tested.')).toBeVisible();
		await page.locator('.provider-card').getByRole('button', { name: 'Edit', exact: true }).click();
		await page.locator('#p-url').fill('https://example.org');
		await page.getByRole('dialog').getByText('Save changes').click();
		await expect(page.locator('.provider-url')).toHaveText('OpenAI compatible · example.org');
		await expect(page.locator('.inline-panel')).toHaveCount(0);
	});
	test('failed saves preserve the draft and cancel discards only the draft', async ({ page }) => {
		await page.route('**/api/models/model-1', (route) =>
			route.fulfill({ status: 409, json: { message: 'Name already in use' } })
		);
		await goToAdminAndExpand(page, 'Background Tasks');
		const card = page.locator('.model-card');
		await card.getByRole('button', { name: 'Edit', exact: true }).click();
		await page.locator('#m-name').fill('Conflicting name');
		await page.getByRole('dialog').getByText('Save changes').click();
		await expect(page.getByText('Name already in use', { exact: false }).first()).toBeVisible();
		await expect(page.locator('#m-name')).toHaveValue('Conflicting name');
		await page.getByRole('dialog').getByText('Cancel').click();
		await page.getByRole('button', { name: 'Discard changes' }).click();
		await expect(card).toContainText('GPT-4o');
		await expect(page.locator('#bt-local-model')).not.toContainText('Conflicting name');
		await card.getByRole('button', { name: 'Edit', exact: true }).click();
		await expect(page.locator('#m-name')).toHaveValue('GPT-4o');
		await expect(page.locator('#m-provider')).toHaveValue('0');
	});
	test('late probe success cannot confirm the replacement URL', async ({ page }) => {
		let release!: () => void;
		const held = new Promise<void>((resolve) => {
			release = resolve;
		});
		await page.route('**/api/admin/llm-providers/0/test', async (route) => {
			await held;
			await route.fulfill({ json: { success: true, statusCode: 200, responseTimeMs: 1 } });
		});
		await page.route('**/api/admin/llm-providers/0', (route) =>
			route.fulfill({ json: { ...route.request().postDataJSON(), connectionIndex: 0 } })
		);
		await goToAdminAndExpand(page, 'LLM Providers');
		const started = page.waitForRequest('**/api/admin/llm-providers/0/test');
		await page.locator('.provider-card').getByRole('button', { name: 'More actions' }).click();
		await page.getByText('Test connection').click();
		await started;
		await page.locator('.provider-card').getByRole('button', { name: 'Edit', exact: true }).click();
		await page.locator('#p-url').fill('https://changed.example.org');
		await page.getByRole('dialog').getByText('Save changes').click();
		await expect(page.locator('.provider-url')).toHaveText(
			'OpenAI compatible · changed.example.org'
		);
		const done = page.waitForResponse('**/api/admin/llm-providers/0/test');
		release();
		await (await done).finished();
		await page.evaluate(
			() =>
				new Promise<void>((resolve) =>
					requestAnimationFrame(() => requestAnimationFrame(() => resolve()))
				)
		);
		await expect(page.locator('.inline-panel')).toHaveCount(0);
	});
	test('provider failures are retryable and distinct from an empty list', async ({ page }) => {
		let reads = 0;
		await page.route('**/api/admin/llm-providers', (route) =>
			++reads === 1
				? route.fulfill({ status: 400, json: { message: 'Provider list unavailable' } })
				: route.fulfill({ json: [] })
		);
		await goToAdminAndExpand(page, 'Background Tasks');
		await page.getByRole('button', { name: 'Add model' }).click();
		await expect(page.locator('#m-provider')).toBeVisible();
		const dialog = page.getByRole('dialog');
		await expect(dialog.locator('#m-provider')).toBeDisabled();
		await dialog.getByRole('button', { name: /Retry/ }).click();
		await expect(dialog.locator('#m-provider')).toBeEnabled();
		await expect(dialog.locator('#m-provider option')).toHaveCount(1);
		expect(reads).toBe(2);
	});
	test('a model created during the initial user read survives its delayed empty response', async ({
		page
	}) => {
		let release!: () => void;
		const held = new Promise<void>((resolve) => {
			release = resolve;
		});
		let reads = 0;
		const saved = {
			id: 'confirmed',
			displayName: 'Canonical',
			baseModelId: 'base',
			visibility: 'TENANT_WIDE',
			origin: 'MANUAL'
		};
		await page.route('**/api/models?requireRoute=true', async (route) => {
			if (++reads === 1) {
				await held;
				await route.fulfill({ json: [] });
			} else await route.fulfill({ json: [saved] });
		});
		await page.route('**/api/models?includeDeleted=true', (route) => route.fulfill({ json: [] }));
		await page.route('**/api/models', (route) => route.fulfill({ status: 201, json: saved }));
		await goToAdminAndExpand(page, 'Background Tasks');
		await expect.poll(() => reads).toBe(1);
		await page.getByRole('button', { name: 'Add model' }).click();
		await page.locator('#m-name').fill('Draft');
		await page.locator('#m-base').fill('base');
		await page.getByLabel('Inherit global limit').check();
		await page.getByRole('dialog').getByText('Create', { exact: true }).click();
		await expect(page.locator('.model-card')).toContainText('Canonical');
		release();
		await expect(page.locator('#bt-local-model')).toContainText('Canonical');
		expect(reads).toBe(2);
	});
	test('deleted models on a later page remain recoverable after a name conflict', async ({
		page
	}) => {
		const deleted = {
			id: 'last',
			displayName: 'Recoverable',
			baseModelId: 'base',
			visibility: 'TENANT_WIDE',
			origin: 'MANUAL',
			deleted: true
		};
		let attempts = 0;
		let pages = 0;
		await page.route(/\/api\/models\?includeDeleted=true/, (route) => {
			pages++;
			if (new URL(route.request().url()).searchParams.get('after') === 'first')
				return route.fulfill({ json: [deleted] });
			return route.fulfill({
				json: [{ ...deleted, id: 'first', displayName: 'Archived' }],
				headers: { 'X-Has-More': 'true', 'X-Next-Cursor': 'first' }
			});
		});
		await page.route('**/api/models/last/restore', (route) =>
			++attempts === 1
				? route.fulfill({ status: 409, json: { message: 'Name conflict' } })
				: route.fulfill({ json: { ...deleted, deleted: false } })
		);
		await page.route('**/api/models?requireRoute=true', (route) =>
			route.fulfill({ json: attempts === 2 ? [{ ...deleted, deleted: false }] : [] })
		);
		await goToAdminAndExpand(page, 'Background Tasks');
		await page.locator('.models-section .filter-toggle input').check();
		const card = page.locator('.model-card').filter({ hasText: 'Recoverable' });
		await card.getByText('Restore').click();
		await expect(page.getByText(/Name conflict/).first()).toBeVisible();
		await expect(page.locator('#bt-local-model')).not.toContainText('Recoverable');
		await card.getByText('Restore').click();
		await expect(page.locator('#bt-local-model')).toContainText('Recoverable');
		await expect(card.getByText('Restore')).toHaveCount(0);
		expect(pages).toBe(2);
	});
});

for (const saml of [false, true]) {
	test(`federation form follows SAML access (${saml})`, async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
		await page.route('**/api/admin/federation/providers', (route) =>
			route.fulfill({ json: [], headers: { 'X-Saml-Enabled': String(saml) } })
		);
		await goToAdminAndExpand(page, 'Federation Providers');
		const section = page.locator('.admin-section').filter({ hasText: 'Federation Providers' });
		await section.getByRole('button', { name: 'Add provider' }).click();
		const protocol = page.locator('#fed-protocol');
		await expect(protocol).toHaveValue('OIDC');
		await expect(protocol.locator('option[value=SAML]')).toHaveCount(saml ? 1 : 0);
		if (saml) {
			await protocol.selectOption('SAML');
			await expect(page.locator('#fed-idp-entity')).toBeVisible();
		}
	});
}

for (const allowed of [true, false]) {
	test('organization default follows effective model permission ' + allowed, async ({ page }) => {
		await mockAuthenticatedApi(page);
		await mockAdminEndpoints(page);
		await page.route('**/api/permissions/effective/me', (r) =>
			r.fulfill({ json: { userId: 'e2e-user', permissions: allowed ? ['WRITE_MODELS'] : [] } })
		);
		await page.route(/\/api\/models(\?|$)/, (r) =>
			r.fulfill({
				json: [
					{
						id: 'alpha',
						displayName: 'Alpha',
						baseModelId: 'model',
						visibility: 'TENANT_WIDE',
						capabilities: 'TEXT_INPUT',
						defaultModel: false
					}
				]
			})
		);
		const checked = page.waitForResponse('**/api/permissions/effective/me');
		await goToAdminAndExpand(page, 'Model Management');
		await checked;
		await expect(page.locator('.model-card')).toContainText('Alpha');
		await page.locator('.model-card').first().getByRole('button', { name: 'More actions' }).click();
		await expect(page.getByRole('button', { name: 'Set default', exact: true })).toHaveCount(
			allowed ? 1 : 0
		);
	});
}
test('editing a federation provider preserves its inactive role attribute', async ({ page }) => {
	await mockAuthenticatedApi(page);
	await mockAdminEndpoints(page);
	const provider = {
		id: 'one',
		providerName: 'Office',
		enabled: false,
		protocol: 'OIDC',
		roleAttribute: 'legacy_role',
		jitProvisioning: false
	};
	await page.route('**/api/admin/federation/providers', (r) => r.fulfill({ json: [provider] }));
	await page.route('**/api/admin/federation/providers/one', (r) => {
		expect(r.request().postDataJSON()).not.toHaveProperty('roleAttribute');
		Object.assign(provider, r.request().postDataJSON());
		return r.fulfill({ json: provider });
	});
	await goToAdminAndExpand(page, 'Federation Providers');
	await page.locator('.provider-card').getByRole('button', { name: 'Edit', exact: true }).click();
	await expect(page.locator('#fed-role-attr')).toBeDisabled();
	await page.locator('#fed-name').fill('Office renamed');
	await page.getByRole('dialog').getByRole('button', { name: 'Save changes' }).click();
	await expect(page.locator('.provider-card')).toContainText('Office renamed');
	expect(provider.roleAttribute).toBe('legacy_role');
});

test('tenant sharing policy validates whole hours and submits the loaded revision', async ({
	page
}) => {
	await mockAuthenticatedApi(page, false, 'ADMIN');
	await mockAdminEndpoints(page);
	const policy = { shareEnabled: true, operatorEnabled: true, revision: 9, defaultHours: 168 };
	await page.route('**/api/admin/sharing', (route) => {
		if (route.request().method() === 'GET') return route.fulfill({ json: policy });
		expect(route.request().method()).toBe('PUT');
		expect(route.request().postDataJSON()).toEqual({
			shareEnabled: false,
			defaultHours: 48,
			revision: 9
		});
		return route.fulfill({
			json: { ...policy, revision: 10, defaultHours: 48, shareEnabled: false }
		});
	});
	await goToAdminAndExpand(page, 'Public sharing');
	const hours = page.getByLabel('Default lifetime (hours)');
	await expect(hours).toHaveValue('168');
	const save = page.getByRole('button', { name: 'Save sharing settings' });
	for (const invalid of ['0', '-1', '0.5', '8761']) {
		await hours.fill(invalid);
		await expect(save).toBeDisabled();
	}
	await hours.fill('48');
	await page.getByLabel('Allow public links').uncheck();
	await save.click();
	await page.getByRole('alertdialog').getByRole('button', { name: 'Disable sharing' }).click();
	await expect(page.getByText('Sharing settings saved.')).toBeVisible();
});

test('narrow group rows use the available width and keep long descriptions readable', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	await mockAdminEndpoints(page);
	const description = 'Long description '.repeat(80) + 'Final line';
	await page.route('**/api/groups', (r) =>
		r.fulfill({
			json: [
				{
					id: 'one',
					name: 'Engineering'.repeat(6),
					description,
					memberCount: 1,
					createdAt: '2026-01-01'
				}
			]
		})
	);
	await goToAdminAndExpand(page, 'Group Management');
	const table = page.locator('.group-table');
	const name = table.locator('.name-cell');
	await expect(name).toBeVisible();
	for (const width of [320, 390, 768]) {
		await page.setViewportSize({ width, height: 720 });
		expect(await name.evaluate((el) => el.clientWidth)).toBeGreaterThan(120);
		expect(await table.evaluate((el) => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1);
	}
	await table.getByRole('button', { name: 'Show more' }).click();
	await expect(table).toContainText('Final line');
	await table.getByRole('button', { name: 'Show less' }).click();
	await expect(table).not.toContainText('Final line');
});
test('instructions and keyboard actions stay with the selected user across reversed responses', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	await mockAdminEndpoints(page);
	const users = ['a', 'b'].map((id) => ({
		id,
		email: id + '@example.test',
		displayName: id.repeat(95),
		role: 'USER',
		enabled: true,
		createdAt: new Date().toISOString()
	}));
	await page.route(/\/api\/admin\/users\?/, (r) =>
		r.fulfill({ json: { content: users, totalElements: 2, totalPages: 1, number: 0 } })
	);
	let release!: () => void;
	const gate = new Promise<void>((resolve) => (release = resolve));
	await page.route('**/custom-instructions', async (r) => {
		const userId = r.request().url().split('/').at(-2);
		if (userId === 'a') await gate;
		await r.fulfill({ json: { userId, customInstructions: 'Instructions for ' + userId } });
	});
	await goToAdminAndExpand(page, 'User Management');
	const rows = page.locator('.user-table tr').filter({ hasText: '@example.test' });
	const actions = rows.first().getByRole('button', { name: 'More actions' });
	for (const width of [320, 360, 390, 768, 1024, 1280, 1440, 1920]) {
		await page.setViewportSize({ width, height: 720 });
		await expect(actions).toBeVisible();
		expect(
			await page.evaluate(() => document.documentElement.scrollHeight - innerHeight)
		).toBeLessThanOrEqual(1);
		expect(
			await rows
				.first()
				.evaluate(
					(el) => el.getBoundingClientRect().top - el.closest('table')!.getBoundingClientRect().top
				)
		).toBeLessThan(54);
		expect(
			await page.locator('.user-table-wrapper').evaluate((el) => el.scrollWidth - el.clientWidth)
		).toBeLessThanOrEqual(1);
	}
	await expect(page.getByRole('columnheader', { name: 'Last active' })).toBeVisible();
	await actions.focus();
	await expect(rows.first().getByRole('tooltip')).toHaveText('More actions');
	await actions.press('Enter');
	const menu = rows.first().getByRole('group', { name: 'More actions' });
	await expect(menu).toBeVisible();
	expect(
		await menu.evaluate((e) => {
			const r = e.getBoundingClientRect();
			return (
				r.left >= 0 &&
				r.right <= innerWidth &&
				r.bottom <= innerHeight &&
				r.top >= 0 &&
				e.contains(document.elementFromPoint(r.left + 5, r.top + 5))
			);
		})
	).toBe(true);
	await page.keyboard.press('End');
	await expect(menu.getByText('Disable')).toBeFocused();
	await page.keyboard.press('Escape');
	await expect(actions).toBeFocused();
	const first = page.waitForRequest('**/a/custom-instructions');
	await actions.press('Space');
	await rows.first().getByText('Instructions', { exact: true }).click();
	await first;
	await rows.last().getByRole('button', { name: 'More actions' }).click();
	await rows.last().getByText('Instructions', { exact: true }).click();
	await expect(page.locator('.instructions-text')).toHaveText('Instructions for b');
	const late = page.waitForResponse('**/a/custom-instructions');
	release();
	await (await late).finished();
	await expect(page.locator('.instructions-text')).toHaveText('Instructions for b');
});

test('collection search keeps the latest result after a slow response', async ({ page }) => {
	await mockAuthenticatedApi(page);
	await mockAdminEndpoints(page);
	let release!: () => void;
	const gate = new Promise<void>((resolve) => (release = resolve));
	await page.route('**/api/corpora/admin*', async (r) => {
		const name = new URL(r.request().url()).searchParams.get('search');
		if (name === 'old') await gate;
		await r.fulfill({
			json: {
				content: name
					? [
							{
								id: name,
								name,
								enabled: true,
								fileCount: 0,
								totalSizeBytes: 0,
								updatedAt: new Date().toISOString()
							}
						]
					: [],
				totalPages: 1,
				number: 0
			}
		});
	});
	await goToAdminAndExpand(page, 'Knowledge Base');
	const field = page.getByPlaceholder('Search collections...');
	const slow = page.waitForRequest(/corpora.*search=old/);
	await field.fill('old');
	await slow;
	await field.fill('new');
	await expect(page.locator('.kb-card-name')).toHaveText('new');
	const late = page.waitForResponse(/corpora.*search=old/);
	release();
	await (await late).finished();
	await expect(page.locator('.kb-card-name')).toHaveText('new');
	for (const width of [320, 360, 390]) {
		await page.setViewportSize({ width, height: 720 });
		const overflow = await page
			.locator('.kb-card,.kb-card-body,.kb-card-header,.kb-card-meta,.kb-card-actions')
			.evaluateAll((nodes) =>
				nodes.filter((el) => el.scrollWidth > el.clientWidth + 1).map((el) => el.className)
			);
		expect(overflow).toEqual([]);
	}
});

test('sharing conflicts preserve input and apply only the latest reviewed revision', async ({
	page
}) => {
	await mockAuthenticatedApi(page, false, 'ADMIN');
	await mockAdminEndpoints(page);
	let revision = 4;
	const submitted: number[] = [];
	await page.route('**/api/admin/sharing', (route) => {
		const policy = {
			shareEnabled: true,
			operatorEnabled: true,
			revision,
			defaultHours: revision * 10
		};
		if (route.request().method() === 'GET') return route.fulfill({ json: policy });
		const draft = route.request().postDataJSON();
		submitted.push(draft.revision);
		if (submitted.length < 3) {
			revision++;
			return route.fulfill({ status: 409, json: { message: 'Sharing settings changed.' } });
		}
		return route.fulfill({ json: { ...policy, ...draft, revision: revision + 1 } });
	});
	await goToAdminAndExpand(page, 'Public sharing');
	const hours = page.getByLabel('Default lifetime (hours)');
	await hours.fill('72');
	await page.getByRole('button', { name: 'Save sharing settings' }).click();
	for (const current of [50, 60]) {
		await expect(
			page.getByText('Server settings · Sharing on · ' + current + ' hours')
		).toBeVisible();
		await expect(hours).toHaveValue('72');
		await page.getByRole('button', { name: 'Review changes' }).click();
		const dialog = page.getByRole('alertdialog');
		await expect(dialog).toContainText(current + ' hours');
		await dialog.getByRole('button', { name: 'Apply changes' }).click();
	}
	await expect(page.getByText('Sharing settings saved.')).toBeVisible();
	expect(submitted).toEqual([4, 5, 6]);
});
