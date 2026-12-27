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
import { describe, it, expect, afterEach } from 'vitest';
import { render, screen, cleanup } from '@testing-library/svelte';
import GenerationMask from '../GenerationMask.svelte';
import StatusIndicator from '../StatusIndicator.svelte';
import type { ToolCallInfo, ToolCallStatus } from '#lib/chat/types.ts';

function tc(name: string, status: ToolCallStatus): ToolCallInfo {
	return { index: 0, id: 'tc-1', name, arguments: '{}', status, startedAt: Date.now() };
}

afterEach(() => {
	cleanup();
});

describe('GenerationMask', () => {
	it('announces a saved preview load without allocating a canvas', () => {
		render(GenerationMask, { label: 'Loading version', loading: true });
		const status = screen.getByRole('status');
		expect(status.textContent).toContain('Loading version');
		expect(status.querySelector('canvas')).toBeNull();
	});
});

describe('StatusIndicator', () => {
	it('retains a compact, accessible status for image generation without WebGL', () => {
		render(StatusIndicator, { toolCalls: [tc('image_generation', 'running')], isStreaming: true });
		const status = screen.getByRole('status');
		expect(status.textContent).toContain('Generating image');
		expect(status.classList.contains('compact')).toBe(true);
		expect(status.querySelector('canvas')).toBeNull();
	});

	it('renders nothing when not streaming', () => {
		render(StatusIndicator, {
			toolCalls: [tc('web_search', 'running')],
			isStreaming: false
		});
		expect(screen.queryByRole('status')).toBeNull();
	});

	it('renders nothing when no active tool calls', () => {
		render(StatusIndicator, {
			toolCalls: [tc('web_search', 'completed')],
			isStreaming: true
		});
		expect(screen.queryByRole('status')).toBeNull();
	});

	it('renders nothing when no tool calls', () => {
		render(StatusIndicator, {
			toolCalls: [],
			isStreaming: true
		});
		expect(screen.queryByRole('status')).toBeNull();
	});

	it('shows "Searching the web..." for web_search tool', () => {
		render(StatusIndicator, {
			toolCalls: [tc('web_search', 'running')],
			isStreaming: true
		});
		expect(screen.getByText('Searching the web...')).toBeTruthy();
	});

	it('shows "Running code..." for code_execution tool', () => {
		render(StatusIndicator, {
			toolCalls: [tc('code_execution', 'running')],
			isStreaming: true
		});
		expect(screen.getByText('Running code...')).toBeTruthy();
	});

	it('shows generic label for unknown tool', () => {
		render(StatusIndicator, {
			toolCalls: [tc('custom_tool', 'running')],
			isStreaming: true
		});
		expect(screen.getByText('Using custom_tool...')).toBeTruthy();
	});

	it('does not claim pending calls have started', () => {
		render(StatusIndicator, {
			toolCalls: [tc('file_search', 'pending')],
			isStreaming: true
		});
		expect(screen.queryByText('Searching files...')).toBeNull();
		cleanup();
		render(StatusIndicator, {
			toolCalls: [tc('file_search', 'running'), tc('next', 'pending')],
			isStreaming: true
		});
		expect(screen.getByText('Searching files...')).toBeTruthy();
	});

	it('strips personal:: prefix from tool name', () => {
		render(StatusIndicator, {
			toolCalls: [tc('personal::my_tool', 'running')],
			isStreaming: true
		});
		expect(screen.getByText('Using my_tool...')).toBeTruthy();
	});
});
