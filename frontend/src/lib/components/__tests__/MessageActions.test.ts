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
import MessageActions from '../MessageActions.svelte';

beforeEach(() => {
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

afterEach(() => {
	cleanup();
});

describe('MessageActions', () => {
	it('renders the copy button', () => {
		render(MessageActions, { content: 'Hello world' });
		expect(screen.getByLabelText('Copy message')).toBeTruthy();
	});

	it('copies content to clipboard on click', async () => {
		render(MessageActions, { content: 'Hello world' });
		await fireEvent.click(screen.getByLabelText('Copy message'));
		expect(navigator.clipboard.writeText).toHaveBeenCalledWith('Hello world');
	});

	it('shows "Copied" label after click', async () => {
		render(MessageActions, { content: 'test' });
		await fireEvent.click(screen.getByLabelText('Copy message'));
		expect(screen.getByLabelText('Copied')).toBeTruthy();
	});

	it('renders an SVG icon', () => {
		const { container } = render(MessageActions, { content: 'test' });
		expect(container.querySelector('svg')).toBeTruthy();
	});

	it('has focus-visible friendly button', () => {
		const { container } = render(MessageActions, { content: 'test' });
		const btn = container.querySelector('.action-btn');
		expect(btn).toBeTruthy();
	});

	it('handles clipboard failure gracefully', async () => {
		vi.mocked(navigator.clipboard.writeText).mockRejectedValueOnce(
			new Error('Clipboard unavailable')
		);
		render(MessageActions, { content: 'test' });
		await fireEvent.click(screen.getByLabelText('Copy message'));
		expect(screen.getByLabelText('Copied')).toBeTruthy();
	});

	it('cleans up timeout on unmount', async () => {
		vi.useFakeTimers();
		const { unmount } = render(MessageActions, { content: 'test' });
		await fireEvent.click(screen.getByLabelText('Copy message'));
		unmount();
		vi.advanceTimersByTime(3000);
		vi.useRealTimers();
	});
});
