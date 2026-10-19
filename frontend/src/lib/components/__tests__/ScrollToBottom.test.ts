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
import ScrollToBottom from '../ScrollToBottom.svelte';

afterEach(() => {
	cleanup();
});

describe('ScrollToBottom', () => {
	it('renders nothing when not visible', () => {
		const { container } = render(ScrollToBottom, { visible: false, onclick: vi.fn() });
		expect(container.querySelector('.scroll-pill')).toBeNull();
	});

	it('renders button when visible', () => {
		render(ScrollToBottom, { visible: true, onclick: vi.fn() });
		expect(screen.getByLabelText('Scroll to bottom')).toBeTruthy();
	});

	it('calls onclick when clicked', async () => {
		const onclick = vi.fn();
		render(ScrollToBottom, { visible: true, onclick });
		await fireEvent.click(screen.getByRole('button'));
		expect(onclick).toHaveBeenCalled();
	});

	it('shows unread count label for single message', () => {
		render(ScrollToBottom, { visible: true, unreadCount: 1, onclick: vi.fn() });
		expect(screen.getByText('1 new message')).toBeTruthy();
	});

	it('shows unread count label for multiple messages', () => {
		render(ScrollToBottom, { visible: true, unreadCount: 5, onclick: vi.fn() });
		expect(screen.getByText('5 new messages')).toBeTruthy();
	});

	it('does not show label when unreadCount is 0', () => {
		render(ScrollToBottom, { visible: true, unreadCount: 0, onclick: vi.fn() });
		expect(screen.queryByText(/new message/)).toBeNull();
	});
});
