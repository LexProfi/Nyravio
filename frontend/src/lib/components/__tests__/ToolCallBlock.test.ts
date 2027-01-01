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

vi.mock('#lib/api/client.ts', () => ({ fetchImageUrl: vi.fn(async () => 'blob:sample') }));
describe('tool outcomes', () => {
	it.each(['pending', 'running', 'completed'] as const)(
		'omits technical details and clocks when %s',
		(status) => {
			const { container } = render(ToolCallBlock, {
				toolCall: makeTool({ status, result: 'private result' })
			});
			expect(container.textContent?.trim()).toBe('');
			expect(container.querySelector('button,pre,.elapsed-time')).toBeNull();
		}
	);
	it('retains safe failure notices without raw error, input or result', () => {
		const { container } = render(ToolCallBlock, {
			toolCall: makeTool({ status: 'failed', error: 'SQL secret', result: 'token' })
		});
		expect(screen.getByRole('alert').textContent).toContain('could not be completed');
		expect(container.textContent).not.toMatch(/query|SQL|token|search_web/);
	});
	it('preserves actionable memory failures', () => {
		render(ToolCallBlock, {
			toolCall: makeTool({
				name: 'remember',
				status: 'failed',
				result: 'Error: memory:quota_exceeded'
			})
		});
		expect(screen.getByText('Memory limit reached')).toBeTruthy();
	});
	it('preserves the approval fallback when the request has not arrived', () => {
		render(ToolCallBlock, { toolCall: makeTool({ status: 'awaiting_approval' }) });
		expect(screen.getByText('Awaiting approval…')).toBeTruthy();
	});
	it('masks pending image calls and exposes no inert actions or tool arguments', () => {
		const { container } = render(ToolCallBlock, {
			toolCall: makeTool({ name: 'generate_image', status: 'running' })
		});
		expect(container.querySelector('.image-placeholder.loading')).toBeTruthy();
		expect(container.querySelector('button, img, pre')).toBeNull();
		expect(container.textContent).not.toContain('generate_image');
	});
	it('explains missing results without exposing error payloads', () => {
		render(ToolCallBlock, {
			toolCall: makeTool({
				name: 'generate_image',
				status: 'failed',
				error: 'UNKNOWN: internal detail'
			})
		});
		expect(screen.getByRole('alert').textContent).toBe('Image outcome unknown. Charges may apply.');
	});
	it('keeps generated images visible without a call card', async () => {
		const result = JSON.stringify({
			status: 'success',
			imageCount: 1,
			images: [
				{ imageId: 'image', url: 'image', mimeType: 'image/png', width: 1, height: 1, byteSize: 10 }
			]
		});
		const { container } = render(ToolCallBlock, {
			toolCall: makeTool({ name: 'generate_image', result })
		});
		expect(await screen.findByRole('img')).toBeTruthy();
		expect(container.querySelector('pre')).toBeNull();
	});
});

describe('compact external action summary', () => {
	it('uses structured outcomes once each without disclosing raw results', async () => {
		const { actionSummary } = await import('#lib/chat/activity.ts');
		const activity = [
			'declined',
			'cancelled',
			'skipped',
			'skipped',
			'expired',
			'failed',
			'unknown',
			'completed'
		].map((outcome) => ({ operation: 'action', outcome, round: 1, durationMs: null, found: 0 }));
		expect(
			actionSummary([makeTool({ name: 'Lab::add', status: 'failed', result: 'private' })], {
				activity,
				web: [],
				rounds: [],
				limited: false
			})
		).toBe('Declined · Cancelled · Skipped × 2 · Approval expired · Failed · Outcome unknown');
	});
	it('separates historical results and retains uncertainty', async () => {
		const { actionSummary } = await import('#lib/chat/activity.ts');
		const calls = [
			'Denied: Tool execution was cancelled',
			'Denied: Sequence cancelled before execution',
			'Error: UNKNOWN: private'
		].map((result) => makeTool({ name: 'personal::Lab::add', status: 'failed', result }));
		expect(actionSummary(calls)).toBe('Cancelled · Skipped · Outcome unknown');
	});
});
