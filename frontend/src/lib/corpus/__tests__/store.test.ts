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

import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';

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
	attemptRefresh: vi.fn(),
	fetchFileUrl: vi.fn(),
	fetchFileText: vi.fn(),
	downloadFile: vi.fn()
}));

import { api } from '#lib/api/client.ts';
import { corpusStore } from '../store.svelte.ts';

const mockedApi = vi.mocked(api);

function makePage<T>(content: T[], totalElements = content.length, totalPages = 1) {
	return {
		content,
		totalElements,
		totalPages,
		number: 0,
		size: 20
	};
}

function makeCorpusFile(overrides: Record<string, unknown> = {}) {
	return {
		id: 'file-1',
		originalFilename: 'test.pdf',
		fileSize: 1024,
		contentType: 'application/pdf',
		ingestionStatus: 'UPLOADED',
		createdAt: '2026-10-27T10:00:00Z',
		...overrides
	};
}

function makeCorpus(overrides: Record<string, unknown> = {}) {
	return {
		id: 'corpus-1',
		ownerId: 'user-1',
		projectId: null,
		name: 'Test Collection',
		description: 'A test collection',
		scope: 'USER_PRIVATE',
		enabled: true,
		createdAt: '2026-10-27T10:00:00Z',
		updatedAt: '2026-10-27T10:00:00Z',
		fileCount: 0,
		totalSizeBytes: 0,
		chunkCount: 0,
		...overrides
	};
}

describe('corpusStore', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		corpusStore.clearOnLogout();
	});

	it('loads corpora list from API', async () => {
		const corpus = makeCorpus();
		mockedApi.get.mockResolvedValueOnce(makePage([corpus]));

		await corpusStore.loadCorpora();

		expect(mockedApi.get).toHaveBeenCalledWith(expect.stringContaining('/api/corpora?'));
		expect(corpusStore.corpora).toHaveLength(1);
		expect(corpusStore.corpora[0].name).toBe('Test Collection');
		expect(corpusStore.totalElements).toBe(1);
	});

	it('creates corpus and refreshes list', async () => {
		const created = makeCorpus({ name: 'New Collection' });
		mockedApi.post.mockResolvedValueOnce(created);
		mockedApi.get.mockResolvedValueOnce(makePage([created]));

		const result = await corpusStore.createCorpus({
			name: 'New Collection',
			scope: 'USER_PRIVATE'
		});

		expect(result).not.toBeNull();
		expect(result?.name).toBe('New Collection');
		expect(mockedApi.post).toHaveBeenCalledWith(
			'/api/corpora',
			expect.objectContaining({ name: 'New Collection' })
		);
	});

	it('deletes corpus and refreshes list', async () => {
		mockedApi.delete.mockResolvedValueOnce(undefined);
		mockedApi.get.mockResolvedValueOnce(makePage([]));

		const result = await corpusStore.deleteCorpus('corpus-1');

		expect(result).toBe(true);
		expect(mockedApi.delete).toHaveBeenCalledWith('/api/corpora/corpus-1');
	});

	it('filters by scope', async () => {
		mockedApi.get.mockResolvedValueOnce(makePage([]));

		corpusStore.setScopeFilter('TENANT_SHARED');

		await vi.waitFor(() => {
			expect(mockedApi.get).toHaveBeenCalledWith(expect.stringContaining('scope=TENANT_SHARED'));
		});
	});

	it('clearOnLogout resets state', async () => {
		const corpus = makeCorpus();
		mockedApi.get.mockResolvedValueOnce(makePage([corpus]));
		await corpusStore.loadCorpora();

		expect(corpusStore.corpora).toHaveLength(1);

		corpusStore.clearOnLogout();

		expect(corpusStore.corpora).toHaveLength(0);
		expect(corpusStore.totalElements).toBe(0);
		expect(corpusStore.error).toBeNull();
	});

	it('reingestFile calls API and refreshes file list', async () => {
		mockedApi.post.mockResolvedValueOnce(undefined);
		mockedApi.get.mockResolvedValueOnce(makePage([]));

		const result = await corpusStore.reingestFile('corpus-1', 'file-1');

		expect(result).toBe(true);
		expect(mockedApi.post).toHaveBeenCalledWith('/api/corpora/corpus-1/files/file-1/reingest');
		expect(mockedApi.get).toHaveBeenCalledWith(
			expect.stringContaining('/api/corpora/corpus-1/files?')
		);
	});

	it('reingestFile returns false on failure', async () => {
		mockedApi.post.mockRejectedValueOnce(new Error('Server error'));

		const result = await corpusStore.reingestFile('corpus-1', 'file-1');

		expect(result).toBe(false);
	});

	it('deleteFile calls API and refreshes file list', async () => {
		mockedApi.delete.mockResolvedValueOnce(undefined);
		mockedApi.get.mockResolvedValueOnce(makePage([]));

		const result = await corpusStore.deleteFile('corpus-1', 'file-1');

		expect(result).toBe(true);
		expect(mockedApi.delete).toHaveBeenCalledWith('/api/corpora/corpus-1/files/file-1');
		expect(mockedApi.get).toHaveBeenCalledWith(
			expect.stringContaining('/api/corpora/corpus-1/files')
		);
	});

	it('deleteFile returns false on API error', async () => {
		mockedApi.delete.mockRejectedValueOnce(new Error('Server error'));

		const result = await corpusStore.deleteFile('corpus-1', 'file-1');

		expect(result).toBe(false);
	});

	it('setFileSearch filters corpusFiles by filename', async () => {
		const files = [
			makeCorpusFile({ id: 'f-1', originalFilename: 'report.pdf' }),
			makeCorpusFile({ id: 'f-2', originalFilename: 'notes.txt' }),
			makeCorpusFile({ id: 'f-3', originalFilename: 'Report_v2.pdf' })
		];
		mockedApi.get.mockResolvedValueOnce(makePage(files, 3)).mockResolvedValueOnce(makeCorpus());
		await corpusStore.loadCorpusFiles('corpus-1');

		corpusStore.setFileSearch('report');

		expect(corpusStore.filteredCorpusFiles).toHaveLength(2);
		expect(corpusStore.filteredCorpusFiles.map((f) => f.id)).toEqual(['f-1', 'f-3']);
	});

	it('setFileSearch is case-insensitive', async () => {
		const files = [
			makeCorpusFile({ id: 'f-1', originalFilename: 'README.md' }),
			makeCorpusFile({ id: 'f-2', originalFilename: 'data.csv' })
		];
		mockedApi.get.mockResolvedValueOnce(makePage(files, 2)).mockResolvedValueOnce(makeCorpus());
		await corpusStore.loadCorpusFiles('corpus-1');

		corpusStore.setFileSearch('readme');

		expect(corpusStore.filteredCorpusFiles).toHaveLength(1);
		expect(corpusStore.filteredCorpusFiles[0].id).toBe('f-1');
	});

	it('setFileSearch empty returns all files', async () => {
		const files = [
			makeCorpusFile({ id: 'f-1', originalFilename: 'a.pdf' }),
			makeCorpusFile({ id: 'f-2', originalFilename: 'b.txt' })
		];
		mockedApi.get.mockResolvedValueOnce(makePage(files, 2)).mockResolvedValueOnce(makeCorpus());
		await corpusStore.loadCorpusFiles('corpus-1');

		corpusStore.setFileSearch('a');
		expect(corpusStore.filteredCorpusFiles).toHaveLength(1);

		corpusStore.setFileSearch('');
		expect(corpusStore.filteredCorpusFiles).toHaveLength(2);
	});

	it('setFileSearch handles special characters in filenames', async () => {
		const files = [
			makeCorpusFile({ id: 'f-1', originalFilename: 'file [1].pdf' }),
			makeCorpusFile({ id: 'f-2', originalFilename: 'other.pdf' })
		];
		mockedApi.get.mockResolvedValueOnce(makePage(files, 2)).mockResolvedValueOnce(makeCorpus());
		await corpusStore.loadCorpusFiles('corpus-1');

		corpusStore.setFileSearch('[1]');
		expect(corpusStore.filteredCorpusFiles).toHaveLength(1);
		expect(corpusStore.filteredCorpusFiles[0].id).toBe('f-1');
	});

	it('setFileSearch handles unicode characters', async () => {
		const files = [
			makeCorpusFile({ id: 'f-1', originalFilename: '文件.pdf' }),
			makeCorpusFile({ id: 'f-2', originalFilename: 'file.pdf' })
		];
		mockedApi.get.mockResolvedValueOnce(makePage(files, 2)).mockResolvedValueOnce(makeCorpus());
		await corpusStore.loadCorpusFiles('corpus-1');

		corpusStore.setFileSearch('文');
		expect(corpusStore.filteredCorpusFiles).toHaveLength(1);
		expect(corpusStore.filteredCorpusFiles[0].id).toBe('f-1');
	});

	describe('collection refresh', () => {
		beforeEach(() => {
			vi.useFakeTimers();
			mockedApi.get.mockReset();
		});
		afterEach(() => {
			corpusStore.clearOnLogout();
			vi.useRealTimers();
		});
		function page(status: string, pending = false, count = 1) {
			mockedApi.get
				.mockResolvedValueOnce(makePage([makeCorpusFile({ ingestionStatus: status })]))
				.mockResolvedValueOnce(
					makeCorpus({
						hasPendingFiles: pending,
						fileCount: count,
						chunkCount: status === 'INDEXED' ? 3 : 0
					})
				);
		}
		it.each(['INDEXED', 'PARTIALLY_INDEXED', 'FAILED'])(
			'refreshes uploaded files until %s and stops',
			async (status) => {
				page('UPLOADED');
				page('PROCESSING');
				page(status);
				await corpusStore.loadCorpusFiles('corpus-1');
				await vi.advanceTimersByTimeAsync(5000);
				expect(corpusStore.corpusFiles[0].ingestionStatus).toBe('PROCESSING');
				await vi.advanceTimersByTimeAsync(20000);
				expect(corpusStore.corpusFiles[0].ingestionStatus).toBe(status);
				expect(corpusStore.currentCorpus?.chunkCount).toBe(status === 'INDEXED' ? 3 : 0);
				expect(mockedApi.get).toHaveBeenCalledTimes(6);
				expect(vi.getTimerCount()).toBe(0);
			}
		);
		it('recovers from a transient error while progress is on a different page', async () => {
			page('INDEXED', true, 25);
			mockedApi.get.mockRejectedValueOnce(new Error('offline'));
			page('INDEXED', false, 26);
			await corpusStore.loadCorpusFiles('corpus-1');
			await vi.advanceTimersByTimeAsync(20000);
			expect(corpusStore.currentCorpus?.fileCount).toBe(26);
			expect(corpusStore.error).toBeNull();
			expect(mockedApi.get).toHaveBeenCalledTimes(5);
		});
		it('coalesces page changes and cannot publish results after switching collections', async () => {
			const late = Promise.withResolvers<ReturnType<typeof makePage>>();
			mockedApi.get.mockReturnValueOnce(late.promise);
			const first = corpusStore.loadCorpusFiles('old');
			const second = corpusStore.loadCorpusFiles('old', 1);
			expect(mockedApi.get).toHaveBeenCalledTimes(1);
			page('INDEXED');
			await corpusStore.loadCorpusFiles('corpus-1');
			late.resolve(makePage([]));
			await Promise.all([first, second]);
			expect(corpusStore.corpusFiles[0].ingestionStatus).toBe('INDEXED');
			expect(mockedApi.get).toHaveBeenCalledTimes(3);
		});
		it('stops on navigation, logout, and after the retry budget', async () => {
			for (const close of [corpusStore.closeCollection, corpusStore.clearOnLogout]) {
				page('UPLOADED');
				await corpusStore.loadCorpusFiles('corpus-1');
				close();
				expect(vi.getTimerCount()).toBe(0);
			}
			mockedApi.get.mockRejectedValue(new Error('offline'));
			await corpusStore.loadCorpusFiles('corpus-1');
			await vi.advanceTimersByTimeAsync(620000);
			expect(vi.getTimerCount()).toBe(0);
			expect(mockedApi.get).toHaveBeenCalledTimes(125);
			mockedApi.get.mockReset();
		});
	});

	// --- Semantic search tests ---

	it('semanticSearch calls API and updates results', async () => {
		const hit = {
			chunkId: 'ch-1',
			fileId: 'f-1',
			corpusId: 'corpus-1',
			chunkIndex: 0,
			textContent: 'Hello world',
			similarity: 0.85,
			fileName: 'doc.txt'
		};
		mockedApi.get.mockResolvedValueOnce({ hits: [hit], total: 1, query: 'hello' });

		await corpusStore.semanticSearch('corpus-1', 'hello');

		expect(mockedApi.get).toHaveBeenCalledWith(
			expect.stringContaining('/api/corpora/corpus-1/search?')
		);
		expect(corpusStore.searchResults).toHaveLength(1);
		expect(corpusStore.searchResults[0].similarity).toBe(0.85);
		expect(corpusStore.searchTotal).toBe(1);
		expect(corpusStore.isSearching).toBe(false);
	});

	it('semanticSearch adds to recentSearches deduped and capped at 10', async () => {
		for (let i = 0; i < 12; i++) {
			mockedApi.get.mockResolvedValueOnce({ hits: [], total: 0, query: `q${i}` });
			await corpusStore.semanticSearch('corpus-1', `q${i}`);
		}

		expect(corpusStore.recentSearches).toHaveLength(10);
		expect(corpusStore.recentSearches[0]).toBe('q11');

		// Duplicate should move to front, not add
		mockedApi.get.mockResolvedValueOnce({ hits: [], total: 0, query: 'q5' });
		await corpusStore.semanticSearch('corpus-1', 'q5');
		expect(corpusStore.recentSearches[0]).toBe('q5');
		expect(corpusStore.recentSearches).toHaveLength(10);
	});

	it('clearSearch resets search state', async () => {
		mockedApi.get.mockResolvedValueOnce({
			hits: [
				{
					chunkId: 'ch-1',
					fileId: 'f-1',
					corpusId: 'c-1',
					chunkIndex: 0,
					textContent: 'text',
					similarity: 0.7,
					fileName: 'a.txt'
				}
			],
			total: 1,
			query: 'test'
		});
		await corpusStore.semanticSearch('c-1', 'test');
		expect(corpusStore.searchResults).toHaveLength(1);

		corpusStore.clearSearch();

		expect(corpusStore.semanticSearchQuery).toBe('');
		expect(corpusStore.searchResults).toHaveLength(0);
		expect(corpusStore.searchTotal).toBe(0);
	});

	it('semanticSearch with empty query clears results', async () => {
		mockedApi.get.mockResolvedValueOnce({
			hits: [
				{
					chunkId: 'ch-1',
					fileId: 'f-1',
					corpusId: 'c-1',
					chunkIndex: 0,
					textContent: 'text',
					similarity: 0.7,
					fileName: 'a.txt'
				}
			],
			total: 1,
			query: 'test'
		});
		await corpusStore.semanticSearch('c-1', 'test');

		await corpusStore.semanticSearch('c-1', '   ');

		expect(corpusStore.searchResults).toHaveLength(0);
		expect(corpusStore.semanticSearchQuery).toBe('');
	});

	// --- Chunk tests ---

	it('loadChunks calls API and updates chunk state', async () => {
		const chunk = {
			id: 'chunk-1',
			chunkIndex: 0,
			textContent: 'First paragraph',
			charLength: 15
		};
		mockedApi.get.mockResolvedValueOnce(makePage([chunk], 1));

		await corpusStore.loadChunks('corpus-1', 'file-1');

		expect(mockedApi.get).toHaveBeenCalledWith(
			expect.stringContaining('/api/corpora/corpus-1/files/file-1/chunks?')
		);
		expect(corpusStore.chunks).toHaveLength(1);
		expect(corpusStore.chunks[0].textContent).toBe('First paragraph');
		expect(corpusStore.chunkTotal).toBe(1);
	});

	it('clearChunks resets chunk state', async () => {
		const chunk = {
			id: 'chunk-1',
			chunkIndex: 0,
			textContent: 'Text',
			charLength: 4
		};
		mockedApi.get.mockResolvedValueOnce(makePage([chunk], 1));
		await corpusStore.loadChunks('corpus-1', 'file-1');

		corpusStore.clearChunks();

		expect(corpusStore.chunks).toHaveLength(0);
		expect(corpusStore.chunkTotal).toBe(0);
	});

	it('clearOnLogout resets semantic search and chunk state', async () => {
		mockedApi.get.mockResolvedValueOnce({ hits: [], total: 0, query: 'q' });
		await corpusStore.semanticSearch('c-1', 'q');

		const chunk = {
			id: 'chunk-1',
			chunkIndex: 0,
			textContent: 'Text',
			charLength: 4
		};
		mockedApi.get.mockResolvedValueOnce(makePage([chunk], 1));
		await corpusStore.loadChunks('c-1', 'f-1');

		corpusStore.clearOnLogout();

		expect(corpusStore.semanticSearchQuery).toBe('');
		expect(corpusStore.searchResults).toHaveLength(0);
		expect(corpusStore.chunks).toHaveLength(0);
		expect(corpusStore.chunkTotal).toBe(0);
	});

	// --- Two-group layout tests ---

	it('loadPersonalCorpora calls API with scope USER_PRIVATE', async () => {
		const corpus = makeCorpus({ scope: 'USER_PRIVATE' });
		mockedApi.get.mockResolvedValueOnce(makePage([corpus]));

		await corpusStore.loadPersonalCorpora();

		expect(mockedApi.get).toHaveBeenCalledWith(expect.stringContaining('scope=USER_PRIVATE'));
		expect(corpusStore.personalCorpora).toHaveLength(1);
		expect(corpusStore.personalTotalElements).toBe(1);
	});

	it('loadOrgCorpora calls API with scope TENANT_SHARED', async () => {
		const corpus = makeCorpus({ scope: 'TENANT_SHARED' });
		mockedApi.get.mockResolvedValueOnce(makePage([corpus]));

		await corpusStore.loadOrgCorpora();

		expect(mockedApi.get).toHaveBeenCalledWith(expect.stringContaining('scope=TENANT_SHARED'));
		expect(corpusStore.orgCorpora).toHaveLength(1);
		expect(corpusStore.orgTotalElements).toBe(1);
	});

	it('setSearch dispatches to both personal and org groups', async () => {
		mockedApi.get.mockResolvedValue(makePage([]));

		corpusStore.setSearch('test query');

		await vi.waitFor(() => {
			const calls = mockedApi.get.mock.calls.map((c) => c[0] as string);
			const personalCall = calls.find(
				(u) => u.includes('scope=USER_PRIVATE') && u.includes('search=test')
			);
			const orgCall = calls.find(
				(u) => u.includes('scope=TENANT_SHARED') && u.includes('search=test')
			);
			expect(personalCall).toBeDefined();
			expect(orgCall).toBeDefined();
		});
	});

	it('createCorpus refreshes personal group', async () => {
		const created = makeCorpus({ name: 'New' });
		mockedApi.post.mockResolvedValueOnce(created);
		// loadCorpora + loadPersonalCorpora both fire
		mockedApi.get.mockResolvedValue(makePage([created]));

		await corpusStore.createCorpus({ name: 'New', scope: 'USER_PRIVATE' });

		const calls = mockedApi.get.mock.calls.map((c) => c[0] as string);
		const personalCall = calls.find((u) => u.includes('scope=USER_PRIVATE'));
		expect(personalCall).toBeDefined();
	});

	it('deleteCorpus refreshes both groups', async () => {
		mockedApi.delete.mockResolvedValueOnce(undefined);
		mockedApi.get.mockResolvedValue(makePage([]));

		await corpusStore.deleteCorpus('corpus-1');

		const calls = mockedApi.get.mock.calls.map((c) => c[0] as string);
		const personalCall = calls.find((u) => u.includes('scope=USER_PRIVATE'));
		const orgCall = calls.find((u) => u.includes('scope=TENANT_SHARED'));
		expect(personalCall).toBeDefined();
		expect(orgCall).toBeDefined();
	});

	it('clearOnLogout resets two-group state', async () => {
		const corpus = makeCorpus({ scope: 'USER_PRIVATE' });
		mockedApi.get.mockResolvedValueOnce(makePage([corpus]));
		await corpusStore.loadPersonalCorpora();
		expect(corpusStore.personalCorpora).toHaveLength(1);

		corpusStore.clearOnLogout();

		expect(corpusStore.personalCorpora).toHaveLength(0);
		expect(corpusStore.personalTotalElements).toBe(0);
		expect(corpusStore.orgCorpora).toHaveLength(0);
		expect(corpusStore.orgTotalElements).toBe(0);
		expect(corpusStore.isLoadingPersonal).toBe(false);
		expect(corpusStore.isLoadingOrg).toBe(false);
	});

	// --- Knowledge sources tests ---

	it('loadKnowledgeSources calls API and updates state', async () => {
		const sources = [
			{ id: 'ks-1', name: 'Shared KB', scope: 'TENANT_SHARED', enabled: true },
			{ id: 'ks-2', name: 'My Notes', scope: 'USER_PRIVATE', enabled: true }
		];
		mockedApi.get.mockResolvedValueOnce(sources);

		await corpusStore.loadKnowledgeSources();

		expect(mockedApi.get).toHaveBeenCalledWith(
			expect.stringContaining('/api/corpora/knowledge-sources')
		);
		expect(corpusStore.knowledgeSources).toHaveLength(2);
		expect(corpusStore.knowledgeSources[0].name).toBe('Shared KB');
	});

	it('loadKnowledgeSources passes projectId when provided', async () => {
		mockedApi.get.mockResolvedValueOnce([]);

		await corpusStore.loadKnowledgeSources('proj-42');

		const url = mockedApi.get.mock.calls[0][0] as string;
		expect(url).toContain('projectId=proj-42');
	});

	it('loadKnowledgeSources caches by projectId key', async () => {
		const sources = [{ id: 'ks-1', name: 'KB', scope: 'TENANT_SHARED', enabled: true }];
		mockedApi.get.mockResolvedValueOnce(sources);

		await corpusStore.loadKnowledgeSources('proj-1');
		expect(mockedApi.get).toHaveBeenCalledTimes(1);

		// Second call with same projectId should skip API
		await corpusStore.loadKnowledgeSources('proj-1');
		expect(mockedApi.get).toHaveBeenCalledTimes(1);
	});

	it('loadKnowledgeSources re-fetches on different projectId', async () => {
		mockedApi.get.mockResolvedValueOnce([
			{ id: 'ks-1', name: 'KB1', scope: 'TENANT_SHARED', enabled: true }
		]);
		await corpusStore.loadKnowledgeSources('proj-1');

		mockedApi.get.mockResolvedValueOnce([
			{ id: 'ks-2', name: 'KB2', scope: 'PROJECT_PRIVATE', enabled: true }
		]);
		await corpusStore.loadKnowledgeSources('proj-2');

		expect(mockedApi.get).toHaveBeenCalledTimes(2);
		expect(corpusStore.knowledgeSources).toHaveLength(1);
		expect(corpusStore.knowledgeSources[0].name).toBe('KB2');
	});

	it('clearKnowledgeSources resets state', async () => {
		const sources = [{ id: 'ks-1', name: 'KB', scope: 'TENANT_SHARED', enabled: true }];
		mockedApi.get.mockResolvedValueOnce(sources);
		await corpusStore.loadKnowledgeSources();

		corpusStore.clearKnowledgeSources();

		expect(corpusStore.knowledgeSources).toHaveLength(0);
		expect(corpusStore.isLoadingKnowledgeSources).toBe(false);
	});

	it('clearOnLogout resets knowledge sources', async () => {
		const sources = [{ id: 'ks-1', name: 'KB', scope: 'TENANT_SHARED', enabled: true }];
		mockedApi.get.mockResolvedValueOnce(sources);
		await corpusStore.loadKnowledgeSources();

		corpusStore.clearOnLogout();

		expect(corpusStore.knowledgeSources).toHaveLength(0);
	});

	it('loadKnowledgeSources handles API error gracefully', async () => {
		mockedApi.get.mockRejectedValueOnce(new Error('Network error'));

		await corpusStore.loadKnowledgeSources('proj-err');

		expect(corpusStore.knowledgeSources).toHaveLength(0);
		expect(corpusStore.isLoadingKnowledgeSources).toBe(false);
	});

	it('loadKnowledgeSources caches empty API response', async () => {
		mockedApi.get.mockResolvedValueOnce([]);

		await corpusStore.loadKnowledgeSources('proj-empty');
		expect(mockedApi.get).toHaveBeenCalledTimes(1);

		// Second call should be cached despite empty result
		await corpusStore.loadKnowledgeSources('proj-empty');
		expect(mockedApi.get).toHaveBeenCalledTimes(1);
	});

	it('loadKnowledgeSources retries after error on same key', async () => {
		mockedApi.get.mockRejectedValueOnce(new Error('Temporary failure'));
		await corpusStore.loadKnowledgeSources('proj-retry');
		expect(corpusStore.knowledgeSources).toHaveLength(0);

		// Cache key was not set on error, so retry should re-fetch
		mockedApi.get.mockResolvedValueOnce([
			{ id: 'ks-1', name: 'KB', scope: 'TENANT_SHARED', enabled: true }
		]);
		await corpusStore.loadKnowledgeSources('proj-retry');
		expect(mockedApi.get).toHaveBeenCalledTimes(2);
		expect(corpusStore.knowledgeSources).toHaveLength(1);
	});
});
