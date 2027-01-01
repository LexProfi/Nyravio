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
import type { ResponseProvenance, WebSource } from './types.ts';

export interface Passage {
	fileId: string;
	fileName: string;
	version: string;
	path: string;
	start: number;
	end: number;
	rounds: number[];
	cited: boolean;
}
export interface ConversationAnchor {
	threadId: string;
	messageId: string;
	title: string;
	projectId: string | null;
	rounds: number[];
}
export interface AnswerContext {
	documents: Passage[];
	conversations: ConversationAnchor[];
}
export function count(n: number, unit: string) {
	return n + ' ' + unit + (n === 1 ? '' : 's');
}

export function groupContext(context: AnswerContext, final: number) {
	const documents = new Map<string, Passage[]>();
	const conversations = new Map<string, ConversationAnchor[]>();
	for (const d of context.documents) {
		if (!d.rounds.length) continue;
		const key = JSON.stringify([d.fileId, d.version]);
		const entries = documents.get(key) ?? [];
		if (!entries.some((e) => e.path === d.path)) entries.push(d);
		documents.set(key, entries);
	}
	for (const c of context.conversations) {
		if (!c.rounds.length) continue;
		const entries = conversations.get(c.threadId) ?? [];
		if (!entries.some((e) => e.messageId === c.messageId)) entries.push(c);
		conversations.set(c.threadId, entries);
	}
	return {
		documents: [...documents.values()],
		conversations: [...conversations.values()],
		finalDocuments: [...documents.values()].filter((group) =>
			group.some((d) => d.rounds.includes(final))
		).length
	};
}

export function webEvidence(web: WebSource[], html: string, proof?: ResponseProvenance) {
	const markers = new Set(Array.from(html.matchAll(/data-citation="(\d+)"/g), (m) => Number(m[1])));
	const final = new Set(proof?.rounds.at(-1)?.web);
	const searches =
		proof?.activity.filter(
			(a) =>
				a.operation === 'web_search' &&
				a.returned != null &&
				(!a.position || a.position === 'WITHIN')
		) ?? [];
	return {
		cited: web.filter((s) => markers.has(s.index)),
		other: web.filter((s) => !markers.has(s.index)),
		final,
		returned: searches.length ? searches.reduce((sum, a) => sum + (a.returned ?? 0), 0) : undefined,
		found: searches.length
			? searches.reduce((sum, a) => sum + a.found, 0)
			: new Set(proof?.web.map((s) => s.url)).size
	};
}
const labels = new Map<string, [string, string]>([
	['read_skill', ['Loaded guidance', 'Load guidance']],
	['read_artifact', ['Read document', 'Read document']],
	['search_conversations', ['Searched conversations', 'Search conversations']],
	['read_conversation', ['Read conversation', 'Read conversation']],
	['search_memory', ['Searched memory', 'Search memory']],
	['remember', ['Saved to memory', 'Save to memory']],
	['forget', ['Updated memory', 'Update memory']],
	['web_search', ['Searched the web', 'Web search']],
	['generate_image', ['Generated image', 'Generate image']],
	['file_search', ['Searched files', 'Search files']],
	['code_execution', ['Ran code', 'Run code']],
	['search_knowledge', ['Searched project knowledge', 'Search project knowledge']],
	['retrieval', ['Searched project knowledge', 'Search project knowledge']]
]);
const outcomes = new Map(
	Object.entries({
		completed: 'Completed',
		partial: 'Partially completed',
		empty: 'No matches',
		unchanged: 'No change',
		declined: 'Declined',
		expired: 'Approval expired',
		skipped: 'Skipped',
		cancelled: 'Cancelled',
		denied: 'Not permitted',
		policy: 'Blocked by policy',
		failed: 'Failed',
		authorization: 'Authentication failed',
		timeout: 'Timed out',
		rate_limit: 'Rate limited',
		source_limit: 'Source budget reached',
		searxng_forbidden: 'Request refused',
		invalid_response: 'Invalid response',
		unavailable: 'Unavailable'
	})
);
export function describeAction(a: ResponseProvenance['activity'][number]) {
	const server = /^server:([\p{L}][\p{L} .-]{0,31})$/u.exec(a.operation);
	const done = a.outcome === 'completed';
	const label =
		labels.get(a.operation)?.[done ? 0 : 1] ??
		(server ? (done ? 'Used ' : 'Action on ') + server[1] : 'External action');
	const ms = a.durationMs;
	return {
		label,
		outcome: outcomes.get(a.outcome) ?? 'Outcome unknown',
		duration:
			ms == null || !Number.isFinite(ms) || ms < 0
				? ''
				: ms < 100
					? '<0.1s'
					: (ms / 1000).toFixed(1) + 's'
	};
}
