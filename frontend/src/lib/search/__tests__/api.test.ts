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

import { describe, it, expect, vi, beforeEach } from 'vitest';
import { searchConversations, searchThreadMessages } from '../api.ts';

const mockGet = vi.fn();

vi.mock('#lib/api/client.ts', () => ({
	api: {
		get: (...args: unknown[]) => mockGet(...args)
	}
}));

beforeEach(() => {
	vi.clearAllMocks();
});

describe('searchConversations', () => {
	it('builds correct URL with query only', async () => {
		mockGet.mockResolvedValue({ results: [], total: 0, offset: 0, limit: 50 });
		await searchConversations({ q: 'test query' });
		expect(mockGet).toHaveBeenCalledWith('/api/search/conversations?q=test+query');
	});

	it('includes offset and limit when provided', async () => {
		mockGet.mockResolvedValue({ results: [], total: 0, offset: 10, limit: 20 });
		await searchConversations({ q: 'test', offset: 10, limit: 20 });
		const url = mockGet.mock.calls[0][0] as string;
		expect(url).toContain('offset=10');
		expect(url).toContain('limit=20');
	});

	it('includes projectId when provided', async () => {
		mockGet.mockResolvedValue({ results: [], total: 0, offset: 0, limit: 50 });
		await searchConversations({ q: 'test', projectId: 'proj-1' });
		const url = mockGet.mock.calls[0][0] as string;
		expect(url).toContain('projectId=proj-1');
	});

	it('omits projectId when null', async () => {
		mockGet.mockResolvedValue({ results: [], total: 0, offset: 0, limit: 50 });
		await searchConversations({ q: 'test', projectId: null });
		const url = mockGet.mock.calls[0][0] as string;
		expect(url).not.toContain('projectId');
	});

	it('omits offset when zero', async () => {
		mockGet.mockResolvedValue({ results: [], total: 0, offset: 0, limit: 50 });
		await searchConversations({ q: 'test', offset: 0 });
		const url = mockGet.mock.calls[0][0] as string;
		expect(url).not.toContain('offset');
	});
});

describe('searchThreadMessages', () => {
	it('builds correct URL with thread ID and query', async () => {
		mockGet.mockResolvedValue([]);
		await searchThreadMessages('thread-1', { q: 'keyword' });
		expect(mockGet).toHaveBeenCalledWith('/api/search/conversations/thread-1/messages?q=keyword');
	});

	it('includes limit when provided', async () => {
		mockGet.mockResolvedValue([]);
		await searchThreadMessages('thread-1', { q: 'keyword', limit: 10 });
		const url = mockGet.mock.calls[0][0] as string;
		expect(url).toContain('limit=10');
	});

	it('encodes thread ID with special characters', async () => {
		mockGet.mockResolvedValue([]);
		await searchThreadMessages('thread/special', { q: 'test' });
		const url = mockGet.mock.calls[0][0] as string;
		expect(url).toContain('thread%2Fspecial');
	});
});
