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
import { it, expect } from 'vitest';
import { groupContext, describeAction, webEvidence } from '../transparency.ts';
import { searchNotice, plainPartial } from '../citations.ts';
import type { ResponseProvenance } from '../types.ts';

const action = {
	operation: 'web_search',
	round: 1,
	outcome: 'completed',
	durationMs: null,
	found: 0
};
const trace: ResponseProvenance = { web: [], rounds: [], activity: [], limited: false };
it('counts versions, passages and conversations without multiplying repeated rounds', () => {
	const d = {
		fileId: 'a',
		fileName: 'file',
		version: 'v1',
		rounds: [1, 2],
		cited: false,
		path: '1',
		start: 0,
		end: 4
	};
	const c = { messageId: 'm', threadId: 't', title: 'Origin', projectId: null, rounds: [1, 2] };
	const data = groupContext(
		{
			documents: [d, d, { ...d, path: '2' }, { ...d, path: '3', version: 'v2', rounds: [1] }],
			conversations: [c, c, { ...c, messageId: 'hidden', rounds: [] }]
		},
		2
	);
	expect(data.documents).toHaveLength(2);
	expect(data.documents[0]).toHaveLength(2);
	expect(data.finalDocuments).toBe(1);
	expect(data.conversations).toEqual([[c]]);
});
it('separates distinct citations from the final request', () => {
	const web = [1, 2, 3].map((index) => ({
		index,
		url: 'https://market.example/' + index,
		title: 'Title',
		domain: 'market.example',
		content: ''
	}));
	const result = webEvidence(
		web.slice(0, 2),
		'data-citation="1" data-citation="1" data-citation="3"',
		{
			...trace,
			web,
			rounds: [{ number: 2, web: [2], documents: 0, conversations: 0, memory: 0, recalled: 0 }]
		}
	);
	expect(result.found).toBe(3);
	expect(result.cited).toEqual([web[0]]);
	expect(result.other).toEqual([web[1]]);
	expect([...result.final]).toEqual([2]);
});
it.each([
	['timeout', 'completed', '1 of 2 web searches failed. Other searches returned results.'],
	['completed', 'timeout', '1 of 2 web searches failed. Other searches returned results.'],
	['empty', 'completed', null],
	['empty', 'empty', 'Web searches found no matches.'],
	['empty', 'authorization', '1 of 2 web searches failed.']
])('reports combined outcomes %s and %s', (a, b, expected) => {
	expect(
		searchNotice({
			...trace,
			activity: [a, b].map((outcome) => ({ ...action, outcome: outcome! }))
		})
	).toBe(expected);
});
it('preserves unknown times and hides technical labels', () => {
	expect(describeAction({ ...action, operation: 'private::server::arg' })).toEqual({
		label: 'External action',
		duration: '',
		outcome: 'Completed'
	});
	expect(describeAction({ ...action, durationMs: 230, operation: 'server:Atlas' })).toMatchObject({
		label: 'Used Atlas',
		duration: '0.2s'
	});
});
it.each([
	['remember', 'failed', 'Save to memory', 'Failed'],
	['generate_image', 'denied', 'Generate image', 'Not permitted'],
	['forget', 'cancelled', 'Update memory', 'Cancelled'],
	['web_search', 'timeout', 'Web search', 'Timed out'],
	['remember', 'declined', 'Save to memory', 'Declined'],
	['server:Atlas', 'unknown', 'Action on Atlas', 'Outcome unknown'],
	['remember', 'completed', 'Saved to memory', 'Completed']
])('describes %s with outcome %s without implying success', (operation, outcome, label, result) => {
	expect(describeAction({ ...action, operation, outcome })).toMatchObject({
		label,
		outcome: result
	});
});
it('distinguishes unchanged memory and knowledge retrieval in a saved prefix', () => {
	expect(
		describeAction({ ...action, operation: 'remember', outcome: 'unchanged', afterPrefix: true })
	).toMatchObject({ label: 'Save to memory', outcome: 'No change', duration: '' });
	expect(describeAction({ ...action, operation: 'search_knowledge' }).label).toBe(
		'Searched project knowledge'
	);
});
it('keeps locators out of the unsaved preview without rendering HTML', () => {
	expect(plainPartial('A [Document source](/api/corpora/citations/private.token) <svg>')).toBe(
		'A [Document source] <svg>'
	);
});

it('counts usable matches separately from delivered and cited fragments of one URL', () => {
	const web = [1, 2].map((index) => ({
		index,
		title: String(index),
		url: 'https://example.org',
		domain: 'example.org',
		content: String(index)
	}));
	const evidence = webEvidence(web, 'data-citation="2"', {
		...trace,
		web,
		activity: [
			{ ...action, returned: 10, found: 8 },
			{ ...action, returned: 2, found: 2, position: 'AFTER' }
		]
	});
	expect(evidence.returned).toBe(10);
	expect(evidence.found).toBe(8);
	expect(evidence.cited).toEqual([web[1]]);
	expect(evidence.other).toEqual([web[0]]);
});
