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
		result: 'stored',
		...overrides
	};
}

describe('MemoryStoredIndicator', () => {
	it.each(['no_change', 'conservative_skip', 'ok', undefined])(
		'requires a confirmed change (%s)',
		(result) => {
			const { container } = render(MemoryStoredIndicator, {
				props: { toolCalls: [makeToolCall({ result })] }
			});
			expect(container.querySelector('.memory-stored-indicators')).toBeNull();
		}
	);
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
		expect(screen.queryByText(/User prefers dark mode/)).toBeNull();
	});

	it('does not infer category from arguments', () => {
		const toolCalls: ToolCallInfo[] = [makeToolCall()];
		render(MemoryStoredIndicator, { props: { toolCalls } });
		expect(screen.queryByText('preference')).toBeNull();
	});

	it('handles multiple remember calls', () => {
		const toolCalls: ToolCallInfo[] = [
			makeToolCall({
				index: 0,
				id: 'tc-1',
				arguments: JSON.stringify({ fact: 'First fact' })
			}),
			makeToolCall({
				index: 1,
				id: 'tc-2',
				arguments: JSON.stringify({ fact: 'Second fact' })
			})
		];
		render(MemoryStoredIndicator, { props: { toolCalls } });
		const pills = screen.getAllByText('Remembered');
		expect(pills).toHaveLength(2);
	});

	it('uses only the confirmed outcome and deduplicates replayed results', () => {
		const call = makeToolCall({ arguments: 'malformed' });
		render(MemoryStoredIndicator, { props: { toolCalls: [call, call] } });
		expect(screen.getAllByText('Remembered')).toHaveLength(1);
		expect(screen.queryByText(/malformed/)).toBeNull();
	});

	it('distinguishes confirmed updates and deletions', () => {
		render(MemoryStoredIndicator, {
			props: {
				toolCalls: [
					makeToolCall({ result: 'superseded' }),
					makeToolCall({
						name: 'forget',
						id: 'f',
						arguments: '{"description":"mem:secret"}',
						result: 'forgotten'
					})
				]
			}
		});
		expect(screen.getByText('Updated')).toBeTruthy();
		expect(screen.getByText('Forgotten')).toBeTruthy();
		expect(screen.queryByText(/mem:secret/)).toBeNull();
	});
	it('has accessible role and label', () => {
		const toolCalls: ToolCallInfo[] = [makeToolCall()];
		render(MemoryStoredIndicator, { props: { toolCalls } });
		const region = screen.getByRole('status');
		expect(region).toBeTruthy();
		expect(region.getAttribute('aria-label')).toBe('Memory updates');
	});
});
