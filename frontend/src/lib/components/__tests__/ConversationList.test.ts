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
import { render, screen, cleanup } from '@testing-library/svelte';
import ConversationList from '../ConversationList.svelte';

const threads = [
	{
		id: 't1',
		title: 'Pinned chat',
		createdAt: '2026-01-01T00:00:00Z',
		updatedAt: '2026-01-02T00:00:00Z',
		pinned: true,
		archived: false,
		projectId: null
	},
	{
		id: 't2',
		title: 'Regular chat',
		createdAt: '2026-01-01T00:00:00Z',
		updatedAt: '2026-01-01T01:00:00Z',
		pinned: false,
		archived: false,
		projectId: null
	},
	{
		id: 't3',
		title: 'Another chat',
		createdAt: '2026-01-01T00:00:00Z',
		updatedAt: '2026-01-01T00:30:00Z',
		pinned: false,
		archived: false,
		projectId: null
	}
];

vi.mock('#lib/chat/store.svelte.ts', () => ({
	chatStore: {
		get threads() {
			return threads;
		},
		get isLoadingThreads() {
			return false;
		},
		renameThread: vi.fn(),
		togglePinThread: vi.fn(),
		archiveThread: vi.fn(),
		deleteThread: vi.fn()
	}
}));

beforeEach(() => {
	vi.clearAllMocks();
});

afterEach(() => {
	cleanup();
});

describe('ConversationList', () => {
	it('does not render inline search input', () => {
		render(ConversationList, { onselect: vi.fn() });
		expect(screen.queryByLabelText('Search conversations')).toBeNull();
	});

	it('renders thread titles', () => {
		render(ConversationList, { onselect: vi.fn() });
		expect(screen.getByText('Pinned chat')).toBeTruthy();
		expect(screen.getByText('Regular chat')).toBeTruthy();
		expect(screen.getByText('Another chat')).toBeTruthy();
	});

	it('shows Pinned section header when pinned threads exist', () => {
		render(ConversationList, { onselect: vi.fn() });
		expect(screen.getByText('Pinned')).toBeTruthy();
	});

	it('shows date group header for unpinned threads', () => {
		render(ConversationList, { onselect: vi.fn() });
		expect(screen.getByText('Older')).toBeTruthy();
	});
});
