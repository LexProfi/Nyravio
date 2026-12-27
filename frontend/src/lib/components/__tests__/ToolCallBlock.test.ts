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
import { describe, it, expect, afterEach, vi } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import ToolCallBlock from '../ToolCallBlock.svelte';
import type { ToolCallInfo } from '#lib/chat/types.ts';

afterEach(() => {
	cleanup();
});

function makeTool(overrides: Partial<ToolCallInfo> = {}): ToolCallInfo {
	return {
		index: 0,
		id: 'tc-0',
		name: 'search_web',
		arguments: '{"query":"test"}',
		status: 'completed',
		startedAt: Date.now() - 2000,
		completedAt: Date.now(),
		...overrides
	};
}

describe('ToolCallBlock', () => {
	it('renders tool name', () => {
		render(ToolCallBlock, { toolCall: makeTool({ name: 'calculate' }) });
		expect(screen.getByText('calculate')).toBeTruthy();
	});

	it('renders status badge', () => {
		render(ToolCallBlock, { toolCall: makeTool({ status: 'completed' }) });
		expect(screen.getByText('completed')).toBeTruthy();
	});

	it('starts the clock when a queued call enters approval', async () => {
		vi.useFakeTimers();
		try {
			const queued = makeTool({ status: 'pending', completedAt: undefined });
			const { container, rerender } = render(ToolCallBlock, { toolCall: queued });
			expect(container.querySelector('.elapsed-time')).toBeNull();
			vi.advanceTimersByTime(5000);
			await rerender({
				toolCall: { ...queued, status: 'awaiting_approval', startedAt: Date.now() }
			});
			expect(container.querySelector('.elapsed-time')?.textContent).toBe('0.0s');
		} finally {
			cleanup();
			vi.useRealTimers();
		}
	});

	it('renders elapsed time', () => {
		const { container } = render(ToolCallBlock, { toolCall: makeTool() });
		const elapsed = container.querySelector('.elapsed-time');
		expect(elapsed?.textContent).toMatch(/\d+\.\ds/);
	});

	it('is collapsed by default', () => {
		render(ToolCallBlock, { toolCall: makeTool() });
		expect(screen.queryByText('Input')).toBeNull();
	});

	it('expands on header click to show arguments', async () => {
		render(ToolCallBlock, { toolCall: makeTool({ arguments: '{"q":"hello"}' }) });
		await fireEvent.click(screen.getByText('search_web'));
		expect(screen.getByText('Input')).toBeTruthy();
	});

	it('shows parsed JSON arguments when expanded', async () => {
		render(ToolCallBlock, { toolCall: makeTool({ arguments: '{"q":"hello"}' }) });
		await fireEvent.click(screen.getByText('search_web'));
		const pre = screen.getByText(/"q": "hello"/);
		expect(pre).toBeTruthy();
	});

	it('shows "No arguments" when arguments are empty', async () => {
		render(ToolCallBlock, { toolCall: makeTool({ arguments: '' }) });
		await fireEvent.click(screen.getByText('search_web'));
		expect(screen.getByText('No arguments')).toBeTruthy();
	});

	it('shows error section when tool has error', async () => {
		render(ToolCallBlock, { toolCall: makeTool({ status: 'failed', error: 'Timeout reached' }) });
		expect(screen.getByText('Error')).toBeTruthy();
		expect(screen.getByText('Timeout reached')).toBeTruthy();
	});

	it('auto-expands when status is failed', () => {
		render(ToolCallBlock, { toolCall: makeTool({ status: 'failed', error: 'oops' }) });
		expect(screen.getByText('Input')).toBeTruthy();
	});

	it('collapses on second header click', async () => {
		render(ToolCallBlock, { toolCall: makeTool() });
		const header = screen.getByText('search_web');
		await fireEvent.click(header);
		expect(screen.getByText('Input')).toBeTruthy();
		await fireEvent.click(header);
		expect(screen.queryByText('Input')).toBeNull();
	});

	it('shows awaiting approval badge', () => {
		render(ToolCallBlock, {
			toolCall: makeTool({ status: 'awaiting_approval', name: 'personal::Gmail::send_email' })
		});
		expect(screen.getByText('Awaiting approval')).toBeTruthy();
	});

	it('auto-expands when status is awaiting_approval', () => {
		render(ToolCallBlock, {
			toolCall: makeTool({ status: 'awaiting_approval' })
		});
		expect(screen.getByText('Input')).toBeTruthy();
	});

	it('shows personal tool icon for personal:: prefixed tools', () => {
		const { container } = render(ToolCallBlock, {
			toolCall: makeTool({ name: 'personal::Slack::post_message' })
		});
		const icon = container.querySelector('.personal-icon');
		expect(icon).toBeTruthy();
	});

	it('does not show personal tool icon for non-personal tools', () => {
		const { container } = render(ToolCallBlock, {
			toolCall: makeTool({ name: 'search_web' })
		});
		const icon = container.querySelector('.personal-icon');
		expect(icon).toBeNull();
	});

	it('shows "Awaiting approval…" fallback when no approval prop', () => {
		render(ToolCallBlock, {
			toolCall: makeTool({ status: 'awaiting_approval' })
		});
		expect(screen.getByText('Awaiting approval…')).toBeTruthy();
	});
});
