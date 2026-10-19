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
	baseModelId: string | null;
	capabilities: string;
	contextWindow: number | null;
	maxOutputTokens: number | null;
	costTier: string | null;
	iconBadge: string | null;
	defaultModel: boolean;
	pinned: boolean;
	displayOrder: number;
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

export function filterModels(models: ModelInfo[], query: string): ModelInfo[] {
	const q = query.trim().toLowerCase();
	if (!q) return models;
	return models.filter((m) => m.displayName.toLowerCase().includes(q));
}

export function sortModels(models: ModelInfo[]): ModelInfo[] {
	return [...models].sort((a, b) => {
		if (a.pinned !== b.pinned) return a.pinned ? -1 : 1;
		if (a.defaultModel !== b.defaultModel) return a.defaultModel ? -1 : 1;
		return a.displayOrder - b.displayOrder;
	});
}
