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

import { describe, it, expect } from 'vitest';
import { fuzzyMatch, fuzzyFilter } from '../fuzzy';

describe('fuzzyMatch', () => {
	it('returns score 0 for empty query', () => {
		const result = fuzzyMatch('', 'anything');
		expect(result).toEqual({ score: 0, indices: [] });
	});

	it('returns null when query is longer than target', () => {
		expect(fuzzyMatch('abcdef', 'abc')).toBeNull();
	});

	it('matches exact substring and returns high score', () => {
		const result = fuzzyMatch('set', 'Open settings');
		expect(result).not.toBeNull();
		expect(result!.score).toBeGreaterThanOrEqual(100);
	});

	it('gives prefix bonus when match starts at position 0', () => {
		const prefixResult = fuzzyMatch('open', 'Open settings');
		const middleResult = fuzzyMatch('sett', 'Open settings');
		expect(prefixResult).not.toBeNull();
		expect(middleResult).not.toBeNull();
		expect(prefixResult!.score).toBeGreaterThan(middleResult!.score);
	});

	it('matches case-insensitively', () => {
		const result = fuzzyMatch('OPEN', 'Open settings');
		expect(result).not.toBeNull();
		expect(result!.score).toBeGreaterThanOrEqual(100);
	});

	it('matches fuzzy non-contiguous characters', () => {
		const result = fuzzyMatch('os', 'Open settings');
		expect(result).not.toBeNull();
		expect(result!.indices).toEqual([0, 5]);
	});

	it('returns null when characters do not appear in order', () => {
		expect(fuzzyMatch('zx', 'Open settings')).toBeNull();
	});

	it('gives word boundary bonus for camelCase transitions', () => {
		const result = fuzzyMatch('nC', 'newConversation');
		expect(result).not.toBeNull();
		expect(result!.score).toBeGreaterThan(2);
	});

	it('gives word boundary bonus for space-separated words', () => {
		const result = fuzzyMatch('ts', 'Toggle sidebar');
		expect(result).not.toBeNull();
		expect(result!.indices[1]).toBe(7);
	});

	it('gives consecutive bonus for adjacent matches', () => {
		const result = fuzzyMatch('tog', 'Toggle sidebar');
		expect(result).not.toBeNull();
		expect(result!.score).toBeGreaterThanOrEqual(100);
	});

	it('returns correct indices for exact substring', () => {
		const result = fuzzyMatch('gle', 'Toggle sidebar');
		expect(result).not.toBeNull();
		expect(result!.indices).toEqual([3, 4, 5]);
	});

	it('handles single character queries', () => {
		const result = fuzzyMatch('t', 'Toggle');
		expect(result).not.toBeNull();
		expect(result!.indices).toEqual([0]);
	});

	it('handles query equal to target', () => {
		const result = fuzzyMatch('abc', 'abc');
		expect(result).not.toBeNull();
		expect(result!.score).toBeGreaterThanOrEqual(100);
	});

	it('detects hyphen-separated word boundaries', () => {
		const result = fuzzyMatch('sb', 'side-bar');
		expect(result).not.toBeNull();
	});

	it('detects underscore-separated word boundaries', () => {
		const result = fuzzyMatch('sb', 'side_bar');
		expect(result).not.toBeNull();
	});
});

describe('fuzzyFilter', () => {
	const items = [
		{ name: 'New conversation', tags: ['chat', 'create'] },
		{ name: 'Toggle sidebar', tags: ['panel'] },
		{ name: 'Open settings', tags: ['preferences', 'config'] },
		{ name: 'Toggle theme', tags: ['dark', 'light'] }
	];

	it('returns all items for empty query', () => {
		const result = fuzzyFilter(items, '', (i) => i.name);
		expect(result).toHaveLength(4);
	});

	it('filters and sorts by score', () => {
		const result = fuzzyFilter(items, 'tog', (i) => i.name);
		expect(result).toHaveLength(2);
		expect(result[0].name).toBe('Toggle sidebar');
	});

	it('filters to no results for non-matching query', () => {
		const result = fuzzyFilter(items, 'zzz', (i) => i.name);
		expect(result).toHaveLength(0);
	});

	it('matches by keywords when provided', () => {
		const result = fuzzyFilter(
			items,
			'dark',
			(i) => i.name,
			(i) => i.tags
		);
		expect(result).toHaveLength(1);
		expect(result[0].name).toBe('Toggle theme');
	});

	it('uses best score between label and keywords', () => {
		const result = fuzzyFilter(
			items,
			'config',
			(i) => i.name,
			(i) => i.tags
		);
		expect(result).toHaveLength(1);
		expect(result[0].name).toBe('Open settings');
	});

	it('preserves original item references', () => {
		const result = fuzzyFilter(items, 'new', (i) => i.name);
		expect(result[0]).toBe(items[0]);
	});
});
