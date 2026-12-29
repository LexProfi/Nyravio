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
import { render, cleanup } from '@testing-library/svelte';
import AriaAnnouncer from '../AriaAnnouncer.svelte';

import { tick } from 'svelte';
import { chatStore } from '#lib/chat/store.svelte.ts';

vi.mock('#lib/chat/store.svelte.ts', async () => {
	const { fromStore, writable } = await import('svelte/store');
	const values = writable<Record<string, unknown>>({});
	const state = fromStore(values);
	return {
		chatStore: new Proxy(
			{},
			{
				get: (_, key: string) => state.current[key],
				set: (_, key: string, value) => {
					values.update((old) => ({ ...old, [key]: value }));
					return true;
				}
			}
		)
	};
});

function reset() {
	Object.assign(chatStore, {
		isStreaming: false,
		streamingThinking: '',
		streamingToolCalls: [],
		streamingError: null,
		pendingApprovals: [],
		messages: [],
		activeThreadId: 'first',
		threads: [],
		streamStoppedByUser: false
	});
}

beforeEach(reset);
afterEach(() => {
	cleanup();
});

describe('AriaAnnouncer', () => {
	it('renders aria-live regions', () => {
		const { container } = render(AriaAnnouncer);

		const polite = container.querySelector('[aria-live="polite"]');
		const assertive = container.querySelector('[aria-live="assertive"]');

		expect(polite).toBeTruthy();
		expect(assertive).toBeTruthy();
	});

	it('has role=status on polite region', () => {
		const { container } = render(AriaAnnouncer);
		const polite = container.querySelector('[role="status"]');
		expect(polite).toBeTruthy();
	});

	it('has role=alert on assertive region', () => {
		const { container } = render(AriaAnnouncer);
		const alert = container.querySelector('[role="alert"]');
		expect(alert).toBeTruthy();
	});

	it('regions are visually hidden', () => {
		const { container } = render(AriaAnnouncer);
		const regions = container.querySelectorAll('.sr-only');
		expect(regions.length).toBe(2);
	});
});

it.each(['success', 'stop', 'failure', 'disconnect', 'navigation'])(
	'announces only the current terminal outcome for %s',
	async (outcome) => {
		const { container } = render(AriaAnnouncer);
		const polite = () => container.querySelector('[role="status"]')?.textContent?.trim();
		const alert = () => container.querySelector('[role="alert"]')?.textContent?.trim();
		const change = async (patch: Record<string, unknown>) => {
			Object.assign(chatStore, patch);
			await tick();
		};
		await change({ isStreaming: true });
		expect(polite()).toBe('Assistant is responding');
		await change({ streamingThinking: 'Considering' });
		expect(polite()).toBe('Assistant is thinking');
		await change({
			streamingToolCalls: [{ name: 'lookup' }],
			pendingApprovals: [{ toolName: 'lookup' }]
		});
		expect(polite()).not.toContain('lookup');
		expect(alert()).toContain('requires approval');
		const failed = outcome === 'failure' || outcome === 'disconnect';
		if (failed) await change({ streamingError: { message: outcome } });
		await change({
			isStreaming: false,
			streamingThinking: '',
			streamingToolCalls: [],
			pendingApprovals: [],
			streamStoppedByUser: outcome === 'stop',
			activeThreadId: outcome === 'navigation' ? 'second' : 'first'
		});
		expect(polite()).toBe(outcome === 'success' ? 'Response complete' : '');
		expect(alert()).toBe(
			failed ? `Error: ${outcome}` : outcome === 'stop' ? 'Generation stopped' : ''
		);
		await change({ isStreaming: true, streamingError: null, streamStoppedByUser: false });
		expect(alert()).toBe('');
		expect(polite()).toBe('Assistant is responding');
	}
);
