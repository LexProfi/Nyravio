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
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: {
		get active() {
			return true;
		}
	}
}));

import ConversationGroup from '../ConversationGroup.svelte';

afterEach(() => {
	cleanup();
});

describe('ConversationGroup', () => {
	it('renders label text', () => {
		render(ConversationGroup, { label: 'Today', count: 3 });
		expect(screen.getByText('Today')).toBeTruthy();
	});

	it('renders count', () => {
		render(ConversationGroup, { label: 'Yesterday', count: 5 });
		expect(screen.getByText('5')).toBeTruthy();
	});

	it('has aria-expanded=true by default', () => {
		const { container } = render(ConversationGroup, { label: 'Today', count: 2 });
		const button = container.querySelector('.group-header');
		expect(button?.getAttribute('aria-expanded')).toBe('true');
	});

	it('collapses on click and sets aria-expanded=false', async () => {
		const { container } = render(ConversationGroup, { label: 'Today', count: 2 });
		const button = container.querySelector('.group-header') as HTMLElement;
		await fireEvent.click(button);
		expect(button.getAttribute('aria-expanded')).toBe('false');
	});

	it('toggles on Enter key', async () => {
		const { container } = render(ConversationGroup, { label: 'Today', count: 1 });
		const button = container.querySelector('.group-header') as HTMLElement;
		await fireEvent.keyDown(button, { key: 'Enter' });
		expect(button.getAttribute('aria-expanded')).toBe('false');
	});
});
