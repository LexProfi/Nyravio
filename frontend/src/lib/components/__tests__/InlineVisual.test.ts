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
import { it, expect, vi } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/svelte';
import ChatMessage from '../ChatMessage.svelte';

const { draw, destroy, diagram } = vi.hoisted(() => {
	const destroy = vi.fn();
	return {
		destroy,
		draw: vi.fn(async () => ({ destroy })),
		diagram: vi.fn(async () => ({ svg: '<svg></svg>', error: null }))
	};
});
vi.mock('#lib/artifact/chart-service.ts', () => ({ createChart: draw }));
vi.mock('#lib/artifact/diagram-service.ts', () => ({
	renderDiagram: diagram,
	updateMermaidTheme: vi.fn()
}));

it('creates a renderer only after closure and keeps it when later text streams', async () => {
	const update = (streamingContent: string) => ({ isStreaming: true, streamingContent });
	const start = 'Before\n```chart\n{"kind":"line","series":[{"values":[1,2]}]}\n';
	const view = render(ChatMessage, update(start));
	for (const suffix of ['`', '``']) await view.rerender(update(start + suffix));
	expect(draw).not.toHaveBeenCalled();
	const closed = start + '```\n```mermaid\nflowchart LR\nA-->B\n```\n';
	await view.rerender(update(closed));
	await waitFor(() => expect(diagram).toHaveBeenCalledTimes(1));
	for (let n = 0; n < 20; n++) await view.rerender(update(closed + 'After ' + n));
	expect(draw).toHaveBeenCalledTimes(1);
	expect(diagram).toHaveBeenCalledTimes(1);
	await fireEvent.click(screen.getAllByText('Source')[0]);
	expect(view.container.querySelector('pre')?.textContent).toContain('values');
	expect(view.container.querySelector('[aria-label="Open in Canvas"]')).toBeNull();
	view.unmount();
	expect(destroy).toHaveBeenCalledTimes(1);
});
it('keeps user examples, unfinished responses and search hits accessible as code', async () => {
	const source = '```mermaid\ngraph TD; Alpha-->Beta\n';
	const message = {
		id: 'item',
		threadId: 'thread',
		role: 'user' as const,
		content: source + '```',
		createdAt: new Date().toISOString()
	};
	const view = render(ChatMessage, { message });
	expect(view.container.querySelector('.code-block')).toBeTruthy();
	await view.rerender({ message: { ...message, role: 'assistant', content: source } });
	expect(view.container.querySelector('.code-block')).toBeTruthy();
	await view.rerender({ message: { ...message, role: 'assistant' }, searchQuery: 'Alpha' });
	expect(view.container.querySelector('.code-block')).toBeTruthy();
});

it('retains CSV and the JSON source when the chart engine fails', async () => {
	draw.mockRejectedValueOnce(new Error('Canvas initialization failed'));
	const code = JSON.stringify({ kind: 'line', series: [{ name: 'Orders', values: [0, null, 8] }] });
	const view = render(ChatMessage, {
		message: {
			id: 'chart',
			threadId: 'thread',
			role: 'assistant',
			content: '```chart\n' + code + '\n```',
			createdAt: new Date().toISOString()
		}
	});
	await waitFor(() =>
		expect(view.container.querySelector('[aria-label="CSV preview"]')?.textContent).toBe(
			'Label,Orders\n1,0\n2,\n3,8'
		)
	);
	expect(screen.getByRole('button', { name: 'Copy data' }).hasAttribute('disabled')).toBe(false);
	await fireEvent.click(screen.getByRole('button', { name: 'JSON' }));
	expect(view.container.querySelector('pre')?.textContent).toBe(code);
	expect(screen.getByRole('button', { name: 'Copy source' }).hasAttribute('disabled')).toBe(false);
});
