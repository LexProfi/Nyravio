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
import { expect, test as base, type Page } from '@playwright/test';
import type { ArtifactType } from '../../src/lib/artifact/types.js';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { sql, marker, plan, planAt, type Call } from './provider.js';

function account() {
	const email = marker() + '@nyravio.test';
	// No self-registration. Seed an ordinary tenant member with the setup user's password hash.
	expect(
		sql(`insert into users(id,tenant_id,email,display_name,password_hash,role,enabled)
 select gen_random_uuid()::text,tenant_id,'${email}','Member',password_hash,'USER',true
 from users where email='admin@nyravio.test'`)
	).toBe('INSERT 0 1');
	return email;
}

function button(page: Page, name: string) {
	return page.getByRole('button', { name, exact: true });
}

function input(page: Page) {
	return page.getByLabel('Message input', { exact: true });
}

async function login(page: Page, email: string, first = true) {
	await page.goto('/login');
	await page.getByLabel(/email/i).fill(email);
	await page.locator('#password').fill(process.env.TEST_PASSWORD!);
	const response = page.waitForResponse(
		(r) => r.url().endsWith('/api/auth/login') && r.request().method() === 'POST'
	);
	await button(page, 'Sign in').click();
	expect((await response).status(), 'Member login').toBe(200);
	if (first) {
		await page.getByText('Get started', { exact: true }).waitFor({ timeout: 15000 });
		await page.keyboard.press('Escape');
	}
	await expect(input(page)).toBeEditable();
	await expect(page.getByRole('button', { name: /web search|search the web/i })).toHaveCount(0);
}

async function send(page: Page, prompt: string) {
	await input(page).fill(prompt);
	await button(page, 'Send message').click();
}

function message(page: Page, text: string) {
	return page.locator('.chat-message').filter({ hasText: text });
}

async function answered(page: Page, text: string) {
	await expect(message(page, text)).toBeVisible({ timeout: 15000 });
	await expect(message(page, text).getByLabel('Response model', { exact: true })).toHaveText(
		'Browser model'
	);
	await expect(button(page, 'Stop generating')).toBeHidden();
	await expect(page).toHaveURL(/\/chat\/[^/]+$/);
	return page.url();
}

// Docker may reassign the published port on restart, including across worker retries.
function applicationOrigin() {
	return (
		'http://' +
		execFileSync('docker', ['port', process.env.E2E_APP!, '8080/tcp'], { encoding: 'utf8' }).trim()
	);
}

const test = base.extend<{ email: string }>({
	baseURL: async ({ baseURL }, use) => use(process.env.E2E_APP ? applicationOrigin() : baseURL),
	email: [
		async ({ page }, use) => {
			const email = account();
			await login(page, email);
			await use(email);
		},
		{ auto: true }
	]
});

for (const hold of ['before', 'stream'] as const) {
	const phase = hold === 'before' ? 'before headers' : 'during streaming';
	test(
		'Stop disconnects a silent provider ' + phase + ' and allows another turn',
		async ({ page, email }) => {
			const reply = await plan(
				{ hold, first: 'Initial fragment', text: 'Late fragment' },
				{ text: 'Second answer' }
			);
			await send(page, reply.id + ' interrupt');
			await expect
				.poll(async () => (await reply.calls())[0]?.state, { timeout: 15000 })
				.toBe('open');
			await expect(
				page.locator('.conv-title').filter({ hasText: reply.id + ' interrupt' })
			).toHaveCount(1);
			if (hold === 'stream') {
				await expect(message(page, 'Initial fragment')).toBeInViewport();
				await expect(page.locator('.message-content p.streaming-cursor')).toHaveCount(1);
				await expect(page.locator('.streaming-wait')).toHaveCount(0);
			} else {
				await expect(message(page, 'Initial fragment')).toHaveCount(0);
				await expect(page.locator('.streaming-wait')).toHaveCount(1);
				await expect(page.locator('.streaming-cursor')).toHaveCount(0);
			}
			const ack = page.waitForResponse(/\/turns\/[^/]+\/cancel/);
			await button(page, 'Stop generating').click();
			expect((await ack).status()).toBe(204);
			await expect.poll(async () => (await reply.calls())[0].state).toBe('disconnected');
			await expect(message(page, 'Initial fragment')).toHaveCount(0);
			await send(page, reply.id + ' continue');
			if (hold === 'stream') {
				const decision = page.getByRole('alertdialog');
				await expect(decision.getByRole('button', { name: 'Keep partial' })).toBeVisible();
				expect(await reply.calls()).toHaveLength(1);
				await decision.getByRole('button', { name: 'Discard' }).click();
			}
			await answered(page, 'Second answer');
			await page.reload();
			await answered(page, 'Second answer');
			await expect(message(page, 'Late fragment')).toHaveCount(0);
			await expect(
				page.locator('.conv-title').filter({ hasText: reply.id + ' interrupt' })
			).toHaveCount(1);
			await expect(page.locator('.streaming-cursor, .streaming-wait')).toHaveCount(0);
			expect((await reply.calls()).map((call) => call.state)).toEqual(['disconnected', 'finished']);
			expect(
				sql(
					`select status from chat_turn_requests r join users u on u.id=r.owner_id
 where u.email='${email}' order by r.created_at`
				)
			).toBe('FAILED\nCOMPLETED');
			expect(
				sql(
					`select m.content from chat_messages m join chat_threads t on t.id=m.thread_id join users u on u.id=t.owner_id where u.email='${email}' and m.role='ASSISTANT'`
				)
			).toBe('Second answer');
		}
	);
}

function systemText(call: Call) {
	return call.messages
		.filter((m) => m.role === 'system')
		.map((m) => m.content)
		.join('\n');
}

function history(call: Call) {
	return call.messages.filter((m) => m.role !== 'system').map((m) => [m.role, m.content]);
}

async function fresh(page: Page) {
	await button(page, 'New chat').click();
	await expect(page).toHaveURL('/');
	await expect(input(page)).toHaveValue('');
}

async function turn(page: Page, prompt: string, text: string) {
	await send(page, prompt);
	return answered(page, text);
}

async function persisted(page: Page, ...texts: string[]) {
	await page.reload();
	await expect(page.locator('.chat-message .message-content')).toHaveText(texts, {
		timeout: 10000
	});
}

test('streaming, reload and continuation preserve exactly one ordered history', async ({
	page
}) => {
	await fresh(page);
	const reply = await plan(
		{ first: 'Early words', text: ' final words', hold: 'stream' },
		{ text: 'Followup answer' }
	);
	const prompt = reply.id + ' first question';
	const next = reply.id + ' second question';
	await input(page).fill(prompt);
	await expect(page.locator('.conv-title')).toHaveCount(0);
	await expect(page).toHaveURL('/');
	await button(page, 'Send message').click();
	await expect(page.locator('.conv-title')).toHaveCount(1);
	await expect(message(page, 'Early words')).toBeInViewport({ timeout: 15000 });
	await expect(button(page, 'Stop generating')).toBeVisible();
	await expect(message(page, 'final words')).toHaveCount(0);
	await expect(message(page, 'Early words').getByLabel('Response model')).toHaveText(
		'Browser model'
	);
	await reply.release();
	const text = 'Early words final words';
	const url = await answered(page, text);
	await persisted(page, prompt, text);
	expect(await turn(page, next, 'Followup answer')).toBe(url);
	const calls = await reply.calls();
	expect(calls).toHaveLength(2);
	expect(history(calls[1])).toEqual([
		['user', prompt],
		['assistant', text],
		['user', next]
	]);
	await persisted(page, prompt, text, next, 'Followup answer');
	await expect(page.getByLabel('Response model', { exact: true })).toHaveText([
		'Browser model',
		'Browser model'
	]);
	expect(calls.map((call) => call.model)).toEqual(['test-model', 'test-model']);
});

test('New chat starts a separate history and leaves the previous one intact', async ({ page }) => {
	const a = await plan({ text: 'First answer' });
	const b = await plan({ text: 'Independent answer' });
	const first = await turn(page, a.id, 'First answer');
	await fresh(page);
	expect(await turn(page, b.id, 'Independent answer')).not.toBe(first);
	expect(history((await b.calls())[0])).toEqual([['user', b.id]]);
	await persisted(page, b.id, 'Independent answer');
	await page.goto(first);
	await answered(page, 'First answer');
	await expect(message(page, b.id)).toHaveCount(0);
});

for (const failure of [429, 503, 'disconnect'] as const) {
	test(
		'Retry recovers from ' + failure + ' without duplicating the prompt',
		async ({ page, email }) => {
			const reply = await plan(
				failure === 'disconnect'
					? { first: 'Broken', hold: 'stream', disconnect: true, text: '' }
					: { status: failure, text: '' },
				{ text: 'Recovered answer' }
			);
			await send(page, reply.id);
			if (failure === 'disconnect') {
				await expect(message(page, 'Broken')).toBeVisible();
				await reply.release();
			}
			await expect(page.locator('.streaming-error .error-message')).toHaveText(/\S/);
			await expect(button(page, 'Retry')).toBeVisible();
			await button(page, 'Retry').click();
			if (failure === 'disconnect') {
				const decision = page.getByRole('alertdialog');
				await expect(decision).toBeVisible();
				expect(await reply.calls()).toHaveLength(1);
				await decision.getByRole('button', { name: 'Discard' }).click();
			}
			await answered(page, 'Recovered answer');
			await persisted(page, reply.id, 'Recovered answer');
			const calls = await reply.calls();
			expect(calls).toHaveLength(2);
			expect(history(calls[1])).toEqual([['user', reply.id]]);
			expect(
				sql(
					`select count(distinct t.id),count(m.id) filter(where m.role='USER') from chat_threads t join users u on t.owner_id=u.id left join chat_messages m on m.thread_id=t.id where u.email='${email}'`
				)
			).toBe('1|1');
			expect(
				sql(
					`select count(*) from chat_turn_requests r join users u on u.id=r.owner_id where u.email='${email}' and status='IN_PROGRESS'`
				)
			).toBe('0');
		}
	);
}

test('edited and regenerated answers continue the selected branch after reload', async ({
	page
}) => {
	const reply = await plan(
		...['Original answer', 'Edited answer', 'Alternative answer', 'Continuation'].map((text) => ({
			text
		}))
	);
	const edited = reply.id + ' revised';
	await turn(page, reply.id, 'Original answer');
	await message(page, reply.id).hover();
	await button(page, 'Edit message').click();
	await expect(input(page)).toHaveValue(reply.id);
	await turn(page, edited, 'Edited answer');
	await message(page, 'Edited answer').hover();
	await button(page, 'Regenerate response').click();
	await answered(page, 'Alternative answer');
	await message(page, 'Alternative answer').hover();
	await page
		.locator('.chat-message.assistant')
		.getByRole('button', { name: 'Previous response' })
		.click();
	await answered(page, 'Edited answer');
	await expect(message(page, 'Alternative answer')).toHaveCount(0);
	const next = reply.id + ' more';
	await turn(page, next, 'Continuation');
	expect(history((await reply.calls())[3])).toEqual([
		['user', edited],
		['assistant', 'Edited answer'],
		['user', next]
	]);
	await persisted(page, edited, 'Edited answer', next, 'Continuation');
});

test('search opens the exact matching message above a long answer', async ({ page }) => {
	const text = Array.from({ length: 45 }, (_, i) => 'Paragraph ' + i).join('\n\n');
	const reply = await plan({ text });
	const prompt = 'Find the unique reference in this conversation ' + reply.id;
	const url = await turn(page, prompt, 'Paragraph 44');
	await expect(page.getByText('Paragraph 44', { exact: true })).toBeInViewport();
	await expect(message(page, prompt)).not.toBeInViewport();
	const id = sql(`select id from chat_messages where content='${prompt}'`);
	expect(id).toMatch(/^[\w-]+$/);
	await fresh(page);
	await input(page).fill('Unrelated draft');
	await button(page, 'Search conversations').click();
	await page.locator('.search-input').fill(reply.id);
	const hit = page.locator('.search-result-item');
	await expect(hit).toContainText(reply.id);
	await hit.click();
	await expect(page).toHaveURL(url);
	const target = page.locator(`[data-search-hit="${id}"]`);
	await expect(target).toContainText(prompt);
	await expect(target).toBeInViewport({ ratio: 0.9 });
	await expect(input(page)).toHaveValue('');
});

async function actions(page: Page, name: string) {
	const trigger = page.getByRole('button', { name: /Thread actions for/ });
	await trigger.locator('..').hover();
	await trigger.click();
	await page.getByRole('menu').getByText(name, { exact: true }).click();
}

test('deleting the active thread immediately allows a new first message', async ({ page }) => {
	const old = await plan({ text: 'Old answer' });
	const next = await plan({ text: 'Fresh answer' });
	const url = await turn(page, old.id, 'Old answer');
	await input(page).fill('Discard');
	await actions(page, 'Delete');
	await page
		.getByRole('alertdialog')
		.getByRole('button', { name: /delete/i })
		.click();
	await expect(page).toHaveURL('/');
	await expect(input(page)).toHaveValue('');
	expect(await turn(page, next.id, 'Fresh answer')).not.toBe(url);
	await persisted(page, next.id, 'Fresh answer');
	await expect(page.getByRole('button', { name: /Thread actions for/ })).toHaveCount(1);
});

test('public share exposes the conversation only until revocation', async ({ page, browser }) => {
	const reply = await plan({ text: 'Public answer' }, { text: 'Private followup' });
	await turn(page, reply.id, 'Public answer');
	await actions(page, 'Share');
	await page.getByText('Review publication').click();
	await expect(page.getByText('Added · User', { exact: true })).toBeVisible();
	await expect(page.getByText('Added · Assistant', { exact: true })).toBeVisible();
	await expect(page.getByRole('region', { name: 'Proposed public content' })).toContainText(
		'Public answer'
	);
	await page.getByRole('button', { name: 'Cancel', exact: true }).click();
	await expect(page.getByLabel('Share URL')).toHaveCount(0);
	await page.getByText('Review publication').click();
	await page.getByRole('button', { name: 'Confirm publication' }).click();
	const link = page.getByLabel('Share URL');
	await expect(link).toHaveValue(/\/shared\/.+/);
	const guest = await browser.newPage();
	try {
		await guest.goto(await link.inputValue());
		await expect(guest.getByText(reply.id, { exact: true }).last()).toBeVisible();
		await expect(guest.getByText('Public answer', { exact: true })).toBeVisible();
		const previous = await link.inputValue();
		await page.getByRole('button', { name: 'Done', exact: true }).click();
		await turn(page, reply.id + ' later question', 'Private followup');
		await actions(page, 'Share');
		await expect(link).toBeVisible();
		expect((await link.inputValue()) === previous).toBe(true);
		expect(new URL(previous).pathname).toBe('/shared/view');
		const renewal = page.waitForResponse((response) => response.url().includes('action=RENEW'));
		await page.getByRole('button', { name: 'Extend link' }).click();
		expect((await renewal).ok()).toBe(true);
		expect((await link.inputValue()) === previous).toBe(true);
		const replacement = page.waitForResponse((response) =>
			response.url().includes('action=REISSUE')
		);
		await page.getByRole('button', { name: 'Replace link' }).click();
		expect((await replacement).ok()).toBe(true);
		await expect.poll(async () => (await link.inputValue()) !== previous).toBe(true);
		await guest.reload();
		await expect(guest.getByText(/share link has been revoked/)).toBeVisible();
		await guest.goto(await link.inputValue());
		await expect(guest.getByText('Public answer', { exact: true })).toBeVisible();
		await expect(guest.getByText('Private followup')).toHaveCount(0);
		await expect(guest.getByText(/later question/)).toHaveCount(0);
		const updated = page.waitForResponse((r) => r.url().includes('action=UPDATE'));
		await page.getByRole('button', { name: 'Update snapshot' }).click();
		await expect(
			page.getByRole('dialog').getByText('Private followup', { exact: true })
		).toBeVisible();
		await page.getByRole('button', { name: 'Cancel', exact: true }).click();
		await guest.reload();
		await expect(guest.getByText('Public answer', { exact: true })).toBeVisible();
		await expect(guest.getByText('Private followup')).toHaveCount(0);
		await page.getByRole('button', { name: 'Update snapshot' }).click();
		await page.getByRole('button', { name: 'Confirm update' }).click();
		expect((await updated).ok()).toBe(true);
		await guest.reload();
		await expect(guest.getByText('Private followup', { exact: true })).toBeVisible();
		await page.getByText('Revoke link').click();
		await expect(page.getByText(/Link revoked/)).toBeVisible();
		await guest.reload();
		await expect(guest.getByText(/share link has been revoked/)).toBeVisible();
		await expect(guest.getByText('Public answer')).toHaveCount(0);
	} finally {
		await guest.close();
	}
});

async function project(page: Page, name: string) {
	await page.locator('.switcher-trigger').click();
	await button(page, 'New project').click();
	await page.getByPlaceholder('My project').fill(name);
	await button(page, 'Create').click();
	await expect(page.getByText('New conversation', { exact: true })).toBeVisible();
	await expect(page).toHaveURL(/\/projects\/[\w-]+$/);
	return page.url();
}

async function compose(page: Page, name: string) {
	await project(page, name);
	await page.getByText('New conversation', { exact: true }).click();
	await expect(page.locator('.switcher-trigger')).toContainText(name);
	await expect(input(page)).toHaveValue('');
}

async function attach(page: Page, name: string) {
	await page
		.locator('input[type=file]')
		.first()
		.setInputFiles({ name, mimeType: 'text/plain', buffer: Buffer.from('Document for ' + name) });
	await expect(page.getByRole('main').getByText(name, { exact: true })).toBeVisible();
	await expect(button(page, 'Remove ' + name)).toBeVisible();
}

test('personal and project drafts, uploads and saved messages stay scoped', async ({
	page,
	email
}) => {
	const reply = await plan(
		{ text: 'Personal answer' },
		{ text: 'North answer' },
		{ text: 'Southbound' },
		{ text: 'North followup' }
	);
	const personal = await turn(page, reply.id + ' personal', 'Personal answer');
	await input(page).fill('Personal draft');
	await compose(page, 'North Bay');
	await attach(page, 'north.txt');
	const north = await turn(page, reply.id + ' north', 'North answer');
	await compose(page, 'South Bay');
	const south = await turn(page, reply.id + ' south', 'Southbound');
	await input(page).fill('South draft');
	await page.goto(north);
	await expect(page.locator('.switcher-trigger')).toContainText('North Bay');
	await expect(input(page)).toHaveValue('');
	await attach(page, 'pending.txt');
	await input(page).fill(reply.id + ' north draft');
	await button(page, 'Search conversations').click();
	await page.locator('.search-input').fill('Southbound');
	await page.locator('.search-result-item').click();
	await expect(page).toHaveURL(south);
	await expect(page.locator('.switcher-trigger')).toContainText('South Bay');
	await expect(input(page)).toHaveValue('South draft');
	await expect(page.getByRole('main').getByText(/pending.txt|north.txt/)).toHaveCount(0);
	await page.goBack();
	await expect(page).toHaveURL(north);
	await expect(input(page)).toHaveValue(reply.id + ' north draft');
	await expect(page.getByRole('main').getByText('pending.txt')).toHaveCount(0);
	await button(page, 'Send message').click();
	expect(await answered(page, 'North followup')).toBe(north);
	await page.goto(personal);
	await expect(input(page)).toHaveValue('Personal draft');
	await page.reload();
	await expect(input(page)).toHaveValue('Personal draft');
	expect(
		sql(`select coalesce(p.name,'personal'),m.content,coalesce(f.original_filename,'')
 from chat_threads t join users u on u.id=t.owner_id join chat_messages m on t.id=m.thread_id
 left join projects p on p.id=t.project_id left join message_attachments a on a.message_id=m.id
 left join file_uploads f on f.id=a.file_id
 where u.email='${email}' and m.role='USER' order by m.created_at`)
	).toBe(
		`personal|${reply.id} personal|
North Bay|${reply.id} north|north.txt
South Bay|${reply.id} south|
North Bay|${reply.id} north draft|`
	);

	await fresh(page);
	const fileOnly = await plan({ text: 'File received' });
	const filename = fileOnly.id + '.txt';
	await expect(button(page, 'Send message')).toBeDisabled();
	await attach(page, filename);
	await button(page, 'Send message').click();
	await answered(page, 'File received');
	expect(
		(await fileOnly.calls())[0].messages.some((m) =>
			m.content?.includes('Document for ' + filename)
		)
	).toBe(true);
	await page.reload();
	await answered(page, 'File received');
	await expect(page.locator('.conv-title').filter({ hasText: '[Attached files]' })).toHaveCount(1);
	await expect(page.getByRole('main').getByText(filename, { exact: true })).toBeVisible();
});

test('archiving a project keeps its page readable and prevents new chats there', async ({
	page,
	email
}) => {
	const url = await project(page, 'Archived Bay');
	await page.getByRole('tab', { name: 'Settings' }).click();
	await button(page, 'Archive').click();
	await expect(page).toHaveURL('/');
	await expect(page.locator('.switcher-trigger')).toContainText('Nyravio');
	await page.goto(url);
	await expect(page.getByText('This project is archived.')).toBeVisible();
	await expect(page.getByText('New conversation', { exact: true })).toHaveCount(0);
	await fresh(page);
	const reply = await plan({ text: 'Personal response' });
	await turn(page, reply.id, 'Personal response');
	await persisted(page, reply.id, 'Personal response');
	expect(
		sql(
			`select project_id is null from chat_threads t join users u on t.owner_id=u.id where u.email='${email}'`
		)
	).toBe('t');
});

async function logout(page: Page) {
	await button(page, 'Sign out').click();
	await expect(page).toHaveURL(/\/login/);
}

test('switching users in the same profile isolates chats, project, draft and files', async ({
	page,
	email
}) => {
	const other = account();
	const a = await plan({ text: 'Private answer' });
	const b = await plan({ text: 'Other answer' });
	await compose(page, 'Private Bay');
	const url = await turn(page, a.id, 'Private answer');
	await attach(page, 'private.txt');
	await input(page).fill('Secret draft');
	await logout(page);
	await login(page, other);
	await expect(page.locator('.switcher-trigger')).toContainText('Nyravio');
	await expect(input(page)).toHaveValue('');
	await expect(page.getByRole('button', { name: /Thread actions for/ })).toHaveCount(0);
	await expect(page.getByText('private.txt')).toHaveCount(0);
	await page.goto(url);
	await expect(page).toHaveURL('/');
	await expect(message(page, a.id)).toHaveCount(0);
	await attach(page, 'other.txt');
	const second = await turn(page, b.id, 'Other answer');
	await input(page).fill('Other draft');
	await logout(page);
	await login(page, email, false);
	await expect(page.locator('.switcher-trigger')).toContainText('Nyravio');
	await expect(page.getByText('other.txt')).toHaveCount(0);
	await expect(input(page)).toHaveValue('');
	await page.goto(second);
	await expect(page).toHaveURL('/');
	await expect(message(page, b.id)).toHaveCount(0);
	await page.goto(url);
	await answered(page, 'Private answer');
	await expect(page.locator('.switcher-trigger')).toContainText('Private Bay');
	await expect(input(page)).toHaveValue('');
	await expect(page.getByText(/private.txt|other.txt/)).toHaveCount(0);
	expect(
		sql(
			`select count(distinct tenant_id),count(*) from users where email in ('${email}','${other}')`
		)
	).toBe('1|2');
});

function artifact(name: string) {
	return `<antArtifact identifier="example" type="code" language="javascript" title="${name}">const label = "${name}";</antArtifact>`;
}

async function openArtifact(page: Page, name: string) {
	await page.locator('.artifact-ref-card').filter({ hasText: name }).click();
	await canvas(page, name);
}

async function canvas(page: Page, name: string) {
	await expect(page.locator('.canvas-content')).toContainText(`const label = "${name}";`);
	await button(page, 'Close canvas').click();
}

async function expectArtifactOnly(page: Page) {
	const row = page
		.locator('.chat-message.assistant')
		.filter({ has: page.locator('.artifact-ref-card') });
	await expect(row).toHaveCount(1);
	await expect(row.locator('.message-content')).toHaveCount(0);
	await expect(row.getByLabel('Edit response')).toHaveCount(0);
	await expect(row.getByLabel('Copy message')).toHaveCount(0);
	await expect(row.locator('.message-actions')).toBeVisible();
}

test('equal model identifiers yield independent stored artifacts', async ({ page, email }) => {
	const urls: string[] = [];
	const names = ['Harbor', 'Forest'];
	for (const name of names) {
		const text = name === 'Harbor' ? '```xml\n' + artifact(name) + '\n```' : artifact(name);
		const reply = await plan({ text });
		await send(page, reply.id);
		await canvas(page, name);
		await expectArtifactOnly(page);
		urls.push(page.url());
		await fresh(page);
	}
	expect(urls[0]).not.toBe(urls[1]);
	for (const [i, url] of urls.entries()) {
		await page.goto(url);
		await expect(page.locator('.artifact-ref-card')).toHaveCount(1);
		await page.reload();
		await expect(page.locator('.artifact-ref-card')).toHaveCount(1);
		await expectArtifactOnly(page);
		await openArtifact(page, names[i]);
	}
	expect(
		sql(`select count(distinct a.artifact_id),count(distinct a.thread_id),count(*) from artifacts a
 join chat_threads t on t.id=a.thread_id join users u on u.id=t.owner_id
 where u.email='${email}' and a.model_identifier='example'`)
	).toBe('2|2|2');
});

test('an artifact-only turn survives reload in the next provider context', async ({ page }) => {
	const reply = await plan({ text: artifact('Bay') }, { text: 'Continued from artifact' });
	await send(page, reply.id);
	await canvas(page, 'Bay');
	const initial = (await reply.calls())[0];
	expect(systemText(initial)).toContain('antArtifact');
	const formats: Record<ArtifactType, true> = {
		code: true,
		document: true,
		diagram: true,
		vector_graphic: true,
		data_table: true,
		formatted_document: true,
		interactive_component: true,
		chart: true,
		image: true,
		spreadsheet: true,
		rich_document: true
	};
	for (const type of Object.keys(formats)) {
		expect(systemText(initial)).toContain(`type="${type}"`);
	}
	expect(systemText(initial)).not.toContain('read_skill');
	expect(initial.tools).not.toContain('read_skill');
	await expect(page.getByLabel('Response model', { exact: true })).toHaveText('Browser model');
	await page.reload();
	await expect(page.getByLabel('Response model', { exact: true })).toHaveText('Browser model');
	await openArtifact(page, 'Bay');
	const next = reply.id + ' continue';
	await turn(page, next, 'Continued from artifact');
	expect(history((await reply.calls())[1])).toEqual([
		['user', reply.id],
		['assistant', expect.stringContaining('const label = "Bay";')],
		['user', next]
	]);
	await page.reload();
	await answered(page, 'Continued from artifact');
	await openArtifact(page, 'Bay');

	// Compare both capability modes in separate chats under the same member session.
	await test.step('load two skills and persist only the resulting artifact', async () => {
		await fresh(page);
		await verifySkillActivation(page);
	});
});

// Member sessions stay isolated. Reuse the worker's administrative session
// so fast runs do not spend another login from the shared IP's rate limit.
let adminSession: Awaited<ReturnType<typeof loginAdministrator>> | undefined;

async function administration() {
	return (adminSession ??= await loginAdministrator(applicationOrigin()));
}

async function loginAdministrator(origin: string) {
	const headers: Record<string, string> = {
		'Content-Type': 'application/json',
		'X-Requested-With': 'Nyravio'
	};
	async function call(path: string, method = 'GET', body?: unknown) {
		const response = await fetch(origin + '/api/' + path, {
			method,
			headers,
			body: JSON.stringify(body),
			signal: AbortSignal.timeout(20000)
		});
		expect(response.ok, path + ' returned ' + response.status).toBe(true);
		return response;
	}
	const login = await (
		await call('auth/login', 'POST', {
			email: 'admin@nyravio.test',
			password: process.env.TEST_PASSWORD
		})
	).json();
	headers.Authorization = 'Bearer ' + login.accessToken;
	headers['X-CSRF-Token'] = login.csrfToken;
	return call;
}

function registration(displayName: string, baseModelId: string, connection: number) {
	return {
		displayName,
		baseModelId,
		providerConnectionId: String(connection),
		visibility: 'TENANT_WIDE',
		capabilities: 'TEXT_INPUT,TEXT_OUTPUT,STREAMING'
	};
}

async function verifySkillActivation(page: Page) {
	const api = await administration();
	const definition = registration('Skill model', 'test-model', 0);
	const model = await (
		await api('models', 'POST', {
			...definition,
			capabilities: definition.capabilities + ',FUNCTION_CALLING'
		})
	).json();
	try {
		const reply = await plan(
			{ text: '', skill: 'artifact-authoring' },
			{ text: '', skill: 'code-authoring' },
			{ text: artifact('Harbor') }
		);
		const preference = 'Prefer compact tables for comparisons.';
		await page.goto('/memory');
		await button(page, 'Add fact').first().click();
		await page.locator('#fact-content').fill(preference);
		await page.getByRole('checkbox', { name: 'Always apply as a preference' }).check();
		await page.locator('.form-actions button[type=submit]').click();
		await expect(page.locator('.memory-card').filter({ hasText: preference })).toHaveCount(1);
		await button(page, 'Back to conversations').click();
		await fresh(page);
		await page.reload();
		await button(page, 'Select model').click();
		await page.locator('#model-picker-options').getByText('Skill model', { exact: true }).click();
		await send(page, reply.id);
		await canvas(page, 'Harbor');
		const calls = await reply.calls();
		expect(calls).toHaveLength(3);
		for (const call of calls) {
			const data = call.messages.filter((m) => m.content?.includes(preference));
			expect(data.map((m) => m.role)).toEqual(['user']);
			expect(data[0].content).toContain('persistent preference');
			expect(systemText(call)).not.toContain(preference);
		}
		expect(calls[0].tools).toContain('read_skill');
		expect(calls[0].tools).not.toContain('search_conversations');
		expect(systemText(calls[0])).toContain('code-authoring');
		expect(systemText(calls[0])).not.toContain('type="code"');
		expect(systemText(calls[2]).match(/type="code"/g)).toHaveLength(1);
		expect(calls[2].messages.filter((m) => m.role === 'tool')).toHaveLength(2);
		await page.reload();
		await openArtifact(page, 'Harbor');
		await expect(page.locator('.chat-message')).toHaveCount(2);
	} finally {
		await api('models/' + model.id + '/delete', 'POST');
	}
}

test('registered task model generates the persisted title and live suggestions', async ({
	page,
	email
}) => {
	const api = await administration();
	const model = await (
		await api('models', 'POST', registration('Task model', 'task-model', 0))
	).json();
	const settings = async (enabled: boolean) =>
		api('admin/config/background-tasks', 'PUT', {
			expectedVersion: (await (await api('admin/config/background-tasks')).json()).version,
			value: {
				autoTitlingEnabled: enabled,
				followUpSuggestionsEnabled: enabled,
				localTaskModel: enabled ? model.id : ''
			}
		});
	try {
		await settings(true);
		const reply = await plan(
			{ text: 'Main answer' },
			{ text: '{"title":"Provider title"}' },
			{ text: '{"questions":["Which detail next?"]}' }
		);
		await send(page, reply.id);
		await answered(page, 'Main answer');
		await expect(page.getByText('Which detail next?', { exact: true })).toBeVisible({
			timeout: 20000
		});
		await expect(page.getByText('Provider title', { exact: true }).first()).toBeVisible();
		for (const task of (await reply.calls()).slice(1)) {
			expect(systemText(task)).not.toMatch(/antArtifact|read_skill/);
			expect(task.tools).toEqual([]);
		}
		expect((await reply.calls()).map((c) => c.model)).toEqual([
			'test-model',
			'task-model',
			'task-model'
		]);
		expect(
			sql(
				`select t.title,m.content from chat_threads t join chat_messages m on m.thread_id=t.id join users u on u.id=t.owner_id where u.email='${email}' and m.role='ASSISTANT'`
			)
		).toBe('Provider title|Main answer');
	} finally {
		await settings(false);
		await api('models/' + model.id + '/delete', 'POST');
	}
});

base(
	'provider removal cannot redirect a registration across application restarts',
	async ({ page }) => {
		base.setTimeout(300000);
		let api = await administration();
		const secondary = process.env.E2E_ALTERNATE!;
		const create = async (host: string) =>
			(
				await (
					await api('admin/llm-providers', 'POST', {
						providerType: 'LOCAL',
						baseUrl: 'http://' + host + ':11434',
						authStrategy: 'NONE',
						enabled: true
					})
				).json()
			).connectionIndex as number;
		const a = await create('provider');
		const parameterOverrides = JSON.stringify({ legacy_metadata_sentinel: true });
		const model = await (
			await api('models', 'POST', {
				...registration('Bound model', 'test-model', a),
				parameterOverrides
			})
		).json();
		expect(model.parameterOverrides).toBe(parameterOverrides);
		const sibling = await (
			await api('models', 'POST', registration('Restorable model', 'test-model', a))
		).json();
		const generate = async (id: string, prompt: string) =>
			(
				await api('chat/completions', 'POST', {
					model: id,
					messages: [{ role: 'user', content: prompt }],
					stream: true
				})
			).text();
		const first = await plan({ text: 'Source response' });
		expect(await generate(model.id, first.id)).toContain('Source response');
		expect(await first.calls()).toHaveLength(1);
		expect((await first.calls())[0].hasLegacyMetadata).toBe(false);
		await api('models/' + sibling.id + '/delete', 'POST');
		const route = 'admin/llm-providers/' + a;
		await expect(api(route, 'DELETE')).rejects.toThrow(route + ' returned 409');
		await api('models/' + sibling.id + '/restore', 'POST');
		await api(route, 'PUT', {
			providerType: 'LOCAL',
			baseUrl: 'http://provider:11434',
			authStrategy: 'NONE',
			enabled: false
		});
		const beforeRestart = await create('alternate');
		expect(beforeRestart).toBeGreaterThan(a);
		const denied = async () => {
			for (const id of [model.id, sibling.id]) {
				expect(await generate(id, marker())).toContain('No configured model provider');
			}
			expect(await (await fetch(secondary + '/attempts')).json()).toBe(0);
		};
		await denied();
		await api('admin/llm-providers/' + beforeRestart, 'DELETE');
		const app = process.env.E2E_APP!;
		adminSession = undefined;
		execFileSync('docker', ['restart', app]);
		const origin = applicationOrigin();
		await expect
			.poll(
				async () =>
					fetch(origin + '/health/ready', { signal: AbortSignal.timeout(3000) }).then(
						(r) => r.ok,
						() => false
					),
				{ timeout: 150000 }
			)
			.toBe(true);
		api = await loginAdministrator(origin);
		const b = await create('alternate');
		expect(b).toBeGreaterThan(beforeRestart);
		await denied();
		await page.goto(origin + '/login');
		await page.getByLabel(/email/i).fill('admin@nyravio.test');
		await page.locator('#password').fill(process.env.TEST_PASSWORD!);
		await button(page, 'Sign in').click();
		await page.getByText('Get started', { exact: true }).waitFor({ timeout: 15000 });
		await page.keyboard.press('Escape');
		await button(page, 'Settings').click();
		await page.getByRole('tab', { name: 'Admin' }).click();
		const card = page.locator('.model-card').filter({ hasText: 'Bound model' });
		await card.getByRole('button', { name: 'Edit', exact: true }).click();
		const binding = page.locator('#m-provider');
		await expect(binding).toHaveValue(String(a));
		await expect(binding.locator('option:checked')).toBeDisabled();
		await page.locator('#m-out').evaluate((el) => el.scrollIntoView({ block: 'center' }));
		await expect(page.getByRole('dialog').getByText('Save changes')).toBeInViewport();
		await captureViewport(page, 'model-settings');
		await binding.selectOption(String(b));
		const saved = page.waitForResponse(
			(r) => r.url().endsWith('/models/' + model.id) && r.request().method() === 'PATCH'
		);
		await page.getByRole('dialog').getByText('Save changes').click();
		const updated = await saved;
		expect(updated.ok()).toBe(true);
		expect((await updated.json()).parameterOverrides).toBe(parameterOverrides);
		const next = await planAt(secondary, { text: 'Destination response' });
		expect(await generate(model.id, next.id)).toContain('Destination response');
		expect((await next.calls()).map((c) => c.model)).toEqual(['test-model']);
		expect((await next.calls())[0].hasLegacyMetadata).toBe(false);
		expect(await generate(sibling.id, marker())).toContain('No configured model provider');
		expect(await (await fetch(secondary + '/attempts')).json()).toBe(1);
	}
);

function canvasBlock(text: string, identifier = 'source') {
	return `<antArtifact identifier="${identifier}" type="code" title="Source" language="text">${text}</antArtifact>`;
}
function revisions(email: string, identifier?: 'memo' | 'prices') {
	return sql(
		`select a.version,length(a.content),md5(a.content) from artifacts a join chat_threads t on a.thread_id=t.id join users u on u.id=t.owner_id where u.email='${email}' ${identifier ? `and a.model_identifier='${identifier}'` : ''} order by a.version`
	);
}
function stored(bodies: string[]) {
	return bodies
		.map((body, i) =>
			[i + 1, Array.from(body).length, createHash('md5').update(body).digest('hex')].join('|')
		)
		.join('\n');
}
async function editSource(page: Page) {
	await button(page, 'Edit code').click();
	await page.locator('.cm-content').click();
	await page.keyboard.press('Control+Home');
}
async function saveSource(page: Page) {
	await button(page, 'Save changes').click();
	await expect(button(page, 'Edit code')).toBeVisible();
}

test('Canvas saves the entire large Unicode document through bounded preview and reload', async ({
	page,
	email
}) => {
	test.setTimeout(90000);
	const half = 'x'.repeat(257000);
	const original = half + '\n🌏' + half;
	const edited = 'A' + half + '\nB🌏' + half + 'C';
	const reply = await plan({ text: canvasBlock(original) });
	await send(page, reply.id);
	await expect(page.locator('.truncation-notice')).toBeVisible({ timeout: 30000 });
	await editSource(page);
	await page.keyboard.insertText('A');
	await page.keyboard.press('Control+End');
	await page.keyboard.insertText('C');
	await page.keyboard.press('Control+Home');
	await page.keyboard.press('Control+ArrowDown');
	await page.keyboard.press('Home');
	await page.keyboard.insertText('B');
	await expect(button(page, 'Send to chat')).toHaveCount(0);
	await saveSource(page);
	expect(revisions(email)).toBe(stored([original, edited]));
	await page.reload();
	await page.locator('.artifact-ref-card').click();
	await expect(page.locator('.truncation-notice')).toBeVisible();
	await page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
	await button(page, 'Copy code').click();
	expect(await page.evaluate(() => navigator.clipboard.readText().then((t) => t.length))).toEqual(
		edited.length
	);
});

test('Canvas pins source, compares history and rejects a concurrent stale revision', async ({
	page,
	email
}) => {
	await page.setViewportSize({ width: 1600, height: 1000 });
	const original = 'line'.repeat(2300) + 'original-end';
	const reply = await plan(
		{ text: canvasBlock(original) },
		{ text: canvasBlock('model revision') },
		{ text: 'Explanation' },
		{ text: canvasBlock('stale'), hold: 'before' }
	);
	await send(page, reply.id);
	await expect(button(page, 'Edit code')).toBeVisible();
	await send(page, reply.id + ' revise');
	await expect(page.locator('.canvas-content')).toContainText('model revision');
	await expect(button(page, 'Open version history')).toBeVisible();
	expect((await reply.calls())[1].messages.some((m) => m.content?.includes('original-end'))).toBe(
		true
	);
	await button(page, 'Open version history').click();
	await page.locator('.version-item').filter({ hasText: 'v1' }).click();
	await expect(page.locator('.canvas-content')).toContainText('original-end');
	await expect(button(page, 'Modify')).toBeDisabled();
	await button(page, 'Compare with current').click();
	await expect(page.getByRole('region', { name: 'Version diff' })).toContainText('model revision');
	await button(page, 'Close diff view').click();
	await button(page, 'Send to chat').click();
	await expect(input(page)).toHaveValue(/v1/);
	await send(page, reply.id + ' explain');
	await answered(page, 'Explanation');
	expect(
		(await reply.calls())[2].messages.some(
			(m) => m.content?.includes('historical') && m.content.includes('original-end')
		)
	).toBe(true);
	await page.locator('.version-item').filter({ hasText: 'v2' }).click();
	await button(page, 'Close version history').click();
	await send(page, reply.id + ' conflict');
	await expect.poll(async () => (await reply.calls())[3]?.state).toBe('open');
	await editSource(page);
	await page.keyboard.insertText('manual ');
	await saveSource(page);
	await reply.release();
	await expect(page.getByRole('log').getByRole('alert')).toContainText('Canvas revision not saved');
	await expect(button(page, 'Stop generating')).toBeHidden();
	await page.reload();
	await page.locator('.artifact-ref-card').last().click();
	await expect(page.locator('.canvas-content')).toContainText('manual model revision');
	expect(revisions(email)).toBe(stored([original, 'model revision', 'manual model revision']));
	expect(
		sql(
			`select count(distinct artifact_id) from artifacts a join users u on u.id=a.created_by where u.email='${email}'`
		)
	).toBe('1');
});

test('Canvas keeps sibling documents on their branch and drops a cancelled update', async ({
	page,
	email
}) => {
	await page.setViewportSize({ width: 1600, height: 1000 });
	const first = 'First pair';
	const alternate = 'Alternate pair';
	const reply = await plan(
		{ text: first + canvasBlock('first') + canvasBlock('second', 'other') },
		{ text: alternate + canvasBlock('third') + canvasBlock('fourth', 'other') },
		{
			first: '<antArtifact identifier="source" type="code">unfinished',
			hold: 'stream',
			text: '</antArtifact>'
		}
	);
	await send(page, reply.id);
	await answered(page, first);
	await button(page, 'Close canvas').click();
	await message(page, first).hover();
	await button(page, 'Regenerate response').click();
	await answered(page, alternate);
	await button(page, 'Close canvas').click();
	await message(page, alternate).hover();
	await message(page, alternate).getByRole('button', { name: 'Previous response' }).click();
	await answered(page, first);
	await page.reload();
	await expect(page.locator('.artifact-ref-card')).toHaveCount(2);
	await page.locator('.artifact-ref-card').first().click();
	await expect(page.locator('.canvas-content')).toHaveText(/first|second/);
	await send(page, reply.id + ' cancel');
	await expect(page.locator('.canvas-content')).toContainText('unfinished');
	const ack = page.waitForResponse(/\/turns\/[^/]+\/cancel/);
	await button(page, 'Stop generating').click();
	expect((await ack).ok()).toBe(true);
	await page.reload();
	await expect(page.locator('.artifact-ref-card')).toHaveCount(2);
	expect(
		sql(
			`select a.model_identifier,count(distinct a.artifact_id),string_agg(a.content,',' order by a.version) from artifacts a join users u on u.id=a.created_by where u.email='${email}' group by a.model_identifier order by 1`
		)
	).toBe('other|1|second,fourth\nsource|1|first,third');
});

test('Canvas exports the full Markdown draft while the saved preview is shortened', async ({
	page,
	email
}) => {
	const body = 'Heading\n\n' + 'a'.repeat(512001) + '🌏tail';
	const reply = await plan({
		text: canvasBlock(body).replace('type="code"', 'type="formatted_document"')
	});
	await send(page, reply.id);
	await expect(page.locator('.truncation-notice')).toBeVisible({ timeout: 30000 });
	await button(page, 'Edit').click();
	await page.locator('.cm-content').click();
	await page.keyboard.press('Control+End');
	await page.keyboard.insertText('!');
	const pending = page.waitForEvent('download');
	await button(page, 'Download as markdown').click();
	const download = await pending;
	const hash = createHash('md5');
	for await (const chunk of await download.createReadStream()) hash.update(chunk);
	expect(hash.digest('hex')).toBe(
		createHash('md5')
			.update(body + '!')
			.digest('hex')
	);
	await button(page, 'Save changes').click();
	await expect(button(page, 'Edit')).toBeVisible();
	expect(revisions(email)).toBe(stored([body, body + '!']));
});

function fence(language: string, source: string) {
	return ['```' + language, source, '```'].join('\n');
}

const trend = fence(
	'chart',
	JSON.stringify({
		kind: 'line',
		title: 'Orders fulfilled',
		labels: ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'],
		series: [
			{ name: 'North', values: [42, 54, 49, 65, 70, 81, 76] },
			{ name: 'South', values: [38, 32, 44, 52, 61, 58, 62] }
		]
	})
);
const flow = fence(
	'mermaid',
	'flowchart LR\n  A[Order] --> B{In stock?}\n  B -->|Yes| C[Dispatch]\n  B -->|No| D[Restock]'
);

async function visualCapture(page: Page, name: string) {
	const body = page.locator('.chat-message.assistant .message-content').last();
	await expect(body.locator('[aria-busy="true"]')).toHaveCount(0, { timeout: 20000 });
	await expect(body.locator('figcaption')).toHaveCount(0);
	await expect
		.poll(() =>
			body
				.locator('img')
				.evaluateAll((items) => items.every((el) => (el as HTMLImageElement).naturalWidth > 0))
		)
		.toBe(true);
	await expect.poll(() => body.evaluate((el) => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
	if (process.env.VISUAL_SCREENSHOTS) {
		const viewport = page.viewportSize()!;
		await page.setViewportSize({
			width: viewport.width,
			height: Math.ceil((await body.boundingBox())!.height) + 600
		});
		await body.scrollIntoViewIfNeeded();
		await body.screenshot({
			path: process.env.VISUAL_SCREENSHOTS + '/' + name + '.png',
			animations: 'disabled'
		});
		await page.setViewportSize(viewport);
	}
}

test('Inline flow and chart stay in order across theme, viewport, reload and explicit promotion', async ({
	page,
	email
}) => {
	const text = [
		'## Weekly operations',
		'Orders are dispatched immediately when inventory is available.',
		flow,
		'Both regions finished above Monday’s volume.',
		trend,
		'North peaked on Saturday. South peaked on Sunday.'
	].join('\n\n');
	const reply = await plan({
		first: text.slice(0, text.indexOf('mermaid') + 3),
		hold: 'stream',
		text: text.slice(text.indexOf('mermaid') + 3)
	});
	await send(page, reply.id);
	await expect.poll(async () => (await reply.calls())[0]?.state).toBe('open');
	await reply.release();
	const url = await answered(page, 'Weekly operations');
	const guidance = systemText((await reply.calls())[0]);
	expect(guidance).toMatch(/```mermaid\nflowchart [^\n]+\n[^\n]+\n```/);
	expect(guidance).toMatch(/```chart\n\{[^\n]+\}\n```/);
	const figures = page.locator('.inline-visual');
	await expect(figures).toHaveCount(2);
	await expect(figures.first().locator('img')).toBeVisible({ timeout: 20000 });
	await expect(figures.last().locator('canvas')).toBeVisible();
	await expect(page.locator('.canvas-content')).toHaveCount(0);
	expect(revisions(email)).toBe('');
	await visualCapture(page, 'operations-light');
	const full = figures.last().getByRole('button', { name: 'Fullscreen' });
	await full.focus();
	await full.press('Enter');
	await expect.poll(() => page.evaluate(() => Boolean(document.fullscreenElement))).toBe(true);
	await full.click();
	await expect.poll(() => page.evaluate(() => Boolean(document.fullscreenElement))).toBe(false);
	await page.emulateMedia({ colorScheme: 'dark' });
	await expect(page.locator('html')).toHaveClass(/dark/);
	await visualCapture(page, 'operations-dark');
	await page.setViewportSize({ width: 390, height: 844 });
	await visualCapture(page, 'operations-mobile');
	await page.setViewportSize({ width: 1600, height: 960 });
	await fresh(page);
	await page.goto(url);
	await page.reload();
	await expect(figures.first().locator('img')).toBeVisible({ timeout: 20000 });
	await figures.first().getByRole('button', { name: 'Source', exact: true }).click();
	await expect(figures.first().locator('pre')).toContainText('flowchart LR');
	await figures.first().getByRole('button', { name: 'Preview' }).click();
	const action = figures.last().getByRole('button', { name: 'Open in Canvas' });
	await action.dblclick();
	await expect(page.locator('.canvas-content canvas')).toBeVisible();
	await captureViewport(page, 'promoted-chart');
	await button(page, 'Close canvas').click();
	await action.click();
	await expect(page.locator('.canvas-content canvas')).toBeVisible();
	expect(revisions(email)).toBe(stored([trend.split('\n')[1]]));
	await page.reload();
	await expect(figures).toHaveCount(2);
	await expect(page.locator('.artifact-ref-card')).toHaveCount(1);
});

test('Inline sequence and state diagrams coexist with a table and literal code across regeneration', async ({
	page
}) => {
	const text = [
		'Request lifecycle',
		fence('mermaid', 'sequenceDiagram\n Client->>Server: Request\n Server-->>Client: Receipt'),
		'| State | Count |\n| --- | --- |\n| Ready | 4 |',
		fence(
			'mermaid',
			'stateDiagram-v2\n [*] --> Ready\n Ready --> Running: start\n Running --> Done: finish\n Done --> [*]'
		),
		fence('js', 'const count = 4;'),
		fence('text', 'graph LR; A-->B')
	].join('\n\n');
	const reply = await plan({ text }, { text: 'Updated view\n' + trend + '\nDone' });
	await turn(page, reply.id, 'Request lifecycle');
	await expect(page.locator('.inline-visual img')).toHaveCount(2, { timeout: 20000 });
	const body = page.locator('.chat-message.assistant .message-content');
	expect(
		await body
			.locator('figure,table,.code-block')
			.evaluateAll((nodes) => nodes.map((n) => n.tagName))
	).toEqual(['FIGURE', 'TABLE', 'FIGURE', 'DIV', 'DIV']);
	await visualCapture(page, 'sequence-state');
	await message(page, 'Request lifecycle').hover();
	await button(page, 'Regenerate response').click();
	await answered(page, 'Updated view');
	await expect(page.locator('.inline-visual canvas')).toBeVisible();
	await expect(page.locator('.inline-visual img')).toHaveCount(0);
});

test('Inline incomplete and malformed blocks use safe source fallback', async ({ page }) => {
	const attack = '<img src=x onerror="alert(1)">';
	const reply = await plan(
		{ first: 'Partial\n```mermaid\ngraph LR; A-->B\n``', text: '`', hold: 'stream' },
		{
			text: [
				'Invalid examples',
				fence('mermaid', attack),
				fence('chart', '{invalid}'),
				'```mermaid\nflowchart LR'
			].join('\n\n')
		}
	);
	await send(page, reply.id);
	const mask = page.locator('.inline-visual .preview[aria-busy="true"] .generation .glass');
	await expect(mask).toBeVisible();
	await expect(page.locator('.inline-visual :is(img, canvas, pre), .streaming-cursor')).toHaveCount(
		0
	);
	await expect(page.locator('.inline-visual')).not.toContainText('graph LR; A-->B');
	await expect(page.locator('.conv-title').filter({ hasText: reply.id })).toHaveCount(1);
	const cancellation = /\/turns\/[^/]+\/cancel/;
	let resume!: () => void;
	const pending = new Promise<void>((resolve) => {
		resume = resolve;
	});
	await page.route(
		cancellation,
		async (route) => {
			await pending;
			await route.continue();
		},
		{ times: 1 }
	);
	const ack = page.waitForResponse(cancellation);
	try {
		await button(page, 'Stop generating').click();
		await expect(button(page, 'Stop generating')).toBeHidden();
		await expect(input(page)).toBeDisabled();
	} finally {
		resume();
	}
	expect((await ack).status()).toBe(204);
	await expect.poll(async () => (await reply.calls())[0].state).toBe('disconnected');
	await expect(mask).toHaveCount(0);
	await expect(input(page)).toBeEditable();
	const draft = page.getByRole('region', { name: 'Unsaved response' });
	await expect(draft).toContainText('graph LR; A-->B');
	await draft.getByRole('button', { name: 'Discard' }).click();
	await turn(page, reply.id + ' retry', 'Invalid examples');
	await expect(page.locator('.inline-visual pre')).toHaveCount(2);
	await expect(page.locator('.inline-visual pre').first()).toContainText(attack);
	await expect(page.locator('.inline-visual img')).toHaveCount(0);
	await expect(page.locator('.code-block')).toContainText('flowchart LR');
});

test('Inline chart download and copy retain original rows after sampling', async ({ page }) => {
	// Keep the Markdown within the chat message limit while exercising 12,000 distinct rows.
	const values = Array.from({ length: 12000 }, (_, i) => (i === 11999 ? i : i % 10));
	const labels = values.map((_, i) => (i === 11999 ? 'T11999' : i.toString(36)));
	const reply = await plan({
		text:
			'Series\n' +
			fence(
				'chart',
				JSON.stringify({
					kind: 'line',
					labels,
					series: [{ name: 'Value', values }]
				})
			) +
			'\nEnd of series'
	});
	await turn(page, reply.id, 'End of series');
	const figure = page.locator('.inline-visual');
	await expect(figure.locator('figcaption')).toContainText('Sampled');
	await page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
	await figure.getByRole('button', { name: 'Copy data' }).click();
	const expected = ['Label,Value', ...values.map((value, i) => labels[i] + ',' + value)].join('\n');
	const clipboard = await page.evaluate(() => navigator.clipboard.readText());
	expect(clipboard.split('\n').at(-1)).toBe('T11999,11999');
	expect(clipboard === expected).toBe(true);
	const pending = page.waitForEvent('download');
	await figure.getByRole('button', { name: 'Download' }).click();
	const file = await pending;
	const hash = createHash('sha256');
	for await (const part of await file.createReadStream()) hash.update(part);
	expect(hash.digest('hex')).toBe(createHash('sha256').update(expected).digest('hex'));
});

async function captureViewport(page: Page, name: string) {
	const path = process.env.VISUAL_SCREENSHOTS;
	if (!path) return;
	await page.evaluate(() => document.fonts.ready.then(() => undefined));
	await page.screenshot({ path: path + '/' + name + '.png', animations: 'disabled' });
}

test('Operational analysis preserves visual order and readable actions across viewport changes', async ({
	page
}) => {
	const report = [
		'## Dispatch latency · weekly review',
		'The queue separates order intake from fulfillment. Workers check available inventory before reserving stock.',
		fence(
			'mermaid',
			'flowchart LR\nA[Gateway] --> B[Order queue] --> C[Worker]\nC --> D["Inventory"]\nC --> E["Audit log"]'
		),
		'### Regional throughput',
		'North reached its peak on Saturday. South finished the week at its highest volume.',
		trend,
		'| Region | Monday | Sunday | Change |\n| --- | ---: | ---: | ---: |\n| North | 42 | 76 | +34 |\n| South | 38 | 62 | +24 |',
		'Relative change is $\\Delta = (V_1 - V_0) / V_0$.',
		fence(
			'typescript',
			'const change = (start: number, end: number) =>\n  start === 0 ? null : (end - start) / start;'
		),
		'Track queue age alongside throughput.'
	].join('\n\n');
	const reply = await plan({ text: report });
	await turn(page, reply.id, 'Track queue age');
	const body = page.locator('.chat-message.assistant .message-content');
	await expect(body.locator('.inline-visual img')).toBeVisible({ timeout: 20000 });
	await expect(body.locator('.inline-visual canvas')).toBeVisible();
	await expect(body.locator('.katex')).toBeVisible();
	await expect(body.locator('table')).toBeVisible();
	await expect(body.locator('.code-block')).toBeVisible();
	for (const colorScheme of ['light', 'dark'] as const) {
		await page.emulateMedia({ colorScheme });
		await expect(page.locator('html')).toHaveClass(new RegExp(colorScheme));
		for (const [width, height] of [
			[1920, 1080],
			[1440, 900],
			[1366, 768],
			[1024, 768],
			[768, 1024],
			[390, 844],
			[360, 800]
		]) {
			await page.setViewportSize({ width, height });
			await body.locator('canvas').scrollIntoViewIfNeeded();
			await expect
				.poll(() =>
					body.evaluate(
						(el) =>
							el.scrollWidth <= el.clientWidth + 1 &&
							document.documentElement.scrollWidth <= innerWidth
					)
				)
				.toBe(true);
			await expect(body.locator('[aria-busy=true],figcaption')).toHaveCount(0);
			await expect(body.getByRole('button', { name: 'Open in Canvas' })).toHaveCount(2);
			await expect
				.poll(() =>
					body.locator('.markdown-table').evaluate((el) => el.scrollWidth <= el.clientWidth + 1)
				)
				.toBe(true);
			await captureViewport(page, 'report-' + colorScheme + '-' + width);
		}
	}
});

test('Charts without a safe categorical preview still export complete CSV and JSON', async ({
	page
}) => {
	const values = Array.from({ length: 10001 }, (_, i) => i);
	const data = JSON.stringify({ kind: 'bar', series: [{ name: 'Units', values }] });
	const reply = await plan({ text: fence('chart', data) + '\n\nSource series' });
	await turn(page, reply.id, 'Source series');
	const figure = page.locator('.inline-visual');
	await expect(figure).toContainText('Cannot safely preview');
	await page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
	await button(page, 'Copy data').click();
	expect(
		await page.evaluate(() => navigator.clipboard.readText().then((v) => v.split('\n').at(-1)))
	).toBe('10001,10000');
	await figure.getByRole('button', { name: 'JSON', exact: true }).click();
	await figure.getByRole('button', { name: 'Copy source', exact: true }).click();
	expect((await page.evaluate(() => navigator.clipboard.readText())) === data).toBe(true);
});

test('Capacity plan keeps a versioned document and an isolated interactive calculator', async ({
	page
}) => {
	await page.setViewportSize({ width: 1440, height: 900 });
	const planDocument = (target: number) => {
		const sections = [
			'## Capacity forecast',
			'The service processes 240 requests per second during normal hours. During peak demand the target rises to ' +
				target +
				' requests per second.',
			'| Metric | Baseline | Peak |\n| --- | ---: | ---: |\n| Requests / s | 240 | ' +
				target +
				' |\n| Latency objective | 120 ms | 200 ms |',
			'### Operational controls',
			'- Watch p95 latency and queue depth.\n- Verify headroom before rollout.\n- Roll back if the error rate exceeds the agreed threshold.'
		];
		for (let i = 1; i <= 40; i++)
			sections.push(
				'### Batch ' + i,
				'Increase the test load to ' +
					(240 + Math.floor(((target - 240) * i) / 40)) +
					' requests per second. Record throughput, queue depth, latency and errors before starting the next batch.'
			);
		return (
			'<antArtifact identifier="capacity" type="formatted_document" title="Capacity plan" language="markdown">' +
			sections.join('\n\n') +
			'</antArtifact>'
		);
	};
	const app = `<antArtifact identifier="estimate" type="interactive_component" title="Capacity calculator" language="html"><!doctype html><html><head><style>body{color-scheme:light dark;font:16px/1.6 system-ui;padding:5%;background:Canvas;color:CanvasText}h1{font-size:1.6em}output{display:block;font-size:2em;color:#3585cc}button{padding:.7em;border-radius:8px;border:1px solid #6484a3}</style></head><body><h1>Capacity calculator</h1><p>At 120 requests per second per worker</p><output>480 requests / s</output><button>Add worker</button><script>let workers=4; document.querySelector('button').onclick=()=>document.querySelector('output').textContent=120*(++workers)+' requests / s'</script></body></html></antArtifact>`;
	const reply = await plan({ text: planDocument(480) }, { text: planDocument(600) }, { text: app });
	await send(page, reply.id);
	const preview = page.locator('.canvas-content');
	await expect(preview).toContainText('480 requests per second');
	await expect(preview).toContainText('Batch 40');
	await send(page, reply.id + ' update target');
	await expect(preview).toContainText('600 requests per second');
	await button(page, 'Open version history').click();
	await expect(page.locator('.version-item')).toHaveCount(2);
	await expect
		.poll(() => preview.evaluate((el) => el.clientWidth >= el.parentElement!.clientWidth - 1))
		.toBe(true);
	await expect(preview.getByText('Capacity forecast')).toBeInViewport();
	await captureViewport(page, 'capacity-history');
	await button(page, 'Close canvas').click();
	await send(page, reply.id + ' build calculator');
	const frame = preview.frameLocator('iframe');
	await frame.getByRole('button', { name: 'Add worker' }).click();
	await expect(frame.locator('output')).toHaveText('600 requests / s');
	await captureViewport(page, 'capacity-application');
});

test('keeping an interrupted answer persists a single incomplete message without replay', async ({
	page,
	email
}) => {
	const text = 'The supplier confirmed delivery on Friday.';
	const reply = await plan({ hold: 'stream', first: text, text: 'Late fragment' });
	await send(page, reply.id + ' delivery');
	await expect(message(page, text)).toBeVisible();
	await button(page, 'Stop generating').click();
	const draft = page.getByLabel('Unsaved response');
	await expect(draft.getByText(text)).toBeVisible();
	const save = page.waitForResponse(/\/turns\/[^/]+\/partial/);
	await draft.getByRole('button', { name: 'Keep partial' }).click();
	expect((await save).status()).toBe(204);
	await expect(message(page, text)).toHaveCount(1);
	await page.reload();
	await expect(message(page, text)).toContainText('Partial response · Saved');
	expect(
		sql(
			`select m.finish_reason from chat_messages m join chat_threads t on t.id=m.thread_id join users u on u.id=t.owner_id where u.email='${email}' and m.role='ASSISTANT'`
		)
	).toBe('partial');
	expect(await reply.calls()).toHaveLength(1);
});

base('local provisioning protects private history across suspension and reactivation', async () => {
	const origin = applicationOrigin();
	const admin = await administration();
	const email = marker() + '@example.test';
	const password = process.env.TEST_PASSWORD!;
	const account = await (
		await admin('admin/users', 'POST', { email, displayName: 'Member', password })
	).json();
	expect(account.role).toBe('USER');
	expect(JSON.stringify(account).includes(password)).toBe(false);
	const privateThread = await (await admin('threads', 'POST', { title: marker() })).json();
	const signIn = async (status: number) => {
		const r = await fetch(origin + '/api/auth/login', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json', 'X-Requested-With': 'Nyravio' },
			body: JSON.stringify({ email, password })
		});
		expect(r.status).toBe(status);
		if (!r.ok) return;
		const session = await r.json();
		return {
			Authorization: 'Bearer ' + session.accessToken,
			'X-CSRF-Token': session.csrfToken,
			'Content-Type': 'application/json',
			'X-Requested-With': 'Nyravio'
		};
	};
	const headers = await signIn(200);
	const threads = origin + '/api/threads';
	expect((await fetch(threads + '/' + privateThread.id, { headers })).status).toBe(404);
	const title = marker();
	const mine = await fetch(threads, { method: 'POST', headers, body: JSON.stringify({ title }) });
	expect(mine.status).toBe(201);
	const path = threads + '/' + (await mine.json()).id;
	await admin('admin/users/' + account.id + '/disable', 'POST');
	expect((await fetch(path, { headers })).status).toBe(401);
	await signIn(401);
	await admin('admin/users/' + account.id + '/enable', 'POST');
	expect((await fetch(path, { headers })).status).toBe(401);
	const restored = await fetch(path, { headers: await signIn(200) });
	expect(restored.status).toBe(200);
	expect((await restored.json()).title).toBe(title);
});

test('Currency survives streaming and reload next to equations and localized diagrams', async ({
	page
}) => {
	const prices = 'От $100 до $200, ещё $ 200. Выручка 120 тыс. $, прирост 25 тыс. $.';
	const reply = await plan({
		first: prices,
		hold: 'stream',
		text:
			'\n\nИтого $2 + 2 = 4$\n\n' +
			fence('mermaid', 'flowchart LR\nA["Заказ"] --> B["Доставка"]') +
			'\n\n' +
			fence('mermaid', 'flowchart LR\nA["Заказ<br/>товара"] --> B')
	});
	await send(page, reply.id);
	const body = page.locator('.chat-message.assistant .message-content');
	await expect(body).toContainText(prices);
	await reply.release();
	const url = await answered(page, 'Итого');
	for (const reload of [false, true]) {
		if (reload) {
			await fresh(page);
			await page.goto(url);
		}
		await expect(body).toContainText(prices);
		await expect(body.locator('.katex')).toHaveCount(1);
		await expect(body.locator('.inline-visual img')).toBeVisible({ timeout: 20000 });
		await expect(body.locator('figcaption')).toContainText('HTML tags are not supported');
		await expect(body.locator('pre')).toContainText('Заказ<br/>товара');
	}
});

test('Canvas preserves typed spreadsheet revisions and reopens Markdown in a page artifact', async ({
	page,
	email
}) => {
	page.setDefaultTimeout(15000);
	await page.setViewportSize({ width: 1600, height: 1000 });
	const original = JSON.stringify([
		['Code', 'Price', 'Flag', 'Missing', 'Note'],
		['001', -1.5, true, null, ''],
		['002', 0, false, null, '']
	]);
	const edited = original.replace('-1.5', '-2.75');
	const reply = await plan(
		{
			text: `<antArtifact identifier="prices" type="spreadsheet" title="Prices" language="json">${original}</antArtifact>`
		},
		{ text: 'Price reviewed.' }
	);
	await send(page, reply.id);
	await expect.poll(() => revisions(email)).toBe(stored([original]));
	await expect(button(page, 'Stop generating')).toBeHidden();
	await expect(button(page, 'Add row')).toBeVisible();
	const cell = page.locator('td.data-cell').filter({ hasText: '-1.5' });
	await expect(cell).toBeVisible();
	await cell.dblclick();
	const input = page.locator('.cell-editor');
	await expect(input).toBeEditable();
	await input.fill('-2.75');
	await input.press('Enter');
	await button(page, 'Save changes').click();
	await expect.poll(() => revisions(email)).toBe(stored([original, edited]));
	await expect(button(page, 'Save changes')).toBeHidden();
	await expect(button(page, 'Open version history')).toBeVisible();
	await button(page, 'Close canvas').click();
	await page.reload();
	await expect(page.locator('.artifact-ref-card')).toHaveCount(1);
	await page.locator('.artifact-ref-card').click();
	await expect(page.locator('td.data-cell').filter({ hasText: '-2.75' })).toBeVisible();
	await turn(page, reply.id + ' explain', 'Price reviewed.');
	const call = (await reply.calls())[1];
	expect(
		call.messages.some(
			(m) =>
				m.role === 'user' &&
				m.content.includes('Canvas version 2') &&
				m.content.includes(edited) &&
				m.content.includes('language="json"')
		)
	).toBe(true);
	expect(systemText(call)).not.toContain(edited);
	expect(revisions(email)).toBe(stored([original, edited]));

	await test.step('Reopen Markdown saved under a page type in another chat', async () => {
		await fresh(page);
		await verifyPageRevision(page, email);
	});
});

async function verifyPageRevision(page: Page, email: string) {
	const original = '# Checklist\n\n1. **Inspect**';
	const edited = original + '\n2. Log';
	const memo = (body: string) => ({
		text: `<antArtifact identifier="memo" type="document" title="Memo" language="ru">${body}</antArtifact>`
	});
	const reply = await plan(memo(original), memo(edited));
	await send(page, reply.id);
	const canvas = page.locator('.canvas-content');
	await expect(canvas.locator('h1')).toHaveText('Checklist');
	await expect(canvas.locator('strong')).toHaveText('Inspect');
	await expect(button(page, 'Stop generating')).toBeHidden();
	await send(page, reply.id + ' add a step');
	await expect.poll(() => revisions(email, 'memo')).toBe(stored([original, edited]));
	await expect(canvas.locator('li')).toHaveCount(2);
	await button(page, 'Close canvas').click();
	await page.reload();
	await page.locator('.artifact-ref-card').last().click();
	await expect(canvas.locator('li')).toHaveCount(2);
	await expect(canvas.locator('iframe')).toHaveCount(0);
	await canvas.getByLabel('View source').click();
	await expect(canvas.locator('pre code')).toHaveText(edited);
}
