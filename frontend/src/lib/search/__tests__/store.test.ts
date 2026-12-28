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
import { searchStore } from '../store.svelte.ts';

const mockSearchConversations = vi.fn();

vi.mock('../api.ts', () => ({
	searchConversations: (...args: unknown[]) => mockSearchConversations(...args)
}));

const mockLocalStorage: Record<string, string> = {};

beforeEach(() => {
	vi.clearAllMocks();
	searchStore.clearOnLogout();

	vi.stubGlobal('localStorage', {
		getItem: vi.fn((key: string) => mockLocalStorage[key] ?? null),
		setItem: vi.fn((key: string, value: string) => {
			mockLocalStorage[key] = value;
		}),
		removeItem: vi.fn((key: string) => {
			delete mockLocalStorage[key];
		})
	});
});

afterEach(() => {
	for (const key of Object.keys(mockLocalStorage)) {
		delete mockLocalStorage[key];
	}
	vi.restoreAllMocks();
});

describe('searchStore', () => {
	it('has correct initial state', () => {
		expect(searchStore.isOpen).toBe(false);
		expect(searchStore.query).toBe('');
		expect(searchStore.results).toEqual([]);
		expect(searchStore.total).toBe(0);
		expect(searchStore.isLoading).toBe(false);
		expect(searchStore.error).toBeNull();
		expect(searchStore.projectFilter).toBeNull();
		expect(searchStore.selectedIndex).toBe(0);
	});

	it('open sets isOpen to true and resets state', () => {
		searchStore.open();
		expect(searchStore.isOpen).toBe(true);
		expect(searchStore.query).toBe('');
		expect(searchStore.results).toEqual([]);
	});

	it('open resets projectFilter from previous session', () => {
		searchStore.setProjectFilter('proj-1');
		expect(searchStore.projectFilter).toBe('proj-1');
		searchStore.open();
		expect(searchStore.projectFilter).toBeNull();
	});

	it('close resets all transient state', () => {
		searchStore.open();
		searchStore.setQuery('test');
		searchStore.close();
		expect(searchStore.isOpen).toBe(false);
		expect(searchStore.query).toBe('');
		expect(searchStore.results).toEqual([]);
	});

	it('setQuery updates query and resets selectedIndex', () => {
		searchStore.setQuery('hello');
		expect(searchStore.query).toBe('hello');
		expect(searchStore.selectedIndex).toBe(0);
	});

	it('executeSearch calls API with current query', async () => {
		mockSearchConversations.mockResolvedValue({
			results: [
				{
					threadId: 't1',
					title: 'Test',
					snippet: 'test snippet',
					score: 0.5,
					projectId: null,
					updatedAt: '2026-01-01T00:00:00Z'
				}
			],
			total: 1,
			offset: 0,
			limit: 50
		});

		searchStore.setQuery('test query');
		await searchStore.executeSearch();

		expect(mockSearchConversations).toHaveBeenCalledWith({
			q: 'test query',
			projectId: null
		});
		expect(searchStore.results).toHaveLength(1);
		expect(searchStore.total).toBe(1);
		expect(searchStore.isLoading).toBe(false);
	});

	it('executeSearch skips short queries', async () => {
		searchStore.setQuery('a');
		await searchStore.executeSearch();
		expect(mockSearchConversations).not.toHaveBeenCalled();
		expect(searchStore.results).toEqual([]);
	});

	it('executeSearch sets error on failure', async () => {
		mockSearchConversations.mockRejectedValue(new Error('Network error'));
		searchStore.setQuery('test query');
		await searchStore.executeSearch();
		expect(searchStore.error).toBe('Network error');
		expect(searchStore.results).toEqual([]);
	});

	it('executeSearch ignores stale responses', async () => {
		let resolveFirst: (v: unknown) => void;
		const firstPromise = new Promise((r) => {
			resolveFirst = r;
		});
		mockSearchConversations.mockReturnValueOnce(firstPromise);
		mockSearchConversations.mockResolvedValueOnce({
			results: [
				{
					threadId: 't2',
					title: 'Second',
					snippet: 's',
					score: 0.5,
					projectId: null,
					updatedAt: '2026-01-01T00:00:00Z'
				}
			],
			total: 1,
			offset: 0,
			limit: 50
		});

		searchStore.setQuery('first query');
		const p1 = searchStore.executeSearch();
		searchStore.setQuery('second query');
		const p2 = searchStore.executeSearch();

		resolveFirst!({
			results: [
				{
					threadId: 't1',
					title: 'First',
					snippet: 's',
					score: 0.5,
					projectId: null,
					updatedAt: '2026-01-01T00:00:00Z'
				}
			],
			total: 1,
			offset: 0,
			limit: 50
		});

		await p1;
		await p2;

		expect(searchStore.results[0].threadId).toBe('t2');
	});

	it('setProjectFilter re-triggers search', async () => {
		mockSearchConversations.mockResolvedValue({
			results: [],
			total: 0,
			offset: 0,
			limit: 50
		});

		searchStore.setQuery('test query');
		await searchStore.executeSearch();
		mockSearchConversations.mockClear();

		searchStore.setProjectFilter('proj-1');
		await vi.waitFor(() => {
			expect(mockSearchConversations).toHaveBeenCalledWith({
				q: 'test query',
				projectId: 'proj-1'
			});
		});
	});

	it('selectNext and selectPrev cycle through results', async () => {
		mockSearchConversations.mockResolvedValue({
			results: [
				{
					threadId: 't1',
					title: 'A',
					snippet: 's',
					score: 0.5,
					projectId: null,
					updatedAt: '2026-01-01T00:00:00Z'
				},
				{
					threadId: 't2',
					title: 'B',
					snippet: 's',
					score: 0.4,
					projectId: null,
					updatedAt: '2026-01-01T00:00:00Z'
				},
				{
					threadId: 't3',
					title: 'C',
					snippet: 's',
					score: 0.3,
					projectId: null,
					updatedAt: '2026-01-01T00:00:00Z'
				}
			],
			total: 3,
			offset: 0,
			limit: 50
		});

		searchStore.setQuery('test');
		await searchStore.executeSearch();

		expect(searchStore.selectedIndex).toBe(0);
		searchStore.selectNext();
		expect(searchStore.selectedIndex).toBe(1);
		searchStore.selectNext();
		expect(searchStore.selectedIndex).toBe(2);
		searchStore.selectNext();
		expect(searchStore.selectedIndex).toBe(0);
		searchStore.selectPrev();
		expect(searchStore.selectedIndex).toBe(2);
	});

	it('selectNext does nothing with empty results', () => {
		searchStore.selectNext();
		expect(searchStore.selectedIndex).toBe(0);
	});
});

describe('search history', () => {
	it('addToHistory stores entry', () => {
		searchStore.addToHistory('test query');
		expect(searchStore.searchHistory).toHaveLength(1);
		expect(searchStore.searchHistory[0].query).toBe('test query');
	});

	it('addToHistory deduplicates and moves to front', () => {
		searchStore.addToHistory('first');
		searchStore.addToHistory('second');
		searchStore.addToHistory('first');
		expect(searchStore.searchHistory).toHaveLength(2);
		expect(searchStore.searchHistory[0].query).toBe('first');
		expect(searchStore.searchHistory[1].query).toBe('second');
	});

	it('addToHistory caps at 10 entries', () => {
		for (let i = 0; i < 15; i++) {
			searchStore.addToHistory(`query ${i}`);
		}
		expect(searchStore.searchHistory).toHaveLength(10);
		expect(searchStore.searchHistory[0].query).toBe('query 14');
	});

	it('addToHistory ignores blank queries', () => {
		searchStore.addToHistory('');
		searchStore.addToHistory('   ');
		expect(searchStore.searchHistory).toHaveLength(0);
	});

	it('removeHistoryEntry removes specific entry', () => {
		searchStore.addToHistory('keep');
		searchStore.addToHistory('remove');
		searchStore.removeHistoryEntry('remove');
		expect(searchStore.searchHistory).toHaveLength(1);
		expect(searchStore.searchHistory[0].query).toBe('keep');
	});

	it('clearHistory removes all entries', () => {
		searchStore.addToHistory('a');
		searchStore.addToHistory('b');
		searchStore.clearHistory();
		expect(searchStore.searchHistory).toHaveLength(0);
	});

	it('addToHistory persists to localStorage', () => {
		searchStore.addToHistory('persisted');
		expect(localStorage.setItem).toHaveBeenCalledWith('nyravio:search-history', expect.any(String));
	});

	it('clearHistory removes from localStorage', () => {
		searchStore.addToHistory('temp');
		searchStore.clearHistory();
		expect(localStorage.removeItem).toHaveBeenCalledWith('nyravio:search-history');
	});

	it('initialize loads from localStorage', () => {
		mockLocalStorage['nyravio:search-history'] = JSON.stringify([
			{ query: 'saved', timestamp: 1000 }
		]);
		searchStore.initialize();
		expect(searchStore.searchHistory).toHaveLength(1);
		expect(searchStore.searchHistory[0].query).toBe('saved');
	});

	it('initialize handles corrupt localStorage gracefully', () => {
		mockLocalStorage['nyravio:search-history'] = 'not valid json{{{';
		searchStore.initialize();
		expect(searchStore.searchHistory).toHaveLength(0);
	});
});

describe('clearOnLogout', () => {
	it('resets all state and clears localStorage', async () => {
		mockSearchConversations.mockResolvedValue({
			results: [
				{
					threadId: 't1',
					title: 'T',
					snippet: 's',
					score: 0.5,
					projectId: null,
					updatedAt: '2026-01-01T00:00:00Z'
				}
			],
			total: 1,
			offset: 0,
			limit: 50
		});

		searchStore.open();
		searchStore.setQuery('test');
		await searchStore.executeSearch();
		searchStore.addToHistory('test');
		searchStore.setProjectFilter('proj-1');

		searchStore.clearOnLogout();

		expect(searchStore.isOpen).toBe(false);
		expect(searchStore.query).toBe('');
		expect(searchStore.results).toEqual([]);
		expect(searchStore.total).toBe(0);
		expect(searchStore.error).toBeNull();
		expect(searchStore.projectFilter).toBeNull();
		expect(searchStore.searchHistory).toHaveLength(0);
		expect(localStorage.removeItem).toHaveBeenCalledWith('nyravio:search-history');
	});
});

it('drops rendered results immediately and rejects a late project response after reopening', async () => {
	searchStore.open();
	searchStore.setQuery('North');
	const north = { threadId: 'north' };
	mockSearchConversations.mockResolvedValueOnce({ results: [north, north], total: 2 });
	await searchStore.executeSearch();
	searchStore.selectNext();
	searchStore.setQuery('South');
	expect(searchStore.results).toEqual([]);
	expect(searchStore.total).toBe(0);
	expect(searchStore.selectedIndex).toBe(0);
	let resolve!: (value: unknown) => void;
	mockSearchConversations.mockImplementationOnce(
		() =>
			new Promise((r) => {
				resolve = r;
			})
	);
	searchStore.setProjectFilter('south');
	searchStore.close();
	searchStore.open();
	searchStore.setQuery('North');
	mockSearchConversations.mockResolvedValueOnce({ results: [north], total: 1 });
	await searchStore.executeSearch();
	resolve({ results: [{ threadId: 'south' }], total: 1 });
	await Promise.resolve();
	expect(searchStore.results).toEqual([north]);
	expect(searchStore.projectFilter).toBeNull();
});
