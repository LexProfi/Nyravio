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

import type { RecentEntry } from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const RECENT_KEY = 'nyravio:palette-recent';
const HISTORY_KEY = 'nyravio:palette-history';
const MAX_RECENT = 10;
const MAX_HISTORY = 10;

let recentItems: RecentEntry[] = $state([]);
let searchHistory: string[] = $state([]);
let initialized = false;

function loadFromStorage<T>(key: string, fallback: T): T {
	if (typeof localStorage === 'undefined') return fallback;
	try {
		const raw = localStorage.getItem(key);
		if (raw === null) return fallback;
		return JSON.parse(raw) as T;
	} catch {
		return fallback;
	}
}

function saveToStorage(key: string, value: unknown): void {
	if (typeof localStorage === 'undefined') return;
	try {
		localStorage.setItem(key, JSON.stringify(value));
	} catch {
		// quota exceeded — silent
	}
}

function initialize(): void {
	if (initialized || typeof window === 'undefined') return;
	initialized = true;
	recentItems = loadFromStorage<RecentEntry[]>(RECENT_KEY, []);
	searchHistory = loadFromStorage<string[]>(HISTORY_KEY, []);
}

function addRecent(entry: Omit<RecentEntry, 'timestamp'>): void {
	const now = Date.now();
	recentItems = [
		{ ...entry, timestamp: now },
		...recentItems.filter((r) => r.id !== entry.id)
	].slice(0, MAX_RECENT);
	saveToStorage(RECENT_KEY, recentItems);
}

function addSearchQuery(query: string): void {
	const trimmed = query.trim();
	if (trimmed.length === 0) return;
	searchHistory = [trimmed, ...searchHistory.filter((q) => q !== trimmed)].slice(0, MAX_HISTORY);
	saveToStorage(HISTORY_KEY, searchHistory);
}

function clearRecent(): void {
	recentItems = [];
	saveToStorage(RECENT_KEY, recentItems);
}

function clearHistory(): void {
	searchHistory = [];
	saveToStorage(HISTORY_KEY, searchHistory);
}

function clearOnLogout(): void {
	recentItems = [];
	searchHistory = [];
	initialized = false;
	if (typeof localStorage !== 'undefined') {
		localStorage.removeItem(RECENT_KEY);
		localStorage.removeItem(HISTORY_KEY);
	}
}

registerSessionStore(clearOnLogout);

export const paletteHistoryStore = {
	get recentItems(): readonly RecentEntry[] {
		return recentItems;
	},
	get searchHistory(): readonly string[] {
		return searchHistory;
	},
	initialize,
	addRecent,
	addSearchQuery,
	clearRecent,
	clearHistory,
	clearOnLogout
};
