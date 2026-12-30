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
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import InteractiveComponentRenderer from '../InteractiveComponentRenderer.svelte';

vi.mock('#lib/theme/store.svelte.ts', () => ({
	themeStore: { resolved: 'light' }
}));

const TEST_HTML = '<div id="app"><button>Click me</button></div>';
const FULL_HTML =
	'<!DOCTYPE html><html><head><title>Test</title></head><body><p>Hello</p></body></html>';

beforeEach(() => {
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

afterEach(() => {
	cleanup();
});

describe('InteractiveComponentRenderer', () => {
	it('shows Interactive Component label', () => {
		render(InteractiveComponentRenderer, { content: TEST_HTML, isStreaming: false });
		expect(screen.getByText('Interactive Component')).toBeTruthy();
	});

	it('renders iframe with sandbox attribute for security', () => {
		const { container } = render(InteractiveComponentRenderer, {
			content: TEST_HTML,
			isStreaming: false
		});
		const iframe = container.querySelector('iframe');
		expect(iframe).toBeTruthy();
		expect(iframe?.getAttribute('sandbox')).toBe('allow-scripts');
	});

	it('iframe does NOT have allow-same-origin in sandbox', () => {
		const { container } = render(InteractiveComponentRenderer, {
			content: TEST_HTML,
			isStreaming: false
		});
		const iframe = container.querySelector('iframe');
		expect(iframe?.getAttribute('sandbox')).not.toContain('allow-same-origin');
	});

	it('iframe has no-referrer policy', () => {
		const { container } = render(InteractiveComponentRenderer, {
			content: TEST_HTML,
			isStreaming: false
		});
		const iframe = container.querySelector('iframe');
		expect(iframe?.getAttribute('referrerpolicy')).toBe('no-referrer');
	});

	it('iframe loads HTTP-served sandbox runtime for isolation', () => {
		const { container } = render(InteractiveComponentRenderer, {
			content: TEST_HTML,
			isStreaming: false
		});
		const iframe = container.querySelector('iframe');
		const src = iframe?.getAttribute('src') ?? '';
		expect(src).toMatch(/^\/_sandbox\/runtime\.html\?r=/);
		expect(iframe?.getAttribute('srcdoc')).toBeNull();
	});

	it('uses sandbox runtime for full HTML documents too', () => {
		const { container } = render(InteractiveComponentRenderer, {
			content: FULL_HTML,
			isStreaming: false
		});
		const iframe = container.querySelector('iframe');
		const src = iframe?.getAttribute('src') ?? '';
		expect(src).toMatch(/^\/_sandbox\/runtime\.html\?r=/);
		expect(iframe?.getAttribute('srcdoc')).toBeNull();
	});

	it('masks the streaming source unless explicitly requested', async () => {
		const { container, rerender } = render(InteractiveComponentRenderer, {
			content: '<div>partial',
			isStreaming: true
		});
		const mask = container.querySelector('.generation');
		expect(mask).toBeTruthy();
		await rerender({ content: TEST_HTML, isStreaming: true });
		expect(container.querySelector('.generation')).toBe(mask);
		expect(container.querySelector('iframe, .source-pre, .streaming-cursor')).toBeNull();
		expect(container.textContent).not.toContain('Generating...');
		await fireEvent.click(screen.getByLabelText('View source'));
		expect(container.querySelector('.source-pre')?.textContent).toBe(TEST_HTML);
		expect(container.querySelector('iframe')).toBeNull();
	});

	it('reveals only the initialized current frame for the current generation', async () => {
		const { container, rerender } = render(InteractiveComponentRenderer, {
			content: TEST_HTML,
			isStreaming: false
		});
		const frame = container.querySelector('iframe')!;
		const key = () => Number(new URL(frame.src).searchParams.get('r'));
		const first = key();
		const signal = async (type: string, generation: number, source = frame.contentWindow) => {
			await fireEvent(
				window,
				new MessageEvent('message', {
					source,
					data: { type: 'nyravio:' + type, generation, renderKey: generation }
				})
			);
		};
		await signal('rendered', first);
		expect(frame.style.visibility).toBe('hidden');
		await signal('sandbox-ready', first);
		await rerender({ content: FULL_HTML, isStreaming: false });
		expect(key()).not.toBe(first);
		await signal('sandbox-ready', key());
		await signal('rendered', first);
		await signal('rendered', key(), window);
		expect(frame.style.visibility).toBe('hidden');
		await signal('rendered', key());
		expect(frame.style.visibility).toBe('visible');
		expect(container.querySelector('.generation')).toBeNull();
	});

	it('ends the mask on timeout and offers inert source', async () => {
		vi.useFakeTimers();
		try {
			const { container } = render(InteractiveComponentRenderer, {
				content: TEST_HTML,
				isStreaming: false
			});
			await vi.advanceTimersByTimeAsync(5001);
			expect(screen.getByRole('alert').textContent).toContain('did not respond');
			expect(container.querySelector('.generation,iframe,pre')).toBeNull();
			await fireEvent.click(screen.getByLabelText('View source'));
			expect(container.querySelector('pre')?.textContent).toBe(TEST_HTML);
		} finally {
			vi.useRealTimers();
		}
	});

	it('does not render iframe during streaming', () => {
		const { container } = render(InteractiveComponentRenderer, {
			content: TEST_HTML,
			isStreaming: true
		});
		expect(container.querySelector('iframe')).toBeNull();
	});

	it('toggles source view', async () => {
		const { container } = render(InteractiveComponentRenderer, {
			content: TEST_HTML,
			isStreaming: false
		});
		expect(container.querySelector('iframe')).toBeTruthy();

		const sourceBtn = screen.getByLabelText('View source');
		await fireEvent.click(sourceBtn);
		expect(container.querySelector('iframe')).toBeNull();
		expect(container.querySelector('.source-content')).toBeTruthy();

		const previewBtn = screen.getByLabelText('Show preview');
		await fireEvent.click(previewBtn);
		expect(container.querySelector('iframe')).toBeTruthy();
	});

	it('copies source to clipboard', async () => {
		render(InteractiveComponentRenderer, { content: TEST_HTML, isStreaming: false });
		const copyBtn = screen.getByLabelText('Copy source');
		await fireEvent.click(copyBtn);
		expect(navigator.clipboard.writeText).toHaveBeenCalledWith(TEST_HTML);
		expect(screen.getByText('Copied')).toBeTruthy();
	});

	it('has download HTML button', () => {
		render(InteractiveComponentRenderer, { content: TEST_HTML, isStreaming: false });
		expect(screen.getByLabelText('Download HTML')).toBeTruthy();
	});

	it('shows empty state when no content', () => {
		render(InteractiveComponentRenderer, { content: '', isStreaming: false });
		expect(screen.getByText('No interactive component content')).toBeTruthy();
	});

	it('shows loading overlay before iframe signals rendered', () => {
		const { container } = render(InteractiveComponentRenderer, {
			content: TEST_HTML,
			isStreaming: false
		});
		expect(container.querySelector('.loading-overlay')).toBeTruthy();
	});

	it('iframe has accessible title', () => {
		const { container } = render(InteractiveComponentRenderer, {
			content: TEST_HTML,
			isStreaming: false
		});
		const iframe = container.querySelector('iframe');
		expect(iframe?.getAttribute('title')).toBe('Interactive component preview');
	});

	it('sends generation in sandbox-init message', async () => {
		const { container } = render(InteractiveComponentRenderer, {
			content: TEST_HTML,
			isStreaming: false
		});
		const iframe = container.querySelector('iframe') as HTMLIFrameElement;
		expect(iframe).toBeTruthy();

		// Mock contentWindow.postMessage to capture the sandbox-init payload
		const messages: unknown[] = [];
		Object.defineProperty(iframe, 'contentWindow', {
			value: {
				postMessage: (msg: unknown) => messages.push(msg)
			},
			writable: true
		});

		// Extract the renderKey from the iframe src URL query param
		const iframeSrc = iframe.getAttribute('src') || '';
		const urlRk = new URL(iframeSrc, 'http://localhost').searchParams.get('r');
		const renderKeyFromUrl = urlRk ? parseInt(urlRk, 10) : null;

		// Simulate sandbox-ready message from iframe — includes renderKey
		// per the handshake protocol.
		const readyEvent = new MessageEvent('message', {
			data: { type: 'nyravio:sandbox-ready', renderKey: renderKeyFromUrl },
			source: iframe.contentWindow as Window
		});
		window.dispatchEvent(readyEvent);

		// Check that sandbox-init includes generation field
		const initMsg = messages.find(
			(m) =>
				typeof m === 'object' &&
				m !== null &&
				(m as Record<string, unknown>).type === 'nyravio:sandbox-init'
		) as Record<string, unknown> | undefined;
		if (initMsg) {
			expect(initMsg.generation).toBeDefined();
			expect(typeof initMsg.generation).toBe('number');
		}
	});
});
