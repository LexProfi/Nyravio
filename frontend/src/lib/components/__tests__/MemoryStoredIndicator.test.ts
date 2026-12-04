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

import { describe, it, expect } from 'vitest';
import { render, screen } from '@testing-library/svelte';
import MemoryStoredIndicator from '../MemoryStoredIndicator.svelte';
import type { ToolCallInfo } from '#lib/chat/types.ts';

function makeToolCall(overrides: Partial<ToolCallInfo> = {}): ToolCallInfo {
	return {
		index: 0,
		id: 'tc-1',
		name: 'remember',
		arguments: JSON.stringify({ fact: 'User prefers dark mode', category: 'preference' }),
		status: 'completed',
		startedAt: Date.now(),
		completedAt: Date.now(),
		result: JSON.stringify({
			status: 'stored',
			id: 'fact-1',
			fact: 'User prefers dark mode',
			category: 'preference'
		}),
		...overrides
	};
}

describe('MemoryStoredIndicator', () => {
	it('renders nothing when no tool calls', () => {
		const { container } = render(MemoryStoredIndicator, { props: { toolCalls: [] } });
		expect(container.querySelector('.memory-stored-indicators')).toBeNull();
	});

	it('renders nothing when no remember tool calls', () => {
		const toolCalls: ToolCallInfo[] = [
			makeToolCall({ name: 'web_search', arguments: '{"query":"test"}' })
		];
		const { container } = render(MemoryStoredIndicator, { props: { toolCalls } });
		expect(container.querySelector('.memory-stored-indicators')).toBeNull();
	});

	it('renders nothing when remember tool call is still pending', () => {
		const toolCalls: ToolCallInfo[] = [makeToolCall({ status: 'running' })];
		const { container } = render(MemoryStoredIndicator, { props: { toolCalls } });
		expect(container.querySelector('.memory-stored-indicators')).toBeNull();
	});

	it('renders pill for completed remember tool call', () => {
		const toolCalls: ToolCallInfo[] = [makeToolCall()];
		render(MemoryStoredIndicator, { props: { toolCalls } });
		expect(screen.getByText('Remembered')).toBeTruthy();
		expect(screen.getByText(/User prefers dark mode/)).toBeTruthy();
	});

	it('shows category badge when present', () => {
		const toolCalls: ToolCallInfo[] = [makeToolCall()];
		render(MemoryStoredIndicator, { props: { toolCalls } });
		expect(screen.getByText('preference')).toBeTruthy();
	});

	it('handles multiple remember calls', () => {
		const toolCalls: ToolCallInfo[] = [
			makeToolCall({
				index: 0,
				id: 'tc-1',
				result: JSON.stringify({
					status: 'stored',
					id: 'f1',
					fact: 'First fact',
					category: 'general'
				})
			}),
			makeToolCall({
				index: 1,
				id: 'tc-2',
				result: JSON.stringify({
					status: 'stored',
					id: 'f2',
					fact: 'Second fact',
					category: 'general'
				})
			})
		];
		render(MemoryStoredIndicator, { props: { toolCalls } });
		const pills = screen.getAllByText('Remembered');
		expect(pills).toHaveLength(2);
	});

	it('truncates long facts in collapsed state', () => {
		const longFact = 'A'.repeat(80);
		const toolCalls: ToolCallInfo[] = [
			makeToolCall({
				result: JSON.stringify({ status: 'stored', id: 'f1', fact: longFact, category: 'general' })
			})
		];
		render(MemoryStoredIndicator, { props: { toolCalls } });
		expect(screen.getByText(/\.\.\.$/)).toBeTruthy();
	});

	it('skips tool calls with malformed result', () => {
		const toolCalls: ToolCallInfo[] = [makeToolCall({ result: 'not-json' })];
		const { container } = render(MemoryStoredIndicator, { props: { toolCalls } });
		expect(container.querySelector('.memory-stored-indicators')).toBeNull();
	});

	it('skips tool calls with failed result status', () => {
		const toolCalls: ToolCallInfo[] = [
			makeToolCall({
				result: JSON.stringify({ status: 'limit_reached' })
			})
		];
		const { container } = render(MemoryStoredIndicator, { props: { toolCalls } });
		expect(container.querySelector('.memory-stored-indicators')).toBeNull();
	});

	it('skips tool calls without result', () => {
		const toolCalls: ToolCallInfo[] = [makeToolCall({ result: undefined })];
		const { container } = render(MemoryStoredIndicator, { props: { toolCalls } });
		expect(container.querySelector('.memory-stored-indicators')).toBeNull();
	});

	it('has accessible role and label', () => {
		const toolCalls: ToolCallInfo[] = [makeToolCall()];
		render(MemoryStoredIndicator, { props: { toolCalls } });
		const region = screen.getByRole('status');
		expect(region).toBeTruthy();
		expect(region.getAttribute('aria-label')).toBe('Memory updates');
	});
});
