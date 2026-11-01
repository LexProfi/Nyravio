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
	},
	getApiBaseUrl: vi.fn(() => ''),
	getAuthHeaders: vi.fn(() => ({
		'Content-Type': 'application/json',
		'X-Requested-With': 'Nyravio'
	})),
	attemptRefresh: vi.fn()
}));

import { api } from '#lib/api/client.ts';
import {
	listCorpora,
	listCorporaAdmin,
	getCorpus,
	createCorpus,
	updateCorpus,
	deleteCorpus,
	toggleEnabled,
	listCorpusFiles,
	getFileStatus,
	reingestFile,
	deleteCorpusFile,
	searchCorpus,
	listFileChunks,
	getKnowledgeSources
} from '../api.ts';

const mockedApi = vi.mocked(api);

beforeEach(() => {
	vi.clearAllMocks();
});

describe('corpus API', () => {
	it('listCorpora builds query params with all options', async () => {
		mockedApi.get.mockResolvedValueOnce({
			content: [],
			totalElements: 0,
			totalPages: 0,
			number: 0,
			size: 20
		});

		await listCorpora({
			page: 2,
			size: 10,
			scope: 'USER_PRIVATE',
			search: 'test',
			projectId: 'proj-1'
		});

		const url = mockedApi.get.mock.calls[0][0];
		expect(url).toContain('/api/corpora?');
		expect(url).toContain('page=2');
		expect(url).toContain('size=10');
		expect(url).toContain('scope=USER_PRIVATE');
		expect(url).toContain('search=test');
		expect(url).toContain('projectId=proj-1');
	});

	it('listCorporaAdmin builds correct admin URL with search', async () => {
		mockedApi.get.mockResolvedValueOnce({
			content: [],
			totalElements: 0,
			totalPages: 0,
			number: 0,
			size: 20
		});

		await listCorporaAdmin({ page: 1, size: 10, search: 'docs' });

		const url = mockedApi.get.mock.calls[0][0];
		expect(url).toContain('/api/corpora/admin?');
		expect(url).toContain('page=1');
		expect(url).toContain('size=10');
		expect(url).toContain('search=docs');
	});

	it('listCorporaAdmin omits empty search', async () => {
		mockedApi.get.mockResolvedValueOnce({
			content: [],
			totalElements: 0,
			totalPages: 0,
			number: 0,
			size: 20
		});

		await listCorporaAdmin({ page: 0 });

		const url = mockedApi.get.mock.calls[0][0];
		expect(url).toContain('/api/corpora/admin?');
		expect(url).not.toContain('search=');
	});

	it('listCorpora omits empty scope and search', async () => {
		mockedApi.get.mockResolvedValueOnce({
			content: [],
			totalElements: 0,
			totalPages: 0,
			number: 0,
			size: 20
		});

		await listCorpora({ page: 0, size: 20 });

		const url = mockedApi.get.mock.calls[0][0];
		expect(url).not.toContain('scope=');
		expect(url).not.toContain('search=');
	});

	it('getCorpus calls correct path', async () => {
		mockedApi.get.mockResolvedValueOnce({ id: 'c-1' });

		await getCorpus('c-1');

		expect(mockedApi.get).toHaveBeenCalledWith('/api/corpora/c-1');
	});

	it('createCorpus posts to correct path', async () => {
		const req = { name: 'My corpus', scope: 'USER_PRIVATE' as const };
		mockedApi.post.mockResolvedValueOnce({ id: 'c-new', ...req });

		await createCorpus(req);

		expect(mockedApi.post).toHaveBeenCalledWith('/api/corpora', req);
	});

	it('updateCorpus puts to correct path', async () => {
		const req = { name: 'Updated' };
		mockedApi.put.mockResolvedValueOnce({ id: 'c-1', ...req });

		await updateCorpus('c-1', req);

		expect(mockedApi.put).toHaveBeenCalledWith('/api/corpora/c-1', req);
	});

	it('deleteCorpus deletes correct path', async () => {
		mockedApi.delete.mockResolvedValueOnce(undefined);

		await deleteCorpus('c-1');

		expect(mockedApi.delete).toHaveBeenCalledWith('/api/corpora/c-1');
	});

	it('toggleEnabled puts with enabled body', async () => {
		mockedApi.put.mockResolvedValueOnce({ enabled: true });

		await toggleEnabled('c-1', true);

		expect(mockedApi.put).toHaveBeenCalledWith('/api/corpora/c-1/enabled', { enabled: true });
	});

	it('listCorpusFiles builds paginated query', async () => {
		mockedApi.get.mockResolvedValueOnce({
			content: [],
			totalElements: 0,
			totalPages: 0,
			number: 0,
			size: 20
		});

		await listCorpusFiles('c-1', { page: 1, size: 10 });

		const url = mockedApi.get.mock.calls[0][0];
		expect(url).toContain('/api/corpora/c-1/files?');
		expect(url).toContain('page=1');
		expect(url).toContain('size=10');
	});

	it('getFileStatus calls correct path', async () => {
		mockedApi.get.mockResolvedValueOnce({ fileId: 'f-1', ingestionStatus: 'INDEXED' });

		await getFileStatus('c-1', 'f-1');

		expect(mockedApi.get).toHaveBeenCalledWith('/api/corpora/c-1/files/f-1/status');
	});

	it('reingestFile calls correct path', async () => {
		mockedApi.post.mockResolvedValueOnce(undefined);

		await reingestFile('c-1', 'f-1');

		expect(mockedApi.post).toHaveBeenCalledWith('/api/corpora/c-1/files/f-1/reingest');
	});

	it('deleteCorpusFile calls DELETE with correct URL', async () => {
		mockedApi.delete.mockResolvedValueOnce(undefined);

		await deleteCorpusFile('c-1', 'f-1');

		expect(mockedApi.delete).toHaveBeenCalledWith('/api/corpora/c-1/files/f-1');
	});

	it('searchCorpus builds correct URL with query params', async () => {
		mockedApi.get.mockResolvedValueOnce({ hits: [], total: 0, query: 'test' });

		await searchCorpus('c-1', { q: 'test', maxResults: 5 });

		const url = mockedApi.get.mock.calls[0][0];
		expect(url).toContain('/api/corpora/c-1/search?');
		expect(url).toContain('q=test');
		expect(url).toContain('maxResults=5');
	});

	it('listFileChunks builds paginated URL', async () => {
		mockedApi.get.mockResolvedValueOnce({
			content: [],
			totalElements: 0,
			totalPages: 0,
			number: 0,
			size: 20
		});

		await listFileChunks('c-1', 'f-1', { page: 2, size: 10 });

		const url = mockedApi.get.mock.calls[0][0];
		expect(url).toContain('/api/corpora/c-1/files/f-1/chunks?');
		expect(url).toContain('page=2');
		expect(url).toContain('size=10');
	});

	it('getKnowledgeSources builds URL with projectId', async () => {
		mockedApi.get.mockResolvedValueOnce([]);

		await getKnowledgeSources({ projectId: 'proj-1' });

		const url = mockedApi.get.mock.calls[0][0];
		expect(url).toBe('/api/corpora/knowledge-sources?projectId=proj-1');
	});

	it('getKnowledgeSources builds URL without projectId', async () => {
		mockedApi.get.mockResolvedValueOnce([]);

		await getKnowledgeSources({});

		const url = mockedApi.get.mock.calls[0][0];
		expect(url).toBe('/api/corpora/knowledge-sources');
	});
});
