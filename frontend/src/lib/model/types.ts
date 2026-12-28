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

export interface ModelInfo {
	id: string;
	displayName: string;
	shortDescription: string | null;
	longDescription: string | null;
	baseModelId: string | null;
	providerConnectionId: string | null;
	capabilities: string;
	contextWindow: number | null;
	effectiveWindow?: number | null;
	automaticReserve?: number | null;
	maxOutputTokens: number | null;
	costTier: string | null;
	iconBadge: string | null;
	defaultModel: boolean;
	pinned: boolean;
	displayOrder: number;
}

export interface ModelGroup {
	label: string;
	models: ModelInfo[];
}

export type UserFacingCapability =
	'Vision' | 'Tools' | 'Web' | 'Code' | 'Reasoning' | 'Long context' | 'Image gen' | 'Audio';

const CAPABILITY_MAP: Record<string, UserFacingCapability> = {
	VISION_INPUT: 'Vision',
	FUNCTION_CALLING: 'Tools',
	WEB_SEARCH: 'Web',
	CODE_INTERPRETER: 'Code',
	REASONING_TRACE: 'Reasoning',
	LONG_CONTEXT: 'Long context',
	IMAGE_GENERATION: 'Image gen',
	AUDIO_INPUT: 'Audio'
};

export function parseCapabilities(raw: string): UserFacingCapability[] {
	if (!raw) return [];
	const result: UserFacingCapability[] = [];
	const parts = raw.split(',');
	for (const part of parts) {
		const trimmed = part.trim();
		const mapped = CAPABILITY_MAP[trimmed];
		if (mapped && !result.includes(mapped)) {
			result.push(mapped);
		}
	}
	return result;
}

/**
 * Capability filter buttons shown in the picker, ordered by distinctiveness.
 */
export const CAPABILITY_FILTER_LIST: UserFacingCapability[] = [
	'Reasoning',
	'Vision',
	'Code',
	'Tools',
	'Web'
];

/**
 * Prominence ranking for grouping by capability.
 * Higher rank = more prominent. Models are placed in their highest-ranked capability group.
 */
const CAPABILITY_PROMINENCE: Record<UserFacingCapability, number> = {
	Reasoning: 8,
	Vision: 7,
	Audio: 6,
	'Image gen': 5,
	Code: 4,
	Tools: 3,
	Web: 2,
	'Long context': 1
};

export type GroupingMode = 'flat' | 'alphabetical' | 'capability';

export function filterModels(models: ModelInfo[], query: string): ModelInfo[] {
	const q = query.trim().toLowerCase();
	if (!q) return models;
	return models.filter(
		(m) =>
			m.displayName.toLowerCase().includes(q) || (m.baseModelId?.toLowerCase().includes(q) ?? false)
	);
}

export function filterByCapabilities(
	models: ModelInfo[],
	activeFilters: Set<UserFacingCapability>
): ModelInfo[] {
	if (activeFilters.size === 0) return models;
	return models.filter((m) => {
		const caps = parseCapabilities(m.capabilities);
		for (const filter of activeFilters) {
			if (!caps.includes(filter)) return false;
		}
		return true;
	});
}

export function sortModels(models: ModelInfo[], userPinnedIds?: Set<string>): ModelInfo[] {
	return [...models].sort((a, b) => {
		const aUserPinned = userPinnedIds?.has(a.id) ?? false;
		const bUserPinned = userPinnedIds?.has(b.id) ?? false;
		if (aUserPinned !== bUserPinned) return aUserPinned ? -1 : 1;
		if (a.pinned !== b.pinned) return a.pinned ? -1 : 1;
		if (a.defaultModel !== b.defaultModel) return a.defaultModel ? -1 : 1;
		return a.displayOrder - b.displayOrder;
	});
}

export function sortModelsAlphabetical(models: ModelInfo[]): ModelInfo[] {
	return [...models].sort((a, b) => a.displayName.localeCompare(b.displayName));
}

export function getPrimaryCapability(model: ModelInfo): UserFacingCapability | null {
	const caps = parseCapabilities(model.capabilities);
	if (caps.length === 0) return null;
	let best: UserFacingCapability = caps[0];
	let bestRank = CAPABILITY_PROMINENCE[best] ?? 0;
	for (let i = 1; i < caps.length; i++) {
		const rank = CAPABILITY_PROMINENCE[caps[i]] ?? 0;
		if (rank > bestRank) {
			best = caps[i];
			bestRank = rank;
		}
	}
	return best;
}

export function groupModelsByCapability(models: ModelInfo[]): ModelGroup[] {
	const groups = new Map<string, ModelInfo[]>();
	const otherKey = 'Other';
	for (const model of models) {
		const primary = getPrimaryCapability(model);
		const key = primary ?? otherKey;
		const list = groups.get(key);
		if (list) {
			list.push(model);
		} else {
			groups.set(key, [model]);
		}
	}
	// Sort groups by capability prominence (highest first), "Other" last
	const entries = [...groups.entries()].sort((a, b) => {
		if (a[0] === otherKey) return 1;
		if (b[0] === otherKey) return -1;
		const aRank = CAPABILITY_PROMINENCE[a[0] as UserFacingCapability] ?? 0;
		const bRank = CAPABILITY_PROMINENCE[b[0] as UserFacingCapability] ?? 0;
		return bRank - aRank;
	});
	return entries.map(([label, items]) => ({ label, models: items }));
}

export function formatContextWindow(tokens: number | null): string {
	if (tokens === null || tokens <= 0) return '';
	if (tokens >= 1_000_000) {
		const m = tokens / 1_000_000;
		return m % 1 === 0 ? `${m}M tokens` : `${m.toFixed(1)}M tokens`;
	}
	if (tokens >= 1000) {
		const k = tokens / 1000;
		return k % 1 === 0 ? `${k}K tokens` : `${k.toFixed(1)}K tokens`;
	}
	return `${tokens} tokens`;
}

export interface HighlightMatch {
	before: string;
	match: string;
	after: string;
}

export function highlightSearchMatch(text: string, query: string): HighlightMatch | null {
	if (!query) return null;
	const lower = text.toLowerCase();
	const q = query.trim().toLowerCase();
	if (!q) return null;
	const idx = lower.indexOf(q);
	if (idx === -1) return null;
	return {
		before: text.slice(0, idx),
		match: text.slice(idx, idx + q.length),
		after: text.slice(idx + q.length)
	};
}
