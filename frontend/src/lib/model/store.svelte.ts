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

import { SvelteSet } from 'svelte/reactivity';
import { api } from '#lib/api/client.ts';
import type { ModelInfo, GroupingMode } from './types.ts';

const PINNED_KEY = 'nyravio:pinned-models';
const GROUPING_KEY = 'nyravio:model-grouping';
const MAX_PINS = 5;

interface ModelResponse {
	id: string;
	displayName: string;
	shortDescription: string | null;
	longDescription: string | null;
	baseModelId: string | null;
	providerConnectionId: string | null;
	capabilities: string;
	contextWindow: number | null;
	maxOutputTokens: number | null;
	costTier: string | null;
	iconBadge: string | null;
	defaultModel: boolean;
	pinned: boolean;
	displayOrder: number;
}

function loadPinnedIds(): Set<string> {
	try {
		const raw = localStorage.getItem(PINNED_KEY);
		if (!raw) return new Set();
		const arr = JSON.parse(raw);
		if (Array.isArray(arr)) return new Set(arr.filter((v) => typeof v === 'string'));
	} catch {
		// corrupt data
	}
	return new Set();
}

function savePinnedIds(ids: Set<string>): void {
	localStorage.setItem(PINNED_KEY, JSON.stringify([...ids]));
}

function loadGroupingMode(): GroupingMode {
	const raw = localStorage.getItem(GROUPING_KEY);
	if (raw === 'alphabetical' || raw === 'capability') return raw;
	return 'flat';
}

let models: ModelInfo[] = $state([]);
let selectedModelId: string | null = $state(null);
let isLoading: boolean = $state(false);
let pinnedModelIds: Set<string> = $state(loadPinnedIds());
let groupingMode: GroupingMode = $state(loadGroupingMode());

function toModelInfo(r: ModelResponse): ModelInfo {
	return {
		id: r.id,
		displayName: r.displayName,
		shortDescription: r.shortDescription,
		longDescription: r.longDescription ?? null,
		baseModelId: r.baseModelId,
		providerConnectionId: r.providerConnectionId ?? null,
		capabilities: r.capabilities ?? '',
		contextWindow: r.contextWindow,
		maxOutputTokens: r.maxOutputTokens,
		costTier: r.costTier,
		iconBadge: r.iconBadge,
		defaultModel: r.defaultModel,
		pinned: r.pinned,
		displayOrder: r.displayOrder
	};
}

async function loadModels(): Promise<void> {
	if (isLoading) return;
	isLoading = true;
	try {
		const response = await api.get<ModelResponse[]>('/api/models');
		models = response.map(toModelInfo);
		// Clean stale pins that reference models no longer in the list
		const validIds = new Set(models.map((m) => m.id));
		let changed = false;
		for (const id of pinnedModelIds) {
			if (!validIds.has(id)) {
				pinnedModelIds.delete(id);
				changed = true;
			}
		}
		if (changed) {
			pinnedModelIds = new SvelteSet(pinnedModelIds);
			savePinnedIds(pinnedModelIds);
		}
	} catch {
		// model loading failure is non-fatal
	} finally {
		isLoading = false;
	}
}

function selectModel(id: string): void {
	if (models.some((m) => m.id === id)) {
		selectedModelId = id;
	}
}

function clearSelection(): void {
	selectedModelId = null;
}

function togglePin(id: string): boolean {
	const next = new SvelteSet(pinnedModelIds);
	if (next.has(id)) {
		next.delete(id);
		pinnedModelIds = next;
		savePinnedIds(next);
		return false;
	}
	if (next.size >= MAX_PINS) {
		return false; // caller should show feedback
	}
	next.add(id);
	pinnedModelIds = next;
	savePinnedIds(next);
	return true;
}

function isPinned(id: string): boolean {
	return pinnedModelIds.has(id);
}

function setGroupingMode(mode: GroupingMode): void {
	groupingMode = mode;
	localStorage.setItem(GROUPING_KEY, mode);
}

function clearOnLogout(): void {
	models = [];
	selectedModelId = null;
	isLoading = false;
	pinnedModelIds = new SvelteSet();
	localStorage.removeItem(PINNED_KEY);
	groupingMode = 'flat';
	localStorage.removeItem(GROUPING_KEY);
}

function getSelectedModel(): ModelInfo | null {
	if (!selectedModelId) return null;
	return models.find((m) => m.id === selectedModelId) ?? null;
}

function getDefaultModel(): ModelInfo | null {
	return models.find((m) => m.defaultModel) ?? null;
}

function getDisplayLabel(): string {
	const selected = getSelectedModel();
	if (selected) return selected.displayName;
	const def = getDefaultModel();
	if (def) return def.displayName;
	return 'Select model';
}

export const modelStore = {
	get models() {
		return models;
	},
	get selectedModelId() {
		return selectedModelId;
	},
	get isLoading() {
		return isLoading;
	},
	get selectedModel() {
		return getSelectedModel();
	},
	get defaultModel() {
		return getDefaultModel();
	},
	get displayLabel() {
		return getDisplayLabel();
	},
	get pinnedModelIds() {
		return pinnedModelIds;
	},
	get groupingMode() {
		return groupingMode;
	},
	loadModels,
	selectModel,
	clearSelection,
	togglePin,
	isPinned,
	setGroupingMode,
	clearOnLogout
};
