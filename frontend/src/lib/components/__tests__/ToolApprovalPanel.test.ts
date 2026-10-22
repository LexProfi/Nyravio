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

describe('ToolApprovalPanel', () => {
	it('renders approval required header', () => {
		renderPanel();
		expect(screen.getByText('Approval required')).toBeTruthy();
	});

	it('renders personal tool badge when isPersonal is true', () => {
		renderPanel(makeApproval({ isPersonal: true }));
		expect(screen.getByText('Personal tool')).toBeTruthy();
	});

	it('does not render personal badge when isPersonal is false', () => {
		renderPanel(makeApproval({ isPersonal: false }));
		expect(screen.queryByText('Personal tool')).toBeNull();
	});

	it('displays tool name without personal:: prefix', () => {
		renderPanel(makeApproval({ toolName: 'personal::Gmail::send_email' }));
		expect(screen.getByText('Gmail::send_email')).toBeTruthy();
	});

	it('displays server name', () => {
		renderPanel(makeApproval({ serverName: 'Gmail' }));
		expect(screen.getByText('Gmail')).toBeTruthy();
	});

	it('displays tool description', () => {
		renderPanel(makeApproval({ toolDescription: 'Send an email via Gmail' }));
		expect(screen.getByText('Send an email via Gmail')).toBeTruthy();
	});

	it('displays formatted JSON arguments', () => {
		renderPanel(makeApproval({ arguments: '{"key":"value"}' }));
		expect(screen.getByText(/"key": "value"/)).toBeTruthy();
	});

	it('calls onapprove with approvalId on Approve click', async () => {
		const { onapprove } = renderPanel();
		await fireEvent.click(screen.getByText('Approve'));
		expect(onapprove).toHaveBeenCalledWith('apr-001', undefined);
	});

	it('calls onapprove with SESSION trust when selected', async () => {
		const { onapprove } = renderPanel();
		const sessionRadio = screen.getByLabelText('This conversation');
		await fireEvent.click(sessionRadio);
		await fireEvent.click(screen.getByText('Approve'));
		expect(onapprove).toHaveBeenCalledWith('apr-001', 'SESSION');
	});

	it('calls onapprove with ALWAYS trust when selected', async () => {
		const { onapprove } = renderPanel();
		const alwaysRadio = screen.getByLabelText('Always allow');
		await fireEvent.click(alwaysRadio);
		await fireEvent.click(screen.getByText('Approve'));
		expect(onapprove).toHaveBeenCalledWith('apr-001', 'ALWAYS');
	});

	it('calls onreject on Reject click', async () => {
		const { onreject } = renderPanel();
		await fireEvent.click(screen.getByText('Reject'));
		expect(onreject).toHaveBeenCalledWith('apr-001');
	});

	it('calls oncancelall on Cancel all click', async () => {
		const { oncancelall } = renderPanel();
		await fireEvent.click(screen.getByText('Cancel all'));
		expect(oncancelall).toHaveBeenCalledOnce();
	});

	it('renders all three trust level options', () => {
		renderPanel();
		expect(screen.getByLabelText('This time only')).toBeTruthy();
		expect(screen.getByLabelText('This conversation')).toBeTruthy();
		expect(screen.getByLabelText('Always allow')).toBeTruthy();
	});

	it('defaults to "This time only" trust', () => {
		renderPanel();
		const radio = screen.getByLabelText('This time only') as HTMLInputElement;
		expect(radio.checked).toBe(true);
	});

	it('has accessible region role', () => {
		const { container } = renderPanel(makeApproval({ toolName: 'personal::Gmail::send_email' }));
		const region = container.querySelector('[role="region"]');
		expect(region).toBeTruthy();
		expect(region?.getAttribute('aria-label')).toContain('Gmail::send_email');
	});

	it('has accessible radiogroup for trust selector', () => {
		const { container } = renderPanel();
		const group = container.querySelector('[role="radiogroup"]');
		expect(group).toBeTruthy();
		expect(group?.getAttribute('aria-label')).toBe('Trust level');
	});

	it('renders tool name as-is when not prefixed with personal::', () => {
		renderPanel(makeApproval({ toolName: 'admin_tool' }));
		expect(screen.getByText('admin_tool')).toBeTruthy();
	});
});
