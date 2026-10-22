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

vi.mock('#lib/api/client.ts', () => ({
	api: {
		get: vi.fn(),
		post: vi.fn(),
		put: vi.fn(),
		delete: vi.fn()
	}
}));

import { api } from '#lib/api/client.ts';
import {
	listPersonalToolServers,
	getPersonalToolServer,
	createPersonalToolServer,
	updatePersonalToolServer,
	deletePersonalToolServer,
	verifyPersonalToolServer,
	discoverPersonalToolServerTools
} from '../api.ts';

const mockGet = api.get as ReturnType<typeof vi.fn>;
const mockPost = api.post as ReturnType<typeof vi.fn>;
const mockPut = api.put as ReturnType<typeof vi.fn>;
const mockDelete = api.delete as ReturnType<typeof vi.fn>;

beforeEach(() => {
	vi.clearAllMocks();
});

describe('personal tool server api', () => {
	it('listPersonalToolServers calls GET /api/user/tool-servers', async () => {
		mockGet.mockResolvedValue([]);
		const result = await listPersonalToolServers();
		expect(mockGet).toHaveBeenCalledWith('/api/user/tool-servers');
		expect(result).toEqual([]);
	});

	it('getPersonalToolServer calls GET with id', async () => {
		const server = { id: 's1', displayName: 'Test' };
		mockGet.mockResolvedValue(server);
		const result = await getPersonalToolServer('s1');
		expect(mockGet).toHaveBeenCalledWith('/api/user/tool-servers/s1');
		expect(result).toEqual(server);
	});

	it('createPersonalToolServer posts to base', async () => {
		const req = {
			displayName: 'My Server',
			protocol: 'STRUCTURED' as const,
			endpoint: 'https://example.com/mcp',
			authStrategy: 'NONE' as const,
			enabled: true
		};
		const created = { id: 's2', ...req };
		mockPost.mockResolvedValue(created);
		const result = await createPersonalToolServer(req);
		expect(mockPost).toHaveBeenCalledWith('/api/user/tool-servers', req);
		expect(result.id).toBe('s2');
	});

	it('updatePersonalToolServer puts to id', async () => {
		const req = {
			displayName: 'Updated',
			protocol: 'STRUCTURED' as const,
			endpoint: 'https://example.com/mcp',
			authStrategy: 'BEARER_TOKEN' as const,
			enabled: true
		};
		const updated = { id: 's1', ...req };
		mockPut.mockResolvedValue(updated);
		const result = await updatePersonalToolServer('s1', req);
		expect(mockPut).toHaveBeenCalledWith('/api/user/tool-servers/s1', req);
		expect(result.displayName).toBe('Updated');
	});

	it('deletePersonalToolServer calls DELETE with id', async () => {
		mockDelete.mockResolvedValue(undefined);
		await deletePersonalToolServer('s1');
		expect(mockDelete).toHaveBeenCalledWith('/api/user/tool-servers/s1');
	});

	it('verifyPersonalToolServer posts to id/verify', async () => {
		const verifyData = {
			success: true,
			toolCount: 3,
			responseTimeMs: 42,
			tools: [],
			serverName: 'Test',
			serverVersion: '1.0',
			errorMessage: null
		};
		mockPost.mockResolvedValue(verifyData);
		const result = await verifyPersonalToolServer('s1');
		expect(mockPost).toHaveBeenCalledWith('/api/user/tool-servers/s1/verify');
		expect(result.success).toBe(true);
	});

	it('discoverPersonalToolServerTools posts to id/discover', async () => {
		const discovery = {
			serverId: 's1',
			serverName: 'Test',
			tools: [{ name: 'tool1', description: 'desc', inputSchema: null }]
		};
		mockPost.mockResolvedValue(discovery);
		const result = await discoverPersonalToolServerTools('s1');
		expect(mockPost).toHaveBeenCalledWith('/api/user/tool-servers/s1/discover');
		expect(result.tools.length).toBe(1);
	});

	it('encodes special characters in id', async () => {
		mockGet.mockResolvedValue({ id: 'a/b' });
		await getPersonalToolServer('a/b');
		expect(mockGet).toHaveBeenCalledWith('/api/user/tool-servers/a%2Fb');
	});
});
