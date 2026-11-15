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
import { render, cleanup } from '@testing-library/svelte';
import AriaAnnouncer from '../AriaAnnouncer.svelte';

vi.mock('#lib/chat/store.svelte.ts', () => ({
	chatStore: {
		isStreaming: false,
		streamingThinking: '',
		streamingToolCalls: [],
		streamingError: null,
		pendingApprovals: [],
		messages: [],
		activeThreadId: null,
		threads: [],
		streamStoppedByUser: false
	}
}));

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
