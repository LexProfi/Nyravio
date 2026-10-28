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
});
