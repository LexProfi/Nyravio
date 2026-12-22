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
import { execFileSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { expect, test as base, type Page } from '@playwright/test';

function sql(query: string) {
	return execFileSync(
		'docker',
		['exec', process.env.E2E_DB!, 'psql', '-U', 'e2e', '-At', '-v', 'ON_ERROR_STOP=1', '-c', query],
		{ encoding: 'utf8' }
	).trim();
}

function marker() {
	return 'case' + randomBytes(8).toString('hex');
}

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
	await button(page, 'Sign in').click();
	if (first) {
		await page.getByText('Get started', { exact: true }).waitFor({ timeout: 15000 });
		await page.keyboard.press('Escape');
	}
	await expect(input(page)).toBeEditable();
}

type Step = {
	text: string;
	first?: string;
	hold?: 'before' | 'stream';
	status?: 429 | 503;
	disconnect?: boolean;
};
type Call = { state: string; messages: { role: string; content: string }[] };
// Keep browser cookies out of the provider control channel.
async function plan(...steps: Step[]) {
	const id = marker();
	const url = process.env.E2E_PROVIDER + '/cases/' + id;
	async function control(method: string, body?: string): Promise<Call[]> {
		const response = await fetch(url, { method, body, signal: AbortSignal.timeout(5000) });
		expect(response.status).toBe(200);
		return response.json();
	}
	await control('PUT', JSON.stringify(steps));
	return { id, calls: () => control('GET'), release: () => control('POST') };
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
	await expect(button(page, 'Stop generating')).toBeHidden();
	await expect(page).toHaveURL(/\/chat\/[^/]+$/);
	return page.url();
}

const test = base.extend<{ email: string }>({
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
			if (hold === 'stream') await expect(message(page, 'Initial fragment')).toBeInViewport();
			else await expect(message(page, 'Initial fragment')).toHaveCount(0);
			const ack = page.waitForResponse(/\/turns\/[^/]+\/cancel/);
			await button(page, 'Stop generating').click();
			expect((await ack).status()).toBe(204);
			await expect.poll(async () => (await reply.calls())[0].state).toBe('disconnected');
			await expect(message(page, 'Initial fragment')).toHaveCount(0);
			await send(page, reply.id + ' continue');
			await answered(page, 'Second answer');
			await page.reload();
			await answered(page, 'Second answer');
			await expect(message(page, 'Late fragment')).toHaveCount(0);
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
	await send(page, prompt);
	await expect(message(page, 'Early words')).toBeInViewport({ timeout: 15000 });
	await expect(button(page, 'Stop generating')).toBeVisible();
	await expect(message(page, 'final words')).toHaveCount(0);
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
	const reply = await plan({ text: 'Public answer' });
	await turn(page, reply.id, 'Public answer');
	await actions(page, 'Share');
	await page.getByText('Create share link').click();
	const link = page.getByLabel('Share URL');
	await expect(link).toHaveValue(/\/shared\/.+/);
	const guest = await browser.newPage();
	try {
		await guest.goto(await link.inputValue());
		await expect(guest.getByText(reply.id, { exact: true }).last()).toBeVisible();
		await expect(guest.getByText('Public answer', { exact: true })).toBeVisible();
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
	await expect(page.getByText(name, { exact: true })).toBeVisible();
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
	await expect(page.getByText(/pending.txt|north.txt/)).toHaveCount(0);
	await page.goBack();
	await expect(page).toHaveURL(north);
	await expect(input(page)).toHaveValue(reply.id + ' north draft');
	await expect(page.getByText('pending.txt')).toHaveCount(0);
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

test('equal model identifiers yield independent stored artifacts', async ({ page, email }) => {
	const urls: string[] = [];
	const names = ['Harbor', 'Forest'];
	for (const name of names) {
		const reply = await plan({ text: artifact(name) });
		await send(page, reply.id);
		await canvas(page, name);
		urls.push(page.url());
		await fresh(page);
	}
	expect(urls[0]).not.toBe(urls[1]);
	for (const [i, url] of urls.entries()) {
		await page.goto(url);
		await expect(page.locator('.artifact-ref-card')).toHaveCount(1);
		await page.reload();
		await expect(page.locator('.artifact-ref-card')).toHaveCount(1);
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
	await page.reload();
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
});
