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

import type { ToolCallInfo, WebSource } from './types.ts';

function extractDomain(url: string): string {
	try {
		return new URL(url).hostname.replace(/^www\./, '');
	} catch {
		return url;
	}
}

/**
 * Parse web search tool result text into structured WebSource objects.
 * Expected format per result:
 *   [N] Title
 *   URL: https://example.com
 *   Content text here
 */
export function parseWebSearchResults(resultText: string): WebSource[] {
	const sources: WebSource[] = [];
	const blocks = resultText.split(/\n\n(?=\[\d+\])/);

	for (const block of blocks) {
		const match = block.match(/^\[(\d+)\]\s+(.+)\nURL:\s+(\S+)\n([\s\S]*)$/);
		if (!match) continue;

		const index = parseInt(match[1], 10);
		const title = match[2].trim();
		const url = match[3].trim();
		if (
			!Number.isSafeInteger(index) ||
			index < 1 ||
			!URL.canParse(url) ||
			!/^https?:\/\//i.test(url)
		)
			continue;
		const content = match[4].trim();

		sources.push({
			index,
			title,
			url,
			content,
			domain: extractDomain(url)
		});
	}

	return sources;
}

/**
 * Extract web sources from tool calls that have completed web_search results.
 */
export function extractWebSources(toolCalls: ToolCallInfo[]): WebSource[] {
	const webSearchCalls = toolCalls.filter(
		(tc) => tc.name === 'web_search' && tc.result && tc.status === 'completed'
	);

	const allSources: WebSource[] = [];
	for (const tc of webSearchCalls) {
		if (tc.result) {
			allSources.push(...parseWebSearchResults(tc.result));
		}
	}

	// Independent searches can reuse the same ordinal. Never attribute an
	// ambiguous number to whichever result happened to arrive last.
	const unique = new Map<number, WebSource | null>();
	for (const source of allSources) {
		if (!unique.has(source.index)) unique.set(source.index, source);
		else if (unique.get(source.index)?.url !== source.url) unique.set(source.index, null);
	}
	return [...unique.values()].filter((source): source is WebSource => source !== null);
}

export function suppliedSources(proof: import('./types.ts').ResponseProvenance): WebSource[] {
	const admitted = new Set(proof.rounds.flatMap((round) => round.web));
	return proof.web
		.filter(
			(source) =>
				admitted.has(source.index) &&
				Number.isSafeInteger(source.index) &&
				source.index > 0 &&
				/^https?:\/\//i.test(source.url) &&
				URL.canParse(source.url)
		)
		.map((source) => ({ ...source, domain: extractDomain(source.url) }));
}

export function searchNotice(proof?: import('./types.ts').ResponseProvenance) {
	const outcomes: Record<string, string> = {
		empty: 'Web search found no matches.',
		authorization: 'Web search could not authenticate.',
		timeout: 'Web search timed out.',
		rate_limit: 'Web search reached its rate limit.',
		policy: 'Web search is blocked by policy.',
		denied: 'Web search was denied.',
		source_limit: 'Web search reached the source budget.',
		searxng_forbidden: 'The search service refused the request.',
		invalid_response: 'Web search returned an invalid response.',
		unavailable: 'Web search is unavailable.',
		failed: 'Web search failed.'
	};
	const searches = proof?.activity.filter((a) => a.operation === 'web_search') ?? [];
	const issues = searches.filter((a) => Object.hasOwn(outcomes, a.outcome));
	if (!issues.length) return null;
	if (searches.length === 1) return outcomes[issues[0].outcome];
	const failed = issues.filter((a) => a.outcome !== 'empty').length;
	const successful = searches.filter((a) => a.outcome === 'completed').length;
	if (!failed) return successful ? null : 'Web searches found no matches.';
	return (
		failed +
		' of ' +
		searches.length +
		' web searches failed.' +
		(successful ? ' Other searches returned results.' : '')
	);
}

/** Keep signed document locators out of plain-text drafts and clipboard exports. */
export function plainPartial(text: string) {
	return text.replace(
		/\[Document source\]\(\/api\/corpora\/citations\/[A-Za-z0-9_.-]+\)?/g,
		'[Document source]'
	);
}
