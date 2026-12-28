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

import { searchConversations } from './api.ts';
import type { ConversationSearchResult, SearchHistoryEntry } from './types.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const STORAGE_KEY = 'nyravio:search-history';
const MAX_HISTORY = 10;
const MIN_QUERY_LENGTH = 2;

let isOpen = $state(false);
let query = $state('');
let results = $state<ConversationSearchResult[]>([]);
let total = $state(0);
let isLoading = $state(false);
let error = $state<string | null>(null);
let projectFilter = $state<string | null>(null);
let selectedIndex = $state(0);
let searchHistory = $state<SearchHistoryEntry[]>([]);

let requestId = 0;

function invalidateResults(pending = false) {
	requestId++;
	results = [];
	total = 0;
	selectedIndex = 0;
	error = null;
	isLoading = pending;
}

function loadHistory(): SearchHistoryEntry[] {
	try {
		const raw = localStorage.getItem(STORAGE_KEY);
		if (!raw) return [];
		const parsed = JSON.parse(raw);
		if (!Array.isArray(parsed)) return [];
		return parsed.filter(
			(e: unknown) =>
				typeof e === 'object' &&
				e !== null &&
				'query' in e &&
				typeof (e as SearchHistoryEntry).query === 'string' &&
				'timestamp' in e &&
				typeof (e as SearchHistoryEntry).timestamp === 'number'
		) as SearchHistoryEntry[];
	} catch {
		return [];
	}
}

function persistHistory(entries: SearchHistoryEntry[]): void {
	try {
		localStorage.setItem(STORAGE_KEY, JSON.stringify(entries));
	} catch {
		// non-fatal
	}
}

export const searchStore = {
	get isOpen() {
		return isOpen;
	},
	get query() {
		return query;
	},
	get results() {
		return results;
	},
	get total() {
		return total;
	},
	get isLoading() {
		return isLoading;
	},
	get error() {
		return error;
	},
	get projectFilter() {
		return projectFilter;
	},
	get selectedIndex() {
		return selectedIndex;
	},
	get searchHistory() {
		return searchHistory;
	},

	open() {
		isOpen = true;
		query = '';
		projectFilter = null;
		invalidateResults();
		searchHistory = loadHistory();
	},

	close() {
		isOpen = false;
		query = '';
		projectFilter = null;
		invalidateResults();
	},

	setQuery(q: string) {
		query = q;
		invalidateResults(q.trim().length >= MIN_QUERY_LENGTH);
	},

	async executeSearch() {
		const trimmed = query.trim();
		if (trimmed.length < MIN_QUERY_LENGTH) {
			results = [];
			total = 0;
			isLoading = false;
			error = null;
			return;
		}

		const guard = authService.createSessionGuard();
		const currentId = ++requestId;
		isLoading = true;
		error = null;

		try {
			const response = await searchConversations({
				q: trimmed,
				projectId: projectFilter
			});
			if (currentId !== requestId) return;
			if (!guard.isValid()) return;
			results = response.results;
			total = response.total;
			selectedIndex = 0;
		} catch (e) {
			if (currentId !== requestId) return;
			if (!guard.isValid()) return;
			results = [];
			total = 0;
			error = e instanceof Error ? e.message : 'Search failed';
		} finally {
			if (currentId === requestId && guard.isValid()) {
				isLoading = false;
			}
		}
	},

	setProjectFilter(id: string | null) {
		projectFilter = id;
		invalidateResults();
		if (query.trim().length >= MIN_QUERY_LENGTH) {
			this.executeSearch();
		}
	},

	selectNext() {
		if (results.length === 0) return;
		selectedIndex = (selectedIndex + 1) % results.length;
	},

	selectPrev() {
		if (results.length === 0) return;
		selectedIndex = (selectedIndex - 1 + results.length) % results.length;
	},

	addToHistory(q: string) {
		const trimmed = q.trim();
		if (!trimmed) return;
		const filtered = searchHistory.filter((e) => e.query !== trimmed);
		const entry: SearchHistoryEntry = { query: trimmed, timestamp: Date.now() };
		const updated = [entry, ...filtered].slice(0, MAX_HISTORY);
		searchHistory = updated;
		persistHistory(updated);
	},

	removeHistoryEntry(q: string) {
		const updated = searchHistory.filter((e) => e.query !== q);
		searchHistory = updated;
		persistHistory(updated);
	},

	clearHistory() {
		searchHistory = [];
		try {
			localStorage.removeItem(STORAGE_KEY);
		} catch {
			// non-fatal
		}
	},

	initialize() {
		searchHistory = loadHistory();
	},

	clearOnLogout() {
		this.close();
		searchHistory = [];
		try {
			localStorage.removeItem(STORAGE_KEY);
		} catch {
			// non-fatal
		}
	}
};

registerSessionStore(() => searchStore.clearOnLogout());
