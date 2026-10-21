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
import ConversationItem from '../ConversationItem.svelte';

afterEach(() => {
	cleanup();
});

const baseThread = {
	id: 't1',
	title: 'My conversation',
	createdAt: '2026-01-01T00:00:00Z',
	updatedAt: '2026-01-01T01:00:00Z',
	pinned: false,
	archived: false,
	projectId: null
};

describe('ConversationItem', () => {
	it('renders thread title', () => {
		render(ConversationItem, { thread: baseThread, onclick: vi.fn() });
		expect(screen.getByText('My conversation')).toBeTruthy();
	});

	it('renders fallback title for null title', () => {
		render(ConversationItem, { thread: { ...baseThread, title: null }, onclick: vi.fn() });
		expect(screen.getByText('New conversation')).toBeTruthy();
	});

	it('applies active state', () => {
		const { container } = render(ConversationItem, {
			thread: baseThread,
			active: true,
			onclick: vi.fn()
		});
		expect(container.querySelector('.active')).toBeTruthy();
	});

	it('calls onclick when clicked', async () => {
		const onclick = vi.fn();
		render(ConversationItem, { thread: baseThread, onclick });
		await fireEvent.click(screen.getByText('My conversation'));
		expect(onclick).toHaveBeenCalled();
	});

	it('shows kebab button when oncontextmenu provided', () => {
		render(ConversationItem, { thread: baseThread, onclick: vi.fn(), oncontextmenu: vi.fn() });
		expect(screen.getByLabelText(/Thread actions/)).toBeTruthy();
	});

	it('does not show kebab button when oncontextmenu not provided', () => {
		render(ConversationItem, { thread: baseThread, onclick: vi.fn() });
		expect(screen.queryByLabelText(/Thread actions/)).toBeNull();
	});

	it('shows pin indicator when thread is pinned', () => {
		const { container } = render(ConversationItem, {
			thread: { ...baseThread, pinned: true },
			onclick: vi.fn()
		});
		expect(container.querySelector('.pin-icon')).toBeTruthy();
	});

	it('does not show pin indicator for unpinned thread', () => {
		const { container } = render(ConversationItem, { thread: baseThread, onclick: vi.fn() });
		expect(container.querySelector('.pin-icon')).toBeNull();
	});

	it('renders edit input in editing mode', () => {
		render(ConversationItem, {
			thread: baseThread,
			editing: true,
			onclick: vi.fn(),
			onrename: vi.fn(),
			oncanceledit: vi.fn()
		});
		expect(screen.getByLabelText('Rename conversation')).toBeTruthy();
	});

	it('calls oncanceledit on Escape during edit', async () => {
		const oncanceledit = vi.fn();
		render(ConversationItem, {
			thread: baseThread,
			editing: true,
			onclick: vi.fn(),
			onrename: vi.fn(),
			oncanceledit
		});
		const input = screen.getByLabelText('Rename conversation');
		await fireEvent.keyDown(input, { key: 'Escape' });
		expect(oncanceledit).toHaveBeenCalledOnce();
	});

	it('renders relative timestamp', () => {
		const { container } = render(ConversationItem, { thread: baseThread, onclick: vi.fn() });
		const timeEl = container.querySelector('time');
		expect(timeEl).toBeTruthy();
		expect(timeEl?.getAttribute('datetime')).toBe(baseThread.updatedAt);
	});
});
