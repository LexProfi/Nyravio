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

import { describe, it, expect, beforeEach } from 'vitest';
import { paletteHistoryStore } from '../history.svelte';

describe('paletteHistoryStore', () => {
	beforeEach(() => {
		paletteHistoryStore.clearOnLogout();
		localStorage.clear();
		paletteHistoryStore.initialize();
	});

	describe('recent items', () => {
		it('starts with empty recent items', () => {
			expect(paletteHistoryStore.recentItems).toEqual([]);
		});

		it('adds a recent item', () => {
			paletteHistoryStore.addRecent({ type: 'command', id: 'cmd-1', label: 'Test Command' });
			expect(paletteHistoryStore.recentItems).toHaveLength(1);
			expect(paletteHistoryStore.recentItems[0].id).toBe('cmd-1');
			expect(paletteHistoryStore.recentItems[0].label).toBe('Test Command');
			expect(paletteHistoryStore.recentItems[0].type).toBe('command');
			expect(paletteHistoryStore.recentItems[0].timestamp).toBeGreaterThan(0);
		});

		it('deduplicates by id, keeping the most recent', () => {
			paletteHistoryStore.addRecent({ type: 'command', id: 'cmd-1', label: 'First' });
			paletteHistoryStore.addRecent({ type: 'command', id: 'cmd-2', label: 'Second' });
			paletteHistoryStore.addRecent({ type: 'command', id: 'cmd-1', label: 'First Updated' });
			expect(paletteHistoryStore.recentItems).toHaveLength(2);
			expect(paletteHistoryStore.recentItems[0].id).toBe('cmd-1');
			expect(paletteHistoryStore.recentItems[0].label).toBe('First Updated');
		});

		it('caps at 10 items', () => {
			for (let i = 0; i < 15; i++) {
				paletteHistoryStore.addRecent({ type: 'command', id: `cmd-${i}`, label: `Cmd ${i}` });
			}
			expect(paletteHistoryStore.recentItems).toHaveLength(10);
			expect(paletteHistoryStore.recentItems[0].id).toBe('cmd-14');
		});

		it('persists to localStorage', () => {
			paletteHistoryStore.addRecent({ type: 'command', id: 'cmd-1', label: 'Persisted' });
			const stored = localStorage.getItem('nyravio:palette-recent');
			expect(stored).not.toBeNull();
			const parsed = JSON.parse(stored!);
			expect(parsed).toHaveLength(1);
			expect(parsed[0].id).toBe('cmd-1');
		});

		it('restores from localStorage on initialize', () => {
			const entry = { type: 'command', id: 'cmd-1', label: 'Saved', timestamp: Date.now() };
			localStorage.setItem('nyravio:palette-recent', JSON.stringify([entry]));
			paletteHistoryStore.clearOnLogout();
			localStorage.setItem('nyravio:palette-recent', JSON.stringify([entry]));
			paletteHistoryStore.initialize();
			expect(paletteHistoryStore.recentItems).toHaveLength(1);
			expect(paletteHistoryStore.recentItems[0].id).toBe('cmd-1');
		});

		it('clears recent items', () => {
			paletteHistoryStore.addRecent({ type: 'command', id: 'cmd-1', label: 'Gone' });
			paletteHistoryStore.clearRecent();
			expect(paletteHistoryStore.recentItems).toEqual([]);
		});
	});

	describe('search history', () => {
		it('starts with empty search history', () => {
			expect(paletteHistoryStore.searchHistory).toEqual([]);
		});

		it('adds a search query', () => {
			paletteHistoryStore.addSearchQuery('test query');
			expect(paletteHistoryStore.searchHistory).toEqual(['test query']);
		});

		it('deduplicates queries, keeping most recent first', () => {
			paletteHistoryStore.addSearchQuery('alpha');
			paletteHistoryStore.addSearchQuery('beta');
			paletteHistoryStore.addSearchQuery('alpha');
			expect(paletteHistoryStore.searchHistory).toEqual(['alpha', 'beta']);
		});

		it('ignores empty or whitespace-only queries', () => {
			paletteHistoryStore.addSearchQuery('');
			paletteHistoryStore.addSearchQuery('   ');
			expect(paletteHistoryStore.searchHistory).toEqual([]);
		});

		it('caps at 10 queries', () => {
			for (let i = 0; i < 15; i++) {
				paletteHistoryStore.addSearchQuery(`query-${i}`);
			}
			expect(paletteHistoryStore.searchHistory).toHaveLength(10);
			expect(paletteHistoryStore.searchHistory[0]).toBe('query-14');
		});

		it('persists to localStorage', () => {
			paletteHistoryStore.addSearchQuery('saved query');
			const stored = localStorage.getItem('nyravio:palette-history');
			expect(stored).not.toBeNull();
			expect(JSON.parse(stored!)).toEqual(['saved query']);
		});

		it('restores from localStorage on initialize', () => {
			localStorage.setItem('nyravio:palette-history', JSON.stringify(['persisted']));
			paletteHistoryStore.clearOnLogout();
			localStorage.setItem('nyravio:palette-history', JSON.stringify(['persisted']));
			paletteHistoryStore.initialize();
			expect(paletteHistoryStore.searchHistory).toEqual(['persisted']);
		});

		it('clears search history', () => {
			paletteHistoryStore.addSearchQuery('gone');
			paletteHistoryStore.clearHistory();
			expect(paletteHistoryStore.searchHistory).toEqual([]);
		});
	});

	describe('clearOnLogout', () => {
		it('clears all data and localStorage', () => {
			paletteHistoryStore.addRecent({ type: 'command', id: 'cmd-1', label: 'R' });
			paletteHistoryStore.addSearchQuery('q');
			paletteHistoryStore.clearOnLogout();
			expect(paletteHistoryStore.recentItems).toEqual([]);
			expect(paletteHistoryStore.searchHistory).toEqual([]);
			expect(localStorage.getItem('nyravio:palette-recent')).toBeNull();
			expect(localStorage.getItem('nyravio:palette-history')).toBeNull();
		});
	});
});
