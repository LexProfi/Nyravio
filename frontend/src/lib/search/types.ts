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

export interface ConversationSearchResult {
	threadId: string;
	messageId?: string | null;
	title: string;
	snippet: string;
	score: number;
	projectId: string | null;
	updatedAt: string;
}

export interface SearchResponse {
	results: ConversationSearchResult[];
	total: number;
	offset: number;
	limit: number;
}

export interface ThreadMessageMatch {
	messageId: string;
	snippet: string;
	createdAt: string;
}

export interface SearchHistoryEntry {
	query: string;
	timestamp: number;
}

const ESCAPE_MAP: Record<string, string> = {
	'&': '&amp;',
	'<': '&lt;',
	'>': '&gt;',
	'"': '&quot;',
	"'": '&#39;'
};

function escapeHtml(text: string): string {
	return text.replace(/[&<>"']/g, (ch) => ESCAPE_MAP[ch]);
}

export function highlightSnippet(snippet: string, query: string): string {
	if (!snippet || !query.trim()) return escapeHtml(snippet ?? '');

	const terms = query
		.trim()
		.split(/\s+/)
		.filter((t) => t.length >= 2)
		.map((t) => t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));

	if (terms.length === 0) return escapeHtml(snippet);

	const pattern = new RegExp(`(${terms.join('|')})`, 'gi');
	const parts = snippet.split(pattern);
	return parts
		.map((part, i) => {
			const escaped = escapeHtml(part);
			return i % 2 === 1 ? `<mark>${escaped}</mark>` : escaped;
		})
		.join('');
}
