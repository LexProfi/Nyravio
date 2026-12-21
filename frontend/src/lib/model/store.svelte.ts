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
import { browserPreferences } from '#lib/stores/browser-preferences.ts';

import { SvelteSet } from 'svelte/reactivity';
import { api } from '#lib/api/client.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { notificationStore } from '#lib/notifications/store.svelte.ts';
import type { UserPreferences } from '#lib/stores/preferences.svelte.ts';
import type { ModelInfo, GroupingMode } from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const PINNED_KEY = 'nyravio:pinned-models';
const GROUPING_KEY = 'nyravio:model-grouping';
const AUTO_ROUTING_KEY = 'nyravio:auto-routing';
const PERSONAL_DEFAULT_KEY = 'nyravio:personal-default-model';
const STALE_DEFAULT_NOTIFIED_KEY = 'nyravio:stale-default-notified';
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
		const raw = browserPreferences.getItem(PINNED_KEY);
		if (!raw) return new Set();
		const arr = JSON.parse(raw);
		if (Array.isArray(arr)) return new Set(arr.filter((v) => typeof v === 'string'));
	} catch {
		// corrupt data
	}
	return new Set();
}

function savePinnedIds(ids: Set<string>): void {
	browserPreferences.setItem(PINNED_KEY, JSON.stringify([...ids]));
}

function loadGroupingMode(): GroupingMode {
	const raw = browserPreferences.getItem(GROUPING_KEY);
	if (raw === 'alphabetical' || raw === 'capability') return raw;
	return 'flat';
}

function loadAutoRouting(): boolean {
	const raw = browserPreferences.getItem(AUTO_ROUTING_KEY);
	if (raw === 'false') return false;
	return true; // default: auto-routing on
}

function loadPersonalDefault(): string | null {
	return browserPreferences.getItem(PERSONAL_DEFAULT_KEY) || null;
}

let models: ModelInfo[] = $state([]);
let selectedModelId: string | null = $state(null);
let isLoading: boolean = $state(false);
let pinnedModelIds: Set<string> = $state(loadPinnedIds());
let groupingMode: GroupingMode = $state(loadGroupingMode());
let autoRoutingEnabled: boolean = $state(loadAutoRouting());
let personalDefaultModelId: string | null = $state(loadPersonalDefault());
let autoResolvedModelId: string | null = $state(null);

// Plain counter (not $state) — staleness guard for in-flight operations.
let generation = 0;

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
	const guard = authService.createSessionGuard();
	const gen = generation;
	isLoading = true;
	try {
		const allModels: ModelInfo[] = [];
		let cursor: string | null = null;
		let hasMore = true;
		const MAX_PAGES = 20;
		let pageCount = 0;

		while (hasMore && pageCount < MAX_PAGES) {
			pageCount++;
			const path: string = cursor
				? `/api/models?after=${encodeURIComponent(cursor)}`
				: '/api/models';
			const page: { data: ModelResponse[]; headers: Headers } =
				await api.getWithHeaders<ModelResponse[]>(path);
			if (!guard.isValid() || gen !== generation) return;

			allModels.push(...page.data.map(toModelInfo));
			hasMore = page.headers.get('X-Has-More') === 'true';
			cursor = page.headers.get('X-Next-Cursor');
		}

		models = allModels;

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
		// Stale personal default detection
		if (personalDefaultModelId && !validIds.has(personalDefaultModelId)) {
			const alreadyNotified = browserPreferences.getItem(STALE_DEFAULT_NOTIFIED_KEY);
			if (alreadyNotified !== personalDefaultModelId) {
				browserPreferences.setItem(STALE_DEFAULT_NOTIFIED_KEY, personalDefaultModelId);
				notificationStore.add({
					id: `stale-default-${Date.now()}`,
					severity: 'warning',
					title: 'Default model unavailable',
					description:
						'Your personal default model is no longer available. Auto-routing will be used instead.',
					read: false,
					dismissed: false,
					createdAt: new Date().toISOString()
				});
			}
		}
	} catch {
		// model loading failure is non-fatal
	} finally {
		if (guard.isValid()) {
			isLoading = false;
		}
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

function resolveEffectiveModel(): string | undefined {
	if (selectedModelId && models.some((m) => m.id === selectedModelId)) return selectedModelId;
	if (!autoRoutingEnabled) {
		if (personalDefaultModelId && models.some((m) => m.id === personalDefaultModelId)) {
			return personalDefaultModelId;
		}
	}
	const tenantDefault = getDefaultModel();
	if (tenantDefault) return tenantDefault.id;
	return models.length > 0 ? models[0].id : undefined;
}

function resolveEffectiveModelInfo(): ModelInfo | null {
	if (selectedModelId) {
		const m = models.find((x) => x.id === selectedModelId);
		if (m) return m;
	}
	if (!autoRoutingEnabled && personalDefaultModelId) {
		const m = models.find((x) => x.id === personalDefaultModelId);
		if (m) return m;
	}
	const tenantDefault = getDefaultModel();
	if (tenantDefault) return tenantDefault;
	return models.length > 0 ? models[0] : null;
}

function setAutoRouting(enabled: boolean): void {
	autoRoutingEnabled = enabled;
	browserPreferences.setItem(AUTO_ROUTING_KEY, String(enabled));
	if (enabled) {
		autoResolvedModelId = null;
	}
}

function setPersonalDefault(id: string): void {
	personalDefaultModelId = id;
	browserPreferences.setItem(PERSONAL_DEFAULT_KEY, id);
	browserPreferences.removeItem(STALE_DEFAULT_NOTIFIED_KEY);
}

function clearPersonalDefault(): void {
	personalDefaultModelId = null;
	browserPreferences.removeItem(PERSONAL_DEFAULT_KEY);
	browserPreferences.removeItem(STALE_DEFAULT_NOTIFIED_KEY);
}

function enableAutoMode(): void {
	setAutoRouting(true);
	selectedModelId = null;
}

function setAutoResolvedModel(id: string): void {
	autoResolvedModelId = id;
}

function syncFromPreferences(prefs: UserPreferences): void {
	if (prefs.autoRoutingEnabled !== null) {
		autoRoutingEnabled = prefs.autoRoutingEnabled;
		browserPreferences.setItem(AUTO_ROUTING_KEY, String(prefs.autoRoutingEnabled));
	}
	if (prefs.personalDefaultModelId !== undefined) {
		personalDefaultModelId = prefs.personalDefaultModelId;
		if (prefs.personalDefaultModelId) {
			browserPreferences.setItem(PERSONAL_DEFAULT_KEY, prefs.personalDefaultModelId);
		} else {
			browserPreferences.removeItem(PERSONAL_DEFAULT_KEY);
		}
	}
}

function getPersonalDefaultModel(): ModelInfo | null {
	if (!personalDefaultModelId) return null;
	return models.find((m) => m.id === personalDefaultModelId) ?? null;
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
	browserPreferences.setItem(GROUPING_KEY, mode);
}

function clearOnLogout(): void {
	generation++;
	models = [];
	selectedModelId = null;
	isLoading = false;
	pinnedModelIds = new SvelteSet();
	browserPreferences.removeItem(PINNED_KEY);
	groupingMode = 'flat';
	browserPreferences.removeItem(GROUPING_KEY);
	autoRoutingEnabled = true;
	browserPreferences.removeItem(AUTO_ROUTING_KEY);
	personalDefaultModelId = null;
	browserPreferences.removeItem(PERSONAL_DEFAULT_KEY);
	browserPreferences.removeItem(STALE_DEFAULT_NOTIFIED_KEY);
	autoResolvedModelId = null;
}

function getSelectedModel(): ModelInfo | null {
	if (!selectedModelId) return null;
	return models.find((m) => m.id === selectedModelId) ?? null;
}

function getDefaultModel(): ModelInfo | null {
	return models.find((m) => m.defaultModel) ?? null;
}

function getDisplayLabel(): string {
	if (autoRoutingEnabled && !selectedModelId) {
		if (autoResolvedModelId) {
			const resolved = models.find((m) => m.id === autoResolvedModelId);
			if (resolved) return resolved.displayName;
		}
		return 'Auto';
	}
	const selected = getSelectedModel();
	if (selected) return selected.displayName;
	const personalDefault = getPersonalDefaultModel();
	if (personalDefault) return personalDefault.displayName;
	const def = getDefaultModel();
	if (def) return def.displayName;
	return 'Select model';
}

registerSessionStore(clearOnLogout);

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
	get autoRoutingEnabled() {
		return autoRoutingEnabled;
	},
	get personalDefaultModelId() {
		return personalDefaultModelId;
	},
	get isAutoMode() {
		return autoRoutingEnabled && !selectedModelId;
	},
	get autoResolvedModelId() {
		return autoResolvedModelId;
	},
	get personalDefaultModel() {
		return getPersonalDefaultModel();
	},
	loadModels,
	selectModel,
	clearSelection,
	resolveEffectiveModel,
	resolveEffectiveModelInfo,
	setAutoRouting,
	setPersonalDefault,
	clearPersonalDefault,
	enableAutoMode,
	setAutoResolvedModel,
	syncFromPreferences,
	togglePin,
	isPinned,
	setGroupingMode,
	clearOnLogout
};
