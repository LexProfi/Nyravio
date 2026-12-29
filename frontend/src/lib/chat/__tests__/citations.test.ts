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
import {
	parseWebSearchResults,
	extractWebSources,
	suppliedSources,
	searchNotice
} from '../citations.ts';
import type { ToolCallInfo } from '../types.ts';

describe('parseWebSearchResults', () => {
	it('parses single result', () => {
		const text = '[1] Example Title\nURL: https://example.com/page\nSome content here';
		const results = parseWebSearchResults(text);
		expect(results).toHaveLength(1);
		expect(results[0]).toEqual({
			index: 1,
			title: 'Example Title',
			url: 'https://example.com/page',
			content: 'Some content here',
			domain: 'example.com'
		});
	});

	it('parses multiple results', () => {
		const text = [
			'[1] First Title',
			'URL: https://first.com',
			'First content',
			'',
			'[2] Second Title',
			'URL: https://second.com/path',
			'Second content here'
		].join('\n');
		const results = parseWebSearchResults(text);
		expect(results).toHaveLength(2);
		expect(results[0].title).toBe('First Title');
		expect(results[0].index).toBe(1);
		expect(results[1].title).toBe('Second Title');
		expect(results[1].index).toBe(2);
	});

	it('extracts domain from URL', () => {
		const text = '[1] Test\nURL: https://www.example.co.uk/path?q=1\nContent';
		const results = parseWebSearchResults(text);
		expect(results[0].domain).toBe('example.co.uk');
	});

	it('strips www from domain', () => {
		const text = '[1] Test\nURL: https://www.example.com/path\nContent';
		const results = parseWebSearchResults(text);
		expect(results[0].domain).toBe('example.com');
	});

	it('returns empty for invalid input', () => {
		expect(parseWebSearchResults('')).toEqual([]);
		expect(parseWebSearchResults('No results found')).toEqual([]);
	});

	it('handles multiline content', () => {
		const text = '[1] Title\nURL: https://example.com\nLine 1\nLine 2\nLine 3';
		const results = parseWebSearchResults(text);
		expect(results[0].content).toBe('Line 1\nLine 2\nLine 3');
	});
});

describe('extractWebSources', () => {
	function makeTc(overrides: Partial<ToolCallInfo>): ToolCallInfo {
		return {
			index: 0,
			id: 'tc-1',
			name: 'web_search',
			arguments: '{"query": "test"}',
			status: 'completed',
			startedAt: Date.now(),
			...overrides
		};
	}

	it('extracts sources from completed web_search tool calls', () => {
		const calls: ToolCallInfo[] = [
			makeTc({ result: '[1] Title\nURL: https://example.com\nContent' })
		];
		const sources = extractWebSources(calls);
		expect(sources).toHaveLength(1);
		expect(sources[0].title).toBe('Title');
	});

	it('ignores non-web_search tool calls', () => {
		const calls: ToolCallInfo[] = [
			makeTc({ name: 'code_execution', result: '[1] Title\nURL: https://example.com\nContent' })
		];
		expect(extractWebSources(calls)).toEqual([]);
	});

	it('ignores running tool calls', () => {
		const calls: ToolCallInfo[] = [makeTc({ status: 'running', result: undefined })];
		expect(extractWebSources(calls)).toEqual([]);
	});

	it('ignores tool calls without result', () => {
		const calls: ToolCallInfo[] = [makeTc({ result: undefined })];
		expect(extractWebSources(calls)).toEqual([]);
	});

	it('does not bind ambiguous or unsafe sources', () => {
		expect(
			extractWebSources([
				makeTc({ result: '[1] A\nURL: https://a.test\ntext' }),
				makeTc({ result: '[1] B\nURL: https://b.test\ntext' })
			])
		).toEqual([]);
		expect(parseWebSearchResults('[3] X\nURL: javascript:alert(1)\ntext')).toEqual([]);
	});

	it('combines results from multiple web_search calls', () => {
		const calls: ToolCallInfo[] = [
			makeTc({ id: 'tc-1', result: '[1] First\nURL: https://first.com\nContent 1' }),
			makeTc({ id: 'tc-2', result: '[2] Second\nURL: https://second.com\nContent 2' })
		];
		const sources = extractWebSources(calls);
		expect(sources).toHaveLength(2);
	});

	it('returns empty for no tool calls', () => {
		expect(extractWebSources([])).toEqual([]);
	});
});

it('only offers dispatched web results and distinguishes an empty search from a timeout', () => {
	const web = Array.from({ length: 6 }, (_, i) => ({
		index: i + 1,
		url: 'https://market.example/' + i,
		title: 'Market',
		content: 'price'
	}));
	const proof = {
		web,
		rounds: [
			{ number: 1, web: [1, 2, 3, 4, 5], memory: 0, recalled: 0, documents: 0, conversations: 0 }
		],
		limited: false,
		activity: [{ operation: 'web_search', round: 1, outcome: 'empty', durationMs: null, found: 0 }]
	};
	expect(suppliedSources(proof).map((s) => s.index)).toEqual([1, 2, 3, 4, 5]);
	expect(searchNotice(proof)).toContain('no matches');
	proof.activity[0].outcome = 'timeout';
	expect(searchNotice(proof)).toContain('timed out');
});
