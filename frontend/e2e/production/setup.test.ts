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
import { plan, sql } from './provider.js';

test('first administrator configures a streaming model in one document', async ({ page }) => {
	const button = (name: string) => page.getByRole('button', { name, exact: true });
	const settings = async () => {
		await button('Settings').click();
		await page.getByRole('tab', { name: 'Admin' }).click();
	};
	await page.goto('/setup');
	await page.getByPlaceholder('Your name').fill('Catalog admin');
	await page.getByPlaceholder('admin@example.com').fill('catalog@nyravio.test');
	await page.getByPlaceholder('At least 8 characters').fill(process.env.TEST_PASSWORD!);
	await page.getByPlaceholder('Re-enter your password').fill(process.env.TEST_PASSWORD!);
	await button('Create Account').click();
	const token = page.getByPlaceholder('Paste NYRAVIO_SETUP_TOKEN value');
	const start = button('Get started');
	await expect(token.or(start)).toBeVisible({ timeout: 15000 });
	if (await token.isVisible()) {
		await token.fill(process.env.NYRAVIO_SETUP_TOKEN!);
		await button('Create Account').click();
	}
	await expect(start).toBeVisible({ timeout: 15000 });
	const original = await page.evaluateHandle(() => document);
	const wizard = page.getByRole('dialog');
	await start.click();
	for (const title of ['Connect an AI provider', 'Choose your theme', 'Key concepts']) {
		await expect(wizard).toHaveAccessibleName(title);
		await wizard.getByRole('button', { name: 'Skip', exact: true }).click();
	}
	await expect(wizard.getByRole('button', { name: 'Connect provider' })).toBeVisible();
	await expect(wizard.getByRole('textbox')).toHaveCount(0);
	await expect(wizard.getByRole('button', { name: 'Send message' })).toHaveCount(0);
	await button('Connect provider').click();
	await expect(page.getByText('No models configured yet.', { exact: true })).toBeVisible();
	await expect(page.getByText('No LLM providers configured yet.', { exact: true })).toBeVisible();
	const providers = page.getByRole('button', { name: /^LLM Providers/ });
	await expect(providers).toHaveAttribute('aria-expanded', 'true');
	await expect
		.poll(() =>
			providers.evaluate((el) => {
				const box = el.getBoundingClientRect();
				return el.contains(
					document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2)
				);
			})
		)
		.toBe(true);
	await button('Add provider').click();
	await page.locator('#p-type').selectOption('LOCAL');
	await page.locator('#p-url').fill('http://provider:11434');
	await page.locator('#p-auth').selectOption('NONE');
	await button('Create').click();
	await expect(page.locator('.provider-card')).toContainText('Local · provider:11434');
	await button('Add model').click();
	await page.locator('#m-name').fill('Browser model');
	await page.locator('#m-base').fill('test-model');
	for (const name of ['Text input', 'Text output', 'Streaming']) await button(name).click();
	await expect(page.locator('#m-provider')).toBeVisible();
	const select = page.locator('#m-provider');
	await expect(select.locator('option[value="0"]')).toHaveText('Local · provider:11434');
	await select.selectOption('0');
	await page.getByLabel('Inherit global limit').check();
	await button('Create').click();
	await page.locator('.model-card').getByRole('button', { name: 'More actions' }).click();
	await button('Set default').click();
	await expect(page.locator('.model-card')).toContainText('Default');
	await button('Back to chat').click();
	await button('Select model').click();
	const options = page.locator('#model-picker-options');
	await options.getByText('Browser model', { exact: true }).click();
	const reply = await plan({ first: 'Streaming', text: ' confirmed', hold: 'stream' });
	await page.getByLabel('Message input', { exact: true }).fill(reply.id);
	await button('Send message').click();
	await expect(page.locator('.chat-message').filter({ hasText: 'Streaming' })).toBeVisible({
		timeout: 15000
	});
	await expect(button('Stop generating')).toBeVisible();
	const attribution = page.getByLabel('Response model', { exact: true });
	await expect(attribution).toHaveText('Browser model');
	expect((await reply.calls()).map((c) => c.model)).toEqual(['test-model']);
	await reply.release();
	await expect(button('Stop generating')).toBeHidden({ timeout: 15000 });
	await expect(
		page.locator('.chat-message').filter({ hasText: 'Streaming confirmed' })
	).toBeVisible();
	await expect(attribution).toHaveText('Browser model');
	expect(
		sql(
			`select m.content from chat_messages m join registered_models r on m.model_id=r.id where m.role='ASSISTANT' and r.display_name='Browser model'`
		)
	).toBe('Streaming confirmed');
	await settings();
	await page.getByRole('button', { name: /^Background Tasks/ }).click();
	await expect(page.locator('#bt-local-model')).toContainText('Browser model');
	await page.locator('.model-card').getByRole('button', { name: 'Edit', exact: true }).click();
	await page.locator('#m-name').fill('Renamed model');
	await page.getByRole('dialog').getByText('Save changes').click();
	await expect(page.locator('.model-card')).toContainText('Renamed model');
	await expect(page.locator('#bt-local-model')).toContainText('Renamed model');
	await expect(page.locator('#bt-external-model')).toContainText('Renamed model');
	await button('Back to chat').click();
	await button('New chat').click();
	await button('Select model').click();
	await expect(options.getByText('Renamed model', { exact: true })).toBeVisible();
	await expect(options).not.toContainText('Browser model');
	expect(await original.evaluate((doc) => doc === document)).toBe(true);
});
