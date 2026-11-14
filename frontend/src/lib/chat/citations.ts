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

	return allSources;
}
