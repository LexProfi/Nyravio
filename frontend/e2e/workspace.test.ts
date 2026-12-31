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

async function wizard(page: Page) {
	await mockAuthenticatedApi(page, true);
	await page.route('**/api/admin/llm-providers', (r) => r.fulfill({ json: [] }));
	await page.route(/\/api\/models\?/, (r) =>
		r.fulfill({ json: [], headers: { 'X-Model-Setup': 'connect' } })
	);
	await page.goto('/');
	await expect(page.getByRole('button', { name: 'Get started' })).toBeVisible();
}
test('wizard keeps its frame and navigation stable throughout changing steps', async ({ page }) => {
	await wizard(page);
	const panel = page.getByRole('dialog');
	const skip = panel.getByRole('button', { name: 'Skip', exact: true });
	await expect(panel).toHaveAccessibleName('Welcome to Nyravio');
	await panel.evaluate(async (el) => {
		await Promise.all(el.getAnimations().map((a) => a.finished));
	});
	const before = await panel.boundingBox();
	const nav = await skip.boundingBox();
	const header = await panel.getByRole('heading').boundingBox();
	const capture = await panel.evaluateHandle((el) => {
		const frames: {
			height: number;
			y: number;
			nav: number;
			titleY: number;
			visible: boolean;
			count: number;
			text: string;
		}[] = [];
		let id: number;
		const tick = () => {
			const rect = el.getBoundingClientRect();
			const titles = Array.from(el.querySelectorAll('h2')).filter(
				(n) => n.getClientRects().length > 0
			);
			const visible = titles.some((n) => {
				let opacity = 1;
				for (let a: HTMLElement | null = n; a && a !== el; a = a.parentElement)
					opacity *= Number(getComputedStyle(a).opacity);
				return opacity > 0.5;
			});

			const title = titles[0];
			const nav = Array.from(el.querySelectorAll('button')).find(
				(b) => b.textContent?.trim() === 'Skip'
			);
			frames.push({
				height: rect.height,
				y: rect.y,
				nav: nav?.getBoundingClientRect().y ?? -1,
				titleY: title?.getBoundingClientRect().y ?? -1,
				visible,
				count: titles.length,
				text: title?.textContent ?? ''
			});
			id = requestAnimationFrame(tick);
		};
		tick();
		return () => {
			cancelAnimationFrame(id);
			return frames;
		};
	});
	for (const name of ['Connect an AI provider', 'Choose your theme', 'Key concepts']) {
		await skip.click();
		await expect(panel).toHaveAccessibleName(name);
		await panel.evaluate(async (el) => {
			await Promise.allSettled(
				el
					.getAnimations({ subtree: true })
					.filter((a) => a.effect?.getTiming().iterations !== Infinity)
					.map((a) => a.finished)
			);
		});
		expect(await skip.boundingBox()).toEqual(nav);
	}
	const frames = await capture.evaluate((stop) => stop());
	expect(frames.length).toBeGreaterThan(4);
	for (const frame of frames) {
		expect(frame.count).toBe(1);
		expect(frame.visible).toBe(true);
		expect(frame.height).toBeCloseTo(before!.height, 0);
		expect(frame.y).toBeCloseTo(before!.y, 0);
		expect(frame.nav).toBeCloseTo(nav!.y, 0);
		expect(frame.titleY).toBeCloseTo(header!.y, 0);
		expect(frame.text).not.toContain('Register');
		expect(frame.text).not.toContain('Choose your default model');
	}
	await panel.getByRole('button', { name: 'Back' }).click();
	await expect(panel).toHaveAccessibleName('Choose your theme');
	await page.keyboard.press('Escape');
	await expect(panel).toHaveCount(0);
});
test('unconfigured onboarding offers a direct connection action without sending', async ({
	page
}) => {
	await wizard(page);
	const panel = page.getByRole('dialog');
	for (const [name, next] of [
		['Get started', 'Connect an AI provider'],
		['Skip', 'Choose your theme'],
		['Skip', 'Key concepts'],
		['Skip', '']
	]) {
		await panel.getByRole('button', { name, exact: true }).click();
		if (next) await expect(panel.getByRole('heading', { name: next, exact: true })).toBeVisible();
	}
	await expect(panel.getByRole('button', { name: 'Connect provider' })).toBeVisible();
	await expect(panel.getByRole('textbox')).toHaveCount(0);
});
test('pointer and keyboard workspace menus close on Escape and restore focus', async ({ page }) => {
	await mockAuthenticatedApi(page);
	await page.goto('/');
	const trigger = page.locator('.switcher-trigger');
	for (const method of ['click', 'Enter', 'ArrowDown']) {
		if (method === 'click') await trigger.click();
		else await trigger.press(method);
		await expect(trigger).toHaveAttribute('aria-expanded', 'true');
		if (method !== 'click') await page.keyboard.press('ArrowDown');
		await page.keyboard.press('Escape');
		await expect(trigger).toHaveAttribute('aria-expanded', 'false');
		await expect(trigger).toBeFocused();
		await expect(page.getByRole('listbox')).toHaveCount(0);
	}
	await trigger.click();
	await page.keyboard.press('ArrowDown');
	await page.keyboard.press('Enter');
	await expect(trigger).toHaveAttribute('aria-expanded', 'false');
	await trigger.click();
	await page.mouse.click(600, 400);
	await expect(trigger).toHaveAttribute('aria-expanded', 'false');
});
test('conversation title and actions share a continuous hover surface', async ({ page }) => {
	await mockAuthenticatedApi(page);
	const title = 'Northern expedition '.repeat(6).trim();
	await page.route(/\/api\/threads\?/, (r) =>
		r.fulfill({
			json: {
				content: [{ id: 'north', title, updatedAt: new Date().toISOString(), pinned: true }],
				totalPages: 1,
				number: 0
			}
		})
	);
	await page.goto('/');
	const actions = page.getByRole('button', { name: 'Thread actions for ' + title });
	const row = actions.locator('..');
	const main = row.getByRole('button').first();
	await expect(main).toBeVisible();
	const initial = await row.boundingBox();
	const bg = async () => row.evaluate((el) => getComputedStyle(el).backgroundColor);
	const plain = await bg();
	await main.hover();
	await expect.poll(bg).not.toBe(plain);
	await actions.hover();
	await expect.poll(bg).not.toBe(plain);
	for (const button of [main, actions])
		await expect(button).toHaveCSS('background-color', 'rgba(0, 0, 0, 0)');
	expect(await row.boundingBox()).toEqual(initial);
	await actions.click();
	await expect(actions).toHaveAttribute('aria-expanded', 'true');
	await page.keyboard.press('Escape');
	await expect(actions).toHaveAttribute('aria-expanded', 'false');
	await actions.focus();
	await page.keyboard.press('Shift+Tab');
	await expect(main).toBeFocused();
	expect(await main.evaluate((el) => el.matches(':focus-visible'))).toBe(true);
	await main.click();
	await expect(main).toHaveAttribute('aria-current', 'page');
	await page.mouse.move(600, 400);
	await row.evaluate(async (el) => {
		await Promise.all(el.getAnimations().map((a) => a.finished));
	});
	const selected = await bg();
	expect(selected).not.toBe(plain);
	await actions.hover();
	await row.evaluate(async (el) => {
		await Promise.all(el.getAnimations().map((a) => a.finished));
	});
	expect(await bg()).toBe(selected);
});
test('first shared collection can be linked, reopened, unlinked and linked again', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	const project = { id: 'bay', name: 'North Bay', ownerId: 'e2e-user', archived: false };
	const corpus = {
		id: 'notes',
		name: 'Field notes',
		scope: 'TENANT_SHARED',
		fileCount: 0,
		totalSizeBytes: 0
	};
	const list = (content: unknown[]) => ({
		content,
		totalElements: content.length,
		number: 0,
		totalPages: 1
	});
	let available = false;
	let linked = false,
		reads = 0;
	await page.route('**/api/projects/bay', (r) => r.fulfill({ json: project }));
	await page.route(/\/api\/projects\?/, (r) => r.fulfill({ json: list([project]) }));
	await page.route(/\/api\/corpora\?/, (r) => {
		const shared = r.request().url().includes('TENANT_SHARED');
		if (shared) reads++;
		return r.fulfill({ json: list(shared && available ? [corpus] : []) });
	});
	await page.route('**/api/corpora/notes', (r) => r.fulfill({ json: corpus }));
	await page.route('**/api/projects/bay/corpus-bindings**', (r) => {
		const method = r.request().method();
		if (method === 'POST') linked = true;
		if (method === 'DELETE') linked = false;
		return r.fulfill({
			json: linked ? [{ ...corpus, corpusId: 'notes', createdBy: 'e2e-user' }] : []
		});
	});
	await page.goto('/projects/bay');
	const tab = page.getByRole('tab', { name: 'Collections' });
	const link = page.getByRole('button', { name: 'Link collection' });
	const unlink = page.getByTitle('Unlink from project');
	await tab.click();
	await expect(page.getByRole('heading', { name: 'No collections yet' })).toBeVisible();
	expect(reads).toBe(0);
	await expect(link).toBeVisible();
	await link.click();
	await expect(page.getByText('No shared collections available.')).toBeVisible();
	await page.getByRole('button', { name: 'Cancel' }).click();
	available = true;
	expect(linked).toBe(false);
	for (let i = 0; i < 2; i++) {
		await link.click();
		await page.getByRole('option', { name: /Field notes/ }).click();
		await expect(unlink).toBeVisible();
		await page.reload();
		await tab.click();
		await expect(unlink).toBeVisible();
		await unlink.click();
		await expect(page.getByRole('heading', { name: 'No collections yet' })).toBeVisible();
	}

	for (const restriction of [{ archived: true }, { archived: false, ownerId: 'someone-else' }]) {
		Object.assign(project, restriction);
		await page.reload();
		await tab.click();
		await expect(page.getByRole('heading', { name: 'No collections yet' })).toBeVisible();
		await expect(link).toHaveCount(0);
		await expect(page.getByRole('button', { name: 'New collection' })).toHaveCount(0);
	}
});
for (const ready of [false, true]) {
	test('member onboarding uses only accessible models, ready=' + ready, async ({ page }) => {
		await mockAuthenticatedApi(page, true, 'USER');
		const admin: string[] = [];
		page.on('request', (req) => {
			if (req.url().includes('/api/admin/')) admin.push(new URL(req.url()).pathname);
		});
		await page.route(/\/api\/models\?/, (r) =>
			r.fulfill({
				json: ready ? [{ id: 'orchid', displayName: 'Orchid', defaultModel: false }] : [],
				headers: { 'X-Model-Setup': 'access' }
			})
		);
		await page.goto('/');
		const dialog = page.getByRole('dialog');
		await dialog.getByRole('button', { name: 'Get started' }).click();
		for (const name of [
			...(ready ? ['Choose your default model'] : []),
			'Choose your theme',
			'Key concepts'
		]) {
			await expect(dialog).toHaveAccessibleName(name);
			await dialog.getByRole('button', { name: 'Skip', exact: true }).click();
		}
		await expect(
			dialog.getByRole('button', { name: ready ? 'Send message' : 'Continue to workspace' })
		).toBeVisible();
		await expect(dialog.getByRole('textbox')).toHaveCount(ready ? 1 : 0);
		expect(admin).toEqual([]);
	});
}

test('model discovery distinguishes pending, failed and configured without a reload', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	let release!: () => void;
	const pending = new Promise<void>((resolve) => {
		release = resolve;
	});
	let reads = 0;
	await page.route('**/api/models?requireRoute=true', async (route) => {
		if (++reads === 1) {
			await pending;
			await route.fulfill({ status: 400, json: { message: 'Unavailable' } });
		} else
			await route.fulfill({ json: [{ id: 'iris', displayName: 'Iris', defaultModel: false }] });
	});
	await page.goto('/');
	const picker = page.getByRole('button', { name: 'Select model', exact: true });
	await expect(picker).toContainText('Loading');
	await expect(picker).toBeDisabled();
	await expect(page.getByText('No available model')).toHaveCount(0);
	release();
	await page.getByRole('button', { name: 'Try again', exact: true }).click();
	await expect(picker).toBeEnabled();
	await expect(page.getByText('Start a conversation with Nyravio')).toBeVisible();
	expect(reads).toBe(2);
});

test('narrow wizard keeps the concepts action above navigation with reduced motion', async ({
	page
}) => {
	await page.setViewportSize({ width: 360, height: 800 });
	await page.emulateMedia({ reducedMotion: 'reduce' });
	await wizard(page);
	const dialog = page.getByRole('dialog');
	const skip = dialog.getByRole('button', { name: 'Skip', exact: true });
	for (const name of ['Connect an AI provider', 'Choose your theme', 'Key concepts']) {
		await skip.click();
		await expect(dialog).toHaveAccessibleName(name);
	}
	const next = dialog.getByRole('button', { name: 'Continue' });
	await expect(next).toBeInViewport({ ratio: 1 });
	await page.setViewportSize({ width: 360, height: 400 });
	await expect(skip).toBeInViewport({ ratio: 1 });
	await next.click();
	await expect(dialog.getByRole('button', { name: 'Connect provider' })).toBeVisible();
});

test('setup distinguishes a saved connection from verified credentials', async ({ page }) => {
	await wizard(page);
	const panel = page.getByRole('dialog');
	await page.route('**/api/admin/llm-providers', (r) =>
		r.fulfill({ json: r.request().method() === 'POST' ? { connectionIndex: 4 } : [] })
	);
	await page.route('**/api/admin/llm-providers/4/test', (r) =>
		r.fulfill({
			json: {
				success: false,
				reason: 'FORBIDDEN',
				statusCode: 403,
				responseTimeMs: 37,
				reachability: 'VERIFIED',
				protocol: 'UNKNOWN',
				permission: 'FAILED',
				authentication: 'UNKNOWN',
				generation: 'UNKNOWN',
				model: 'NOT_APPLICABLE',
				error: 'hidden diagnostic'
			}
		})
	);
	await panel.getByRole('button', { name: 'Get started', exact: true }).click();
	await panel.getByRole('radio', { name: /Local/ }).click();
	await panel.getByRole('button', { name: 'Save connection' }).click();
	await expect(panel.getByText(/settings saved/)).toBeVisible();
	await panel.getByRole('button', { name: 'Test connection' }).click();
	await expect(panel.getByText(/Metadata access denied/)).toBeVisible();
	await expect(panel.getByText(/hidden diagnostic|connected|invalid key/i)).toHaveCount(0);
	await panel.getByText(/Check details/).click();
	await expect(panel.locator('dd')).toHaveText([
		'Verified',
		'Unknown',
		'Unknown',
		'Failed',
		'Not applicable',
		'Unknown'
	]);
});

test('personal collection use needs a separate decision and can be withdrawn', async ({ page }) => {
	await mockAuthenticatedApi(page);
	const project = { id: 'island', name: 'Island', ownerId: 'e2e-user', archived: false };
	await page.route('**/api/projects/island', (r) => r.fulfill({ json: project }));
	let projectUse = false;
	const changes: string[] = [];
	await page.route('**/api/projects/island/corpus-bindings', (r) =>
		r.fulfill({
			json: [
				{
					name: 'Private plan',
					scope: 'USER_PRIVATE',
					owned: true,
					projectUse,
					corpusId: 'plan',
					createdBy: 'e2e-user'
				}
			]
		})
	);
	await page.route('**/api/projects/island/corpus-bindings/plan/project-use', (r) => {
		changes.push(r.request().method());
		projectUse = r.request().method() === 'POST';
		return r.fulfill({ status: 204 });
	});
	await page.goto('/projects/island');
	await page.getByRole('tab', { name: 'Collections' }).click();
	const allow = page.getByRole('button', { name: 'Allow project use' });
	page.once('dialog', (d) => d.dismiss());
	await allow.click();
	expect(changes).toEqual([]);
	page.once('dialog', (d) => d.accept());
	await allow.click();
	await page.getByRole('button', { name: 'Revoke access' }).click();
	await expect(allow).toBeVisible();
	expect(changes).toEqual(['POST', 'DELETE']);
});

test('archived projects can be found without a saved link', async ({ page }) => {
	await mockAuthenticatedApi(page);
	await page.route('**/api/projects/archived?*', (r) =>
		r.fulfill({
			json: {
				content: [{ id: 'old', name: 'Winter plan', deletionRequested: true }],
				totalPages: 1
			}
		})
	);
	await page.goto('/projects');
	await page.getByRole('button', { name: 'Archived', exact: true }).click();
	await expect(page.getByRole('link', { name: /Winter plan/ })).toHaveAttribute(
		'href',
		'/projects/old'
	);
	await expect(page.getByText('Deletion pending')).toBeVisible();
});

test('unavailable personal facts can be forgotten without exposing their content', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	let requests = 0;
	await page.route('**/api/memory/facts/unavailable', (r) =>
		r.fulfill({
			json: requests === 2 ? { count: 0 } : { count: 2, confirmation: 'review-' + requests }
		})
	);
	await page.route('**/api/memory/facts/unavailable/forget', (r) => {
		expect(r.request().postDataJSON()).toEqual({ confirmation: 'review-' + requests });
		requests++;
		return requests === 1
			? r.fulfill({ status: 409, json: {} })
			: r.fulfill({ json: { forgotten: 2 } });
	});
	await page.setViewportSize({ width: 360, height: 800 });
	await page.goto('/memory');
	await expect(page.getByRole('heading', { name: 'Memory' })).toBeVisible();
	const title = await page.getByRole('heading', { name: 'Memory' }).boundingBox();
	const action = await page.getByRole('button', { name: 'Export', exact: true }).boundingBox();
	expect(action!.y).toBeGreaterThanOrEqual(title!.y + title!.height);
	const start = page.getByRole('button', { name: 'Forget all', exact: true });
	const confirm = page.getByRole('button', { name: 'Forget 2 memories', exact: true });
	await start.click();
	await page.getByRole('button', { name: 'Cancel', exact: true }).click();
	expect(requests).toBe(0);
	await start.click();
	await confirm.click();
	await expect(page.getByText(/Review the current count/)).toBeVisible();
	await expect(confirm).toHaveCount(0);
	await start.click();
	await confirm.click();
	await expect(page.getByText('Unavailable project memories', { exact: true })).toHaveCount(0);
	expect(requests).toBe(2);
});

test('a disabled personal collection still exposes revocation for archived projects', async ({
	page
}) => {
	await mockAuthenticatedApi(page);
	let withdrawn = false;
	await page.route('**/api/corpora/notes/files?*', (r) =>
		r.fulfill({ json: { content: [], totalPages: 0, totalElements: 0, number: 0 } })
	);
	await page.route('**/api/corpora/notes', (r) =>
		r.fulfill({
			json: {
				id: 'notes',
				name: 'Notes',
				fileCount: 0,
				chunkCount: 0,
				totalSizeBytes: 0,
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T00:00:00Z',
				enabled: false,
				scope: 'USER_PRIVATE',
				ownerId: 'e2e-user'
			}
		})
	);
	await page.route('**/api/corpora/notes/project-access?*', (r) =>
		r.fulfill({
			json: {
				content: withdrawn ? [] : [{ id: 'old', name: 'Winter plan', archived: true }],
				totalPages: 1
			}
		})
	);
	await page.route('**/api/projects/old/corpus-bindings/notes/project-use', (r) => {
		withdrawn = r.request().method() === 'DELETE';
		return r.fulfill({ status: 204 });
	});
	await page.goto('/collections/notes');
	await page.getByText('Project access', { exact: true }).click();
	await page.getByRole('button', { name: 'Revoke access' }).click();
	await expect(page.getByText('No project permissions.')).toBeVisible();
	expect(withdrawn).toBe(true);
});
