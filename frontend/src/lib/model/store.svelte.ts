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

import { api } from '#lib/api/client.ts';
import type { ModelInfo } from './types.ts';

interface ModelResponse {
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

let models: ModelInfo[] = $state([]);
let selectedModelId: string | null = $state(null);
let isLoading: boolean = $state(false);

function toModelInfo(r: ModelResponse): ModelInfo {
	return {
		id: r.id,
		displayName: r.displayName,
		shortDescription: r.shortDescription,
		baseModelId: r.baseModelId,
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

function clearOnLogout(): void {
	models = [];
	selectedModelId = null;
	isLoading = false;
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
	loadModels,
	selectModel,
	clearSelection,
	clearOnLogout
};
