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
import {
	searchSettings,
	addRecentSearch,
	getRecentSearches,
	clearRecentSearches,
	getTabLabels
} from '../settingsSearch.svelte.ts';

describe('settingsSearch', () => {
	describe('searchSettings', () => {
		it('returns empty array for empty query', () => {
			expect(searchSettings('')).toEqual([]);
			expect(searchSettings('  ')).toEqual([]);
		});

		it('finds settings by label match', () => {
			const results = searchSettings('Verbosity');
			expect(results.length).toBeGreaterThan(0);
			const chatGroup = results.find((g) => g.tab === 'chat');
			expect(chatGroup).toBeTruthy();
			expect(chatGroup!.results.some((r) => r.entry.label === 'Verbosity')).toBe(true);
		});

		it('finds settings by description match', () => {
			const results = searchSettings('syntax highlighting');
			expect(results.length).toBeGreaterThan(0);
			const chatGroup = results.find((g) => g.tab === 'chat');
			expect(chatGroup).toBeTruthy();
			expect(chatGroup!.results.some((r) => r.entry.label === 'Code block theme')).toBe(true);
		});

		it('performs case-insensitive matching', () => {
			const lower = searchSettings('theme');
			const upper = searchSettings('THEME');
			const mixed = searchSettings('Theme');
			expect(lower.length).toBe(upper.length);
			expect(lower.length).toBe(mixed.length);
			expect(lower.length).toBeGreaterThan(0);
		});

		it('matches on section name', () => {
			const results = searchSettings('Chat behavior');
			const chatGroup = results.find((g) => g.tab === 'chat');
			expect(chatGroup).toBeTruthy();
			expect(chatGroup!.results.length).toBeGreaterThanOrEqual(3);
		});

		it('groups results by tab in correct order', () => {
			const results = searchSettings('font');
			const tabOrder = results.map((g) => g.tab);
			const expectedOrder = ['chat', 'accessibility'].filter((t) => tabOrder.includes(t));
			expect(tabOrder).toEqual(expectedOrder);
		});

		it('filters by available tabs when provided', () => {
			const all = searchSettings('font');
			const chatOnly = searchSettings('font', ['chat']);
			expect(chatOnly.length).toBeLessThanOrEqual(all.length);
			expect(chatOnly.every((g) => g.tab === 'chat')).toBe(true);
		});

		it('returns empty for non-matching query', () => {
			const results = searchSettings('xyznonexistent123');
			expect(results).toEqual([]);
		});

		it('highlights matching text in label', () => {
			const results = searchSettings('Verb');
			const chatGroup = results.find((g) => g.tab === 'chat');
			const verbosity = chatGroup!.results.find((r) => r.entry.label === 'Verbosity');
			expect(verbosity).toBeTruthy();
			const highlighted = verbosity!.highlights.label;
			expect(highlighted.some((s) => s.match && s.text === 'Verb')).toBe(true);
			expect(highlighted.some((s) => !s.match && s.text === 'osity')).toBe(true);
		});

		it('matches on tab label', () => {
			const results = searchSettings('Accessibility');
			const accGroup = results.find((g) => g.tab === 'accessibility');
			expect(accGroup).toBeTruthy();
		});
	});

	describe('recentSearches', () => {
		beforeEach(() => {
			clearRecentSearches();
		});

		it('starts empty', () => {
			expect(getRecentSearches()).toEqual([]);
		});

		it('adds a search term', () => {
			addRecentSearch('theme');
			expect(getRecentSearches()).toEqual(['theme']);
		});

		it('most recent comes first', () => {
			addRecentSearch('theme');
			addRecentSearch('font');
			expect(getRecentSearches()).toEqual(['font', 'theme']);
		});

		it('deduplicates entries', () => {
			addRecentSearch('theme');
			addRecentSearch('font');
			addRecentSearch('theme');
			expect(getRecentSearches()).toEqual(['theme', 'font']);
		});

		it('limits to 5 entries', () => {
			for (let i = 0; i < 7; i++) {
				addRecentSearch(`term${i}`);
			}
			expect(getRecentSearches()).toHaveLength(5);
			expect(getRecentSearches()[0]).toBe('term6');
		});

		it('ignores empty strings', () => {
			addRecentSearch('');
			addRecentSearch('  ');
			expect(getRecentSearches()).toEqual([]);
		});

		it('clears all entries', () => {
			addRecentSearch('theme');
			addRecentSearch('font');
			clearRecentSearches();
			expect(getRecentSearches()).toEqual([]);
		});
	});

	describe('getTabLabels', () => {
		it('returns labels for all standard tabs', () => {
			const labels = getTabLabels();
			expect(labels.profile).toBe('Profile');
			expect(labels.chat).toBe('Chat');
			expect(labels.display).toBe('Display');
			expect(labels.accessibility).toBe('Accessibility');
			expect(labels.account).toBe('Account');
			expect(labels.shortcuts).toBe('Shortcuts');
			expect(labels.tools).toBe('Tools');
			expect(labels.admin).toBe('Admin');
		});
	});
});
