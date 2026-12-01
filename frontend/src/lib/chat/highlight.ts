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

export const MIN_QUERY_LENGTH = 2;

function escapeHtml(str: string): string {
	return str
		.replace(/&/g, '&amp;')
		.replace(/</g, '&lt;')
		.replace(/>/g, '&gt;')
		.replace(/"/g, '&quot;')
		.replace(/'/g, '&#39;');
}

export function escapeRegExp(str: string): string {
	return str.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

export function countTextMatches(text: string, query: string): number {
	if (!query || query.length < MIN_QUERY_LENGTH || !text) return 0;
	const escaped = escapeRegExp(query);
	const re = new RegExp(escaped, 'gi');
	let count = 0;
	while (re.exec(text) !== null) count++;
	return count;
}

const ENTITY_RE = /&(?:[a-zA-Z]+|#\d+|#x[\da-fA-F]+);/g;

function findEntityRanges(text: string): Array<[number, number]> {
	const ranges: Array<[number, number]> = [];
	let m;
	ENTITY_RE.lastIndex = 0;
	while ((m = ENTITY_RE.exec(text)) !== null) {
		ranges.push([m.index, m.index + m[0].length]);
	}
	return ranges;
}

function matchSplitsEntity(start: number, end: number, entities: Array<[number, number]>): boolean {
	for (const [eStart, eEnd] of entities) {
		if (start >= eEnd || end <= eStart) continue;
		if (start <= eStart && end >= eEnd) continue;
		return true;
	}
	return false;
}

function countFragmentMatches(text: string, escaped: string): number {
	const re = new RegExp(escaped, 'gi');
	const entities = findEntityRanges(text);
	let count = 0;
	let m;
	while ((m = re.exec(text)) !== null) {
		if (!matchSplitsEntity(m.index, m.index + m[0].length, entities)) {
			count++;
		}
	}
	return count;
}

export function countHtmlTextMatches(html: string, query: string): number {
	if (!query || query.length < MIN_QUERY_LENGTH || !html) return 0;
	const escaped = escapeRegExp(query);
	const parts = html.split(/(<[^>]*>)/);
	let count = 0;
	for (const part of parts) {
		if (part.startsWith('<')) continue;
		count += countFragmentMatches(part, escaped);
	}
	return count;
}

/**
 * Wraps text-node matches in constant `<mark>` / `<mark class="active">` elements.
 * Only plain text segments between existing HTML tags are examined; tag content
 * is never modified. The injected markup contains no user-controlled attribute
 * values — the query string only determines *which* text runs are wrapped,
 * not what markup is emitted. Safe to call on DOMPurify-sanitized HTML.
 */
export function highlightHtmlText(
	html: string,
	query: string,
	globalStartIndex: number,
	activeGlobalIndex: number
): { html: string; matchCount: number } {
	if (!query || query.length < MIN_QUERY_LENGTH || !html) {
		return { html, matchCount: 0 };
	}

	const escaped = escapeRegExp(query);
	const parts = html.split(/(<[^>]*>)/);
	let matchCount = 0;
	let currentGlobal = globalStartIndex;

	const result = parts
		.map((part) => {
			if (part.startsWith('<')) return part;

			const entities = findEntityRanges(part);
			const re = new RegExp(escaped, 'gi');
			let output = '';
			let lastIdx = 0;
			let m;

			while ((m = re.exec(part)) !== null) {
				if (matchSplitsEntity(m.index, m.index + m[0].length, entities)) {
					continue;
				}
				output += part.slice(lastIdx, m.index);
				const idx = currentGlobal;
				currentGlobal++;
				matchCount++;
				const cls =
					idx === activeGlobalIndex
						? 'chat-search-match chat-search-match-active'
						: 'chat-search-match';
				output += `<mark class="${cls}" data-match-global="${idx}">${escapeHtml(m[0])}</mark>`;
				lastIdx = m.index + m[0].length;
			}

			output += part.slice(lastIdx);
			return output;
		})
		.join('');

	return { html: result, matchCount };
}

export interface CodeSegment {
	readonly text: string;
	readonly isMatch: boolean;
	readonly globalIndex: number;
	readonly isActive: boolean;
}

export function highlightCode(
	code: string,
	query: string,
	globalStartIndex: number,
	activeGlobalIndex: number
): { segments: CodeSegment[]; matchCount: number } {
	if (!query || query.length < MIN_QUERY_LENGTH || !code) {
		return {
			segments: [{ text: code, isMatch: false, globalIndex: -1, isActive: false }],
			matchCount: 0
		};
	}

	const escaped = escapeRegExp(query);
	const re = new RegExp(escaped, 'gi');
	const segments: CodeSegment[] = [];
	let lastIndex = 0;
	let matchCount = 0;
	let currentGlobal = globalStartIndex;
	let match: RegExpExecArray | null;

	while ((match = re.exec(code)) !== null) {
		if (match.index > lastIndex) {
			segments.push({
				text: code.slice(lastIndex, match.index),
				isMatch: false,
				globalIndex: -1,
				isActive: false
			});
		}
		const idx = currentGlobal;
		currentGlobal++;
		matchCount++;
		segments.push({
			text: match[0],
			isMatch: true,
			globalIndex: idx,
			isActive: idx === activeGlobalIndex
		});
		lastIndex = re.lastIndex;
	}

	if (lastIndex < code.length) {
		segments.push({
			text: code.slice(lastIndex),
			isMatch: false,
			globalIndex: -1,
			isActive: false
		});
	}

	if (segments.length === 0) {
		segments.push({ text: code, isMatch: false, globalIndex: -1, isActive: false });
	}

	return { segments, matchCount };
}
