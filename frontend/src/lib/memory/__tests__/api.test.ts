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
	listFacts,
	createFact,
	updateFact,
	deleteFact,
	batchForget,
	getStats,
	exportFacts,
	importFacts
} from '../api.ts';

const mockGet = api.get as ReturnType<typeof vi.fn>;
const mockPost = api.post as ReturnType<typeof vi.fn>;
const mockPut = api.put as ReturnType<typeof vi.fn>;
const mockDelete = api.delete as ReturnType<typeof vi.fn>;

beforeEach(() => {
	vi.clearAllMocks();
});

describe('memory api', () => {
	it('listFacts builds correct query params', async () => {
		mockGet.mockResolvedValue({
			content: [],
			totalElements: 0,
			totalPages: 0,
			number: 0,
			size: 20
		});
		await listFacts({ page: 1, size: 10, search: 'hello', category: 'identity' });
		const call = mockGet.mock.calls[0][0] as string;
		expect(call).toContain('/api/memory/facts?');
		expect(call).toContain('page=1');
		expect(call).toContain('size=10');
		expect(call).toContain('search=hello');
		expect(call).toContain('category=identity');
	});

	it('listFacts defaults to page 0 size 20', async () => {
		mockGet.mockResolvedValue({
			content: [],
			totalElements: 0,
			totalPages: 0,
			number: 0,
			size: 20
		});
		await listFacts({});
		const call = mockGet.mock.calls[0][0] as string;
		expect(call).toContain('page=0');
		expect(call).toContain('size=20');
	});

	it('listFacts omits empty search and category', async () => {
		mockGet.mockResolvedValue({
			content: [],
			totalElements: 0,
			totalPages: 0,
			number: 0,
			size: 20
		});
		await listFacts({});
		const call = mockGet.mock.calls[0][0] as string;
		expect(call).not.toContain('search=');
		expect(call).not.toContain('category=');
	});

	it('createFact posts to /api/memory/facts', async () => {
		const fact = { id: '1', content: 'test', category: 'general' };
		mockPost.mockResolvedValue(fact);
		const result = await createFact({ content: 'test', category: 'general' });
		expect(mockPost).toHaveBeenCalledWith('/api/memory/facts', {
			content: 'test',
			category: 'general'
		});
		expect(result).toEqual(fact);
	});

	it('updateFact puts to /api/memory/facts/:id with expectedVersion', async () => {
		const fact = { id: '1', content: 'updated', category: 'identity', version: 2 };
		mockPut.mockResolvedValue(fact);
		const result = await updateFact('1', {
			content: 'updated',
			category: 'identity',
			expectedVersion: 1
		});
		expect(mockPut).toHaveBeenCalledWith('/api/memory/facts/1', {
			content: 'updated',
			category: 'identity',
			expectedVersion: 1
		});
		expect(result).toEqual(fact);
	});

	it('deleteFact calls DELETE /api/memory/facts/:id with expectedVersion', async () => {
		mockDelete.mockResolvedValue(undefined);
		await deleteFact('abc', 3);
		expect(mockDelete).toHaveBeenCalledWith('/api/memory/facts/abc?expectedVersion=3');
	});

	it('batchForget posts ids to batch-forget endpoint', async () => {
		mockPost.mockResolvedValue({ forgotten: 3 });
		const result = await batchForget(['a', 'b', 'c']);
		expect(mockPost).toHaveBeenCalledWith('/api/memory/facts/batch-forget', ['a', 'b', 'c']);
		expect(result.forgotten).toBe(3);
	});

	it('getStats calls GET /api/memory/stats', async () => {
		const stats = { totalFacts: 10, maxFacts: 500, categoryCounts: { general: 5 } };
		mockGet.mockResolvedValue(stats);
		const result = await getStats();
		expect(mockGet).toHaveBeenCalledWith('/api/memory/stats');
		expect(result).toEqual(stats);
	});

	it('exportFacts calls GET /api/memory/export', async () => {
		const data = { version: 1, tenantId: 't1', exportedAt: '2026-01-01', totalFacts: 5, facts: [] };
		mockGet.mockResolvedValue(data);
		const result = await exportFacts();
		expect(mockGet).toHaveBeenCalledWith('/api/memory/export');
		expect(result.totalFacts).toBe(5);
	});

	it('importFacts posts to /api/memory/import', async () => {
		mockPost.mockResolvedValue({
			totalInFile: 12,
			imported: 10,
			skipped: 2,
			skippedDuplicate: 2,
			skippedResurrection: 0,
			skippedProjectDenied: 0,
			skippedQuotaExceeded: 0,
			skippedValidation: 0,
			formatVersion: 2,
			message: 'ok'
		});
		const result = await importFacts({
			version: 1,
			facts: []
		});
		expect(mockPost).toHaveBeenCalledWith(
			'/api/memory/import',
			expect.objectContaining({ version: 1 })
		);
		expect(result.imported).toBe(10);
	});
});
