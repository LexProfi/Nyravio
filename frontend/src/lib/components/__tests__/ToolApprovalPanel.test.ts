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

// @vitest-environment jsdom
import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import ToolApprovalPanel from '../ToolApprovalPanel.svelte';
import type { ApprovalRequest } from '#lib/personalToolServers/types.ts';

afterEach(() => {
	cleanup();
});

function makeApproval(overrides: Partial<ApprovalRequest> = {}): ApprovalRequest {
	return {
		approvalId: 'apr-001',
		toolName: 'personal::Gmail::send_email',
		toolDescription: 'Send an email via Gmail',
		arguments: '{"to":"user@example.com","subject":"Hello"}',
		serverName: 'Gmail',
		isPersonal: true,
		trustCeiling: 'ALWAYS',
		...overrides
	};
}

function renderPanel(approval: ApprovalRequest = makeApproval()) {
	const onapprove = vi.fn();
	const onreject = vi.fn();
	const oncancelall = vi.fn();

	const result = render(ToolApprovalPanel, {
		approval,
		onapprove,
		onreject,
		oncancelall
	});

	return { ...result, onapprove, onreject, oncancelall };
}

const button = (name: string) => screen.getByRole('button', { name });
const click = (name: string) => fireEvent.click(button(name));
describe('ToolApprovalPanel', () => {
	it('restricts choices to policy and disables an expired decision', async () => {
		const { onapprove, unmount } = renderPanel(makeApproval({ trustCeiling: 'SESSION' }));
		await click('Permission duration');
		expect(screen.queryByLabelText('Always allow')).toBeNull();
		expect(screen.getByLabelText('Allow for this conversation')).toBeTruthy();
		expect(onapprove).not.toHaveBeenCalled();
		unmount();
		renderPanel(makeApproval({ trustCeiling: 'ASK', expiresAt: Date.now() - 1000 }));
		expect(screen.queryByRole('button', { name: 'Permission duration' })).toBeNull();
		expect(screen.getByRole('timer').textContent).toContain('expired');
		expect((button('Allow once') as HTMLButtonElement).disabled).toBe(true);
	});

	it('identifies a personal service and recipients without raw parameters', async () => {
		const request = makeApproval({
			arguments:
				'{"to":"alex@example.com","subject":"Aurora","bcc":"archive@example.com","body":"Draft"}'
		});
		renderPanel(request);
		expect(screen.getByRole('region', { name: 'Send an email?' }).textContent).toContain(
			'Personal service'
		);
		for (const value of [
			'Gmail',
			'alex@example.com',
			'Aurora',
			'Bcc',
			'archive@example.com',
			'Draft'
		])
			expect(screen.getByText(value)).toBeTruthy();
		expect(screen.queryByText(request.toolName)).toBeNull();
		await click('Details');
		for (const value of [request.toolName, request.toolDescription!, request.arguments])
			expect(screen.getByText(value)).toBeTruthy();
		await click('Details');
		expect(screen.queryByText(request.arguments)).toBeNull();
	});
	it.each([
		['search_conversations', 'query', 'Search previous conversations?'],
		['read_document', 'path', 'Read a document?'],
		['read_conversation', 'title', 'Read a conversation?'],
		['delete_file', 'path', 'Delete this file?']
	])('shows resource and source for %s', (name, key, title) => {
		renderPanel(
			makeApproval({
				toolName: 'Archive::' + name,
				serverName: 'Archive',
				arguments: JSON.stringify({ [key]: 'Aurora' }),
				isPersonal: false
			})
		);
		const region = screen.getByRole('region', { name: title });
		expect(region.textContent).toContain('External service');
		expect(region.textContent).toContain('Aurora');
		expect(screen.queryByRole('button', { name: 'Permission duration' })).toBeNull();
	});
	it.each([
		'{"to":"a","to":"b"}',
		'{"record_id":"a","recordId":"b"}',
		'{"priority":9007199254740993}',
		'{"priority":9007199254740992}',
		'{"rate":0.123456789012345678901}',
		'{"count":1.00}',
		'{"offset":-0}',
		'{"a":1,"\\u0061":2}',
		'{"user":{"email":"alex@example.com"}}',
		'{"a":[1,["two"]]}',
		'{"a":null}',
		'{"a b":"x"}',
		'{"a":1e300}',
		'{"to":"a\\u202eb"}',
		'not JSON',
		'{"to":"' + 'a'.repeat(500) + '","extra":{}}'
	])('keeps unsupported inputs visible %#', (args) => {
		renderPanel(makeApproval({ arguments: args }));
		expect(screen.getByText(args)).toBeTruthy();
		expect(button('Details').getAttribute('aria-expanded')).toBe('true');
	});
	it.each(['search_conversations', 'Other::send_email', 'personal::Other::send_email'])(
		'does not promote %s to a trusted action',
		(toolName) => {
			renderPanel(makeApproval({ toolName, toolDescription: '<img src=x>' }));
			expect(screen.getByText('Allow an external action?')).toBeTruthy();
			expect(screen.getByText(toolName)).toBeTruthy();
			expect(screen.getByText('<img src=x>')).toBeTruthy();
			expect(document.querySelector('img')).toBeNull();
		}
	);
	it('shows the requested local action, safe labels and every typed value before consent', async () => {
		const args =
			' { "eventTitle": "Aurora", "start_date": "2026-12-31", "duration": 30, "notify": false, "guests": ["alex@example.com","alex@example.com",0,true,"001","true","",1.5], "notes": [] } ';
		const request = makeApproval({
			toolName: 'personal::Calendar_2::event.create',
			serverName: 'Calendar_2',
			arguments: args,
			toolDescription: '<img src=x>'
		});
		const { container, onapprove } = renderPanel(request);
		expect(button('Details').getAttribute('aria-expanded')).toBe('false');
		expect(screen.getByText('Calendar_2')).toBeTruthy();
		expect(screen.getByText('event.create')).toBeTruthy();
		expect(screen.queryByText('<img src=x>')).toBeNull();
		expect(screen.getAllByRole('term').map((el) => el.textContent)).toEqual([
			'Event Title',
			'Start date',
			'Duration',
			'Notify',
			'Guests',
			'Notes'
		]);
		expect(screen.getByText('Start date').title).toBe('start_date');
		expect(
			screen
				.getAllByRole('definition')
				.map((el) => el.textContent)
				.slice(0, 4)
		).toEqual(['Aurora', '2026-12-31', '30', 'false']);
		expect(screen.getAllByRole('listitem').map((el) => el.textContent)).toEqual([
			'alex@example.com',
			'alex@example.com',
			'0',
			'true',
			'"001"',
			'"true"',
			'""',
			'1.5'
		]);
		expect(screen.getByText('[]')).toBeTruthy();
		await click('Details');
		expect(container.querySelector('pre')?.textContent).toBe(args);
		expect(screen.getByText(request.toolName)).toBeTruthy();
		expect(screen.getByText('<img src=x>')).toBeTruthy();
		expect(container.querySelector('img')).toBeNull();
		expect(onapprove).not.toHaveBeenCalled();
	});
	it.each(['{"to":["a"]}', '{"to":"a","extra":true}', '{}'])(
		'keeps simple inputs compact without guessing what they do %s',
		async (args) => {
			const { container } = renderPanel(makeApproval({ arguments: args }));
			expect(screen.getByText('Allow an external action?')).toBeTruthy();
			expect(screen.getByText('send_email')).toBeTruthy();
			expect(container.querySelector('pre')).toBeNull();
			await click('Details');
			expect(container.querySelector('pre')?.textContent).toBe(args);
		}
	);
	it('requires an explicit decision even after choosing a permission', async () => {
		const { onapprove, rerender } = renderPanel();
		await click('Permission duration');
		const group = screen.getByRole('radiogroup', { name: 'Trust level' });
		expect(group.querySelectorAll('input')).toHaveLength(3);
		expect((screen.getByLabelText('Allow once') as HTMLInputElement).checked).toBe(true);
		const radio = screen.getByLabelText('Always allow');
		await fireEvent.click(radio);
		await fireEvent.keyDown(radio, { key: 'Enter', ctrlKey: true });
		expect(onapprove).not.toHaveBeenCalled();
		await fireEvent.keyDown(radio, { key: 'Escape' });
		expect(document.activeElement).toBe(button('Permission duration'));
		await click('Details');
		await rerender({ approval: makeApproval({ approvalId: 'other' }) });
		expect(button('Details').getAttribute('aria-expanded')).toBe('false');
		await click('Allow once');
		expect(onapprove).toHaveBeenCalledWith('other', undefined);
	});
	it.each([
		['Allow for this conversation', 'SESSION'],
		['Always allow', 'ALWAYS']
	])('passes %s only on confirmation', async (label, grant) => {
		const { onapprove } = renderPanel();
		await click('Permission duration');
		await fireEvent.click(screen.getByLabelText(label));
		expect(onapprove).not.toHaveBeenCalled();
		await click(label);
		expect(onapprove).toHaveBeenCalledWith('apr-001', grant);
	});
	it('prevents duplicate decisions while waiting', async () => {
		const { onapprove, onreject, oncancelall } = renderPanel(makeApproval({ submitting: true }));
		await click('Details');
		await click('Sending…');
		await click('Decline');
		await click('Cancel all');
		for (const callback of [onapprove, onreject, oncancelall])
			expect(callback).not.toHaveBeenCalled();
	});
	it('shows failure and supports declining', async () => {
		const { onreject } = renderPanel(makeApproval({ decisionError: 'Decision not confirmed.' }));
		expect(screen.getByRole('alert').textContent).toContain('Decision not confirmed.');
		await click('Decline');
		expect(onreject).toHaveBeenCalledWith('apr-001');
	});
	it('supports cancellation', async () => {
		const { oncancelall } = renderPanel();
		await click('Details');
		await click('Cancel all');
		expect(oncancelall).toHaveBeenCalledOnce();
	});
});

it('offers cancellation without expanding the only visible decision', async () => {
	const { oncancelall, onreject } = renderPanel();
	await click('Cancel all');
	expect(oncancelall).toHaveBeenCalledOnce();
	expect(onreject).not.toHaveBeenCalled();
});
it('drops a selected grant on policy changes and ignores stale status responses', async () => {
	const api = await import('#lib/personalToolServers/approvalApi.ts');
	const { eventStore } = await import('#lib/events/store.svelte.ts');
	const now = Date.now();
	const state = {
		serverTime: now,
		expiresAt: now + 24000,
		state: 'PENDING',
		ceiling: 'ALWAYS' as const
	};
	const status = vi.spyOn(api, 'approvalStatus').mockResolvedValue(state);
	let invalidate: () => void = () => {};
	const subscribe = vi.spyOn(eventStore, 'subscribe').mockImplementation((name, callback) => {
		if (name === 'tools.policy_changed')
			invalidate = () => callback({ id: '1', type: name, timestamp: '', payload: {} });
		return () => {};
	});
	try {
		const { onapprove } = renderPanel(makeApproval({ expiresAt: state.expiresAt }));
		await click('Permission duration');
		await fireEvent.click(screen.getByLabelText('Always allow'));
		let release!: (value: typeof state) => void;
		status
			.mockImplementationOnce(
				() =>
					new Promise((resolve) => {
						release = resolve;
					})
			)
			.mockResolvedValue({ ...state, ceiling: 'ASK' });
		await fireEvent.focus(window);
		invalidate();
		release(state);
		await screen.findByRole('button', { name: 'Allow once' });
		expect(screen.queryByLabelText('Always allow')).toBeNull();
		expect(screen.queryByLabelText('Permission duration')).toBeNull();
		expect(onapprove).not.toHaveBeenCalled();
	} finally {
		status.mockRestore();
		subscribe.mockRestore();
	}
});
