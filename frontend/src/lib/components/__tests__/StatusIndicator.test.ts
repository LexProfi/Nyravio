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
import { render, screen, cleanup } from '@testing-library/svelte';
import GenerationMask from '../GenerationMask.svelte';
import StatusIndicator from '../StatusIndicator.svelte';
import type { ToolCallInfo, ToolCallStatus } from '#lib/chat/types.ts';

function tc(name: string, status: ToolCallStatus): ToolCallInfo {
	return { index: 0, id: 'tc-1', name, arguments: '{}', status, startedAt: Date.now() - 500 };
}

afterEach(() => {
	cleanup();
	vi.useRealTimers();
});

describe('GenerationMask', () => {
	it('announces a saved preview load without allocating a canvas', () => {
		render(GenerationMask, { label: 'Loading version', loading: true });
		const status = screen.getByRole('status');
		expect(status.textContent).toContain('Loading version');
		expect(status.querySelector('canvas')).toBeNull();
	});
});

import { actionLabel, elapsedTime } from '#lib/chat/activity.ts';
import { tick } from 'svelte';

it.each([
	['read_skill', 'Loading guidance'],
	['web_search', 'Searching the web'],
	['search_memory', 'Searching memory'],
	['remember', 'Saving to memory'],
	['forget', 'Updating memory'],
	['search_conversations', 'Searching conversations'],
	['read_conversation', 'Reading conversation'],
	['read_artifact', 'Reading document'],
	['file_search', 'Searching files'],
	['search_knowledge', 'Searching knowledge base'],
	['retrieval', 'Searching knowledge base'],
	['execute_code', 'Running code'],
	['code_execution', 'Running code'],
	['image_generation', 'Generating image'],
	['generate_image', 'Generating image'],
	['personal::Calendar::read_events', 'Using Calendar'],
	['Docs::lookup', 'Using Docs'],
	['personal::secret', 'Running an action'],
	['id_123', 'Running an action'],
	['<img>::lookup', 'Running an action']
])('presents %s without exposing internal detail', (name, label) =>
	expect(actionLabel(name)).toBe(label)
);
it('times execution from start, replaces actions and cleans up the single clock', async () => {
	vi.useFakeTimers();
	const start = Date.now();
	const call = { ...tc('read_skill', 'running'), startedAt: start };
	const props = { phase: 'tools' as const, startedAt: start, toolCalls: [call] };
	const view = render(StatusIndicator, props);
	await vi.advanceTimersByTimeAsync(150);
	await tick();
	expect(screen.queryByRole('status')).toBeNull();
	await vi.advanceTimersByTimeAsync(50);
	await tick();
	expect(screen.getByRole('status').textContent).toContain('Loading guidance');
	expect(screen.getByText('0s').getAttribute('aria-live')).toBe('off');
	await vi.advanceTimersByTimeAsync(67800);
	await tick();
	expect(screen.getByText('1m 08s')).toBeTruthy();
	const next = tc('web_search', 'running');
	await view.rerender({ ...props, toolCalls: [next, tc('file_search', 'pending')] });
	expect(screen.getByText('Searching the web…')).toBeTruthy();
	expect(screen.getByText('0s')).toBeTruthy();
	await view.rerender({ ...props, toolCalls: [call, next, tc('file_search', 'running')] });
	expect(screen.getAllByRole('status')).toHaveLength(1);
	expect(screen.getByText('Running 3 actions…')).toBeTruthy();
	expect(screen.getByText('1m 08s')).toBeTruthy();
	expect(vi.getTimerCount()).toBe(1);
	await view.rerender({ ...props, phase: 'idle' });
	expect(vi.getTimerCount()).toBe(0);
	expect(screen.queryByRole('status')).toBeNull();
	expect(elapsedTime(-1)).toBe('0s');
});
it('does not flash a fast call or announce pending work as execution', async () => {
	vi.useFakeTimers();
	const props = {
		phase: 'tools' as const,
		startedAt: Date.now(),
		toolCalls: [tc('file_search', 'pending')]
	};
	const view = render(StatusIndicator, props);
	expect(screen.queryByText(/Searching files/)).toBeNull();
	await view.rerender({
		...props,
		toolCalls: [{ ...tc('file_search', 'running'), startedAt: Date.now() }]
	});
	await vi.advanceTimersByTimeAsync(100);
	await view.rerender({
		...props,
		toolCalls: [{ ...tc('file_search', 'completed'), completedAt: Date.now() }]
	});
	expect(screen.queryByRole('status')).toBeNull();
	await vi.advanceTimersByTimeAsync(200);
	await tick();
	expect(screen.getByText(/Waiting for the next/)).toBeTruthy();
	view.unmount();
	expect(vi.getTimerCount()).toBe(0);
});
