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

/**
 * Counts query matches in the visible text content of an HTML string.
 * Uses DOMParser to structurally walk text nodes, ensuring matches are
 * counted only in visible text — never inside tag attributes or markup.
 * Consistent with {@link highlightHtmlText} which uses the same approach.
 */
export function countHtmlTextMatches(html: string, query: string): number {
	if (!query || query.length < MIN_QUERY_LENGTH || !html) return 0;
	const escaped = escapeRegExp(query);
	const parser = new DOMParser();
	const doc = parser.parseFromString(html, 'text/html');
	const walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT);
	let count = 0;
	let node: Node | null;
	while ((node = walker.nextNode()) !== null) {
		const text = node.textContent ?? '';
		const re = new RegExp(escaped, 'gi');
		while (re.exec(text) !== null) {
			count++;
		}
	}
	return count;
}

/**
 * Wraps text-node matches in constant `<mark>` / `<mark class="active">` elements.
 * Uses DOMParser + TreeWalker for structural text node processing — only actual
 * text nodes are examined, never tag attributes or markup. The injected `<mark>`
 * elements contain no user-controlled attribute values: the query string only
 * determines *which* text runs are wrapped, not what markup is emitted.
 * DOM serialization via `innerHTML` handles all entity encoding automatically.
 * Safe to call on DOMPurify-sanitized HTML.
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
	const parser = new DOMParser();
	const doc = parser.parseFromString(html, 'text/html');
	let matchCount = 0;
	let currentGlobal = globalStartIndex;

	// Collect text nodes first — modifying the DOM while walking invalidates the walker.
	const walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT);
	const textNodes: Text[] = [];
	let node: Node | null;
	while ((node = walker.nextNode()) !== null) {
		textNodes.push(node as Text);
	}

	for (const textNode of textNodes) {
		const text = textNode.textContent ?? '';
		if (!text) continue;

		const re = new RegExp(escaped, 'gi');
		const matches: Array<{ start: number; end: number }> = [];
		let m: RegExpExecArray | null;
		while ((m = re.exec(text)) !== null) {
			matches.push({ start: m.index, end: m.index + m[0].length });
		}
		if (matches.length === 0) continue;

		const fragment = doc.createDocumentFragment();
		let lastIdx = 0;
		for (const match of matches) {
			if (match.start > lastIdx) {
				fragment.appendChild(doc.createTextNode(text.slice(lastIdx, match.start)));
			}
			const mark = doc.createElement('mark');
			const idx = currentGlobal;
			currentGlobal++;
			matchCount++;
			mark.className =
				idx === activeGlobalIndex
					? 'chat-search-match chat-search-match-active'
					: 'chat-search-match';
			mark.setAttribute('data-match-global', String(idx));
			mark.textContent = text.slice(match.start, match.end);
			fragment.appendChild(mark);
			lastIdx = match.end;
		}
		if (lastIdx < text.length) {
			fragment.appendChild(doc.createTextNode(text.slice(lastIdx)));
		}
		textNode.replaceWith(fragment);
	}

	return { html: doc.body.innerHTML, matchCount };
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
