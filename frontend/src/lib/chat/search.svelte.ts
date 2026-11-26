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

import type { ChatMessage } from './types.ts';
import { countTextMatches, countHtmlTextMatches, MIN_QUERY_LENGTH } from './highlight.ts';
import { renderMarkdown } from './markdown.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

let isOpen = $state(false);
let query = $state('');
let currentIndex = $state(-1);
let totalMatches = $state(0);
let matchOffsets = $state<number[]>([]);

function computeMatches(messages: ChatMessage[]): {
	total: number;
	offsets: number[];
} {
	if (!query || query.length < MIN_QUERY_LENGTH || messages.length === 0) {
		return { total: 0, offsets: [] };
	}

	const offsets: number[] = [];
	let cumulative = 0;

	for (const msg of messages) {
		offsets.push(cumulative);
		try {
			const rendered = renderMarkdown(msg.content);
			cumulative += countHtmlTextMatches(rendered.html, query);
			for (const block of rendered.codeBlocks) {
				cumulative += countTextMatches(block.code, query);
			}
		} catch {
			// Skip malformed messages gracefully
		}
	}

	return { total: cumulative, offsets };
}

function refreshMatches(messages: ChatMessage[]): void {
	const result = computeMatches(messages);
	totalMatches = result.total;
	matchOffsets = result.offsets;
	if (totalMatches === 0) {
		currentIndex = -1;
	} else if (currentIndex < 0 || currentIndex >= totalMatches) {
		currentIndex = 0;
	}
}

function clearOnLogout(): void {
	isOpen = false;
	query = '';
	currentIndex = -1;
	totalMatches = 0;
	matchOffsets = [];
}

registerSessionStore(clearOnLogout);

export const chatSearchStore = {
	get isOpen(): boolean {
		return isOpen;
	},

	get query(): string {
		return query;
	},

	get currentIndex(): number {
		return currentIndex;
	},

	get totalMatches(): number {
		return totalMatches;
	},

	get matchOffsets(): readonly number[] {
		return matchOffsets;
	},

	open(): void {
		isOpen = true;
	},

	close(): void {
		isOpen = false;
		query = '';
		currentIndex = -1;
		totalMatches = 0;
		matchOffsets = [];
	},

	setQuery(q: string, messages: ChatMessage[]): void {
		query = q;
		refreshMatches(messages);
	},

	next(): void {
		if (totalMatches === 0) return;
		currentIndex = (currentIndex + 1) % totalMatches;
	},

	prev(): void {
		if (totalMatches === 0) return;
		currentIndex = (currentIndex - 1 + totalMatches) % totalMatches;
	},

	getMessageMatchStart(messageIndex: number): number {
		if (messageIndex < 0 || messageIndex >= matchOffsets.length) return 0;
		return matchOffsets[messageIndex];
	},

	clearOnLogout
};
