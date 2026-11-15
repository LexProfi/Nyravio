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

export type Verbosity = 'CONCISE' | 'BALANCED' | 'DETAILED';
export type Formality = 'CASUAL' | 'NEUTRAL' | 'FORMAL';
export type CodeStyle = 'MINIMAL' | 'STANDARD' | 'VERBOSE';
export type SendBehavior = 'ENTER_SENDS' | 'MODIFIER_SENDS';
export type MessageFontSize = 'SMALL' | 'MEDIUM' | 'LARGE';
export type CodeBlockTheme = 'LIGHT' | 'DARK' | 'AUTO';
export type ThinkingBlockDefault = 'AUTO_COLLAPSE' | 'ALWAYS_EXPANDED' | 'ALWAYS_COLLAPSED';

export interface UserPreferences {
	customInstructions: string | null;
	verbosity: Verbosity | null;
	formality: Formality | null;
	codeStyle: CodeStyle | null;
	preferredResponseLanguage: string | null;
	autoRoutingEnabled: boolean | null;
	personalDefaultModelId: string | null;
	sendBehavior: SendBehavior | null;
	messageFontSize: MessageFontSize | null;
	codeBlockTheme: CodeBlockTheme | null;
	autoTitleEnabled: boolean | null;
	autoScrollEnabled: boolean | null;
	notificationSound: boolean | null;
	thinkingBlockDefault: ThinkingBlockDefault | null;
	notifySharedConversation: boolean | null;
	notifySystemAnnouncements: boolean | null;
	notifyQuotaWarnings: boolean | null;
	customKeybindings: string | null;
	maxCustomInstructionsLength: number;
}

interface PreferencesResponse {
	customInstructions: string | null;
	verbosity: Verbosity | null;
	formality: Formality | null;
	codeStyle: CodeStyle | null;
	preferredResponseLanguage: string | null;
	autoRoutingEnabled: boolean | null;
	personalDefaultModelId: string | null;
	sendBehavior: SendBehavior | null;
	messageFontSize: MessageFontSize | null;
	codeBlockTheme: CodeBlockTheme | null;
	autoTitleEnabled: boolean | null;
	autoScrollEnabled: boolean | null;
	notificationSound: boolean | null;
	thinkingBlockDefault: ThinkingBlockDefault | null;
	notifySharedConversation: boolean | null;
	notifySystemAnnouncements: boolean | null;
	notifyQuotaWarnings: boolean | null;
	customKeybindings: string | null;
	maxCustomInstructionsLength: number;
}

const DEFAULT_PREFERENCES: UserPreferences = {
	customInstructions: null,
	verbosity: null,
	formality: null,
	codeStyle: null,
	preferredResponseLanguage: null,
	autoRoutingEnabled: null,
	personalDefaultModelId: null,
	sendBehavior: null,
	messageFontSize: null,
	codeBlockTheme: null,
	autoTitleEnabled: null,
	autoScrollEnabled: null,
	notificationSound: null,
	thinkingBlockDefault: null,
	notifySharedConversation: null,
	notifySystemAnnouncements: null,
	notifyQuotaWarnings: null,
	customKeybindings: null,
	maxCustomInstructionsLength: 2000
};

let preferences: UserPreferences = $state({ ...DEFAULT_PREFERENCES });
let isLoading: boolean = $state(false);
let isSaving: boolean = $state(false);
let saveError: string | null = $state(null);
let lastSavedAt: number | null = $state(null);
let loaded: boolean = $state(false);

async function load(): Promise<void> {
	if (isLoading) return;
	isLoading = true;
	try {
		const response = await api.get<PreferencesResponse>('/api/preferences');
		preferences = {
			customInstructions: response.customInstructions,
			verbosity: response.verbosity,
			formality: response.formality,
			codeStyle: response.codeStyle,
			preferredResponseLanguage: response.preferredResponseLanguage,
			autoRoutingEnabled: response.autoRoutingEnabled ?? null,
			personalDefaultModelId: response.personalDefaultModelId ?? null,
			sendBehavior: response.sendBehavior ?? null,
			messageFontSize: response.messageFontSize ?? null,
			codeBlockTheme: response.codeBlockTheme ?? null,
			autoTitleEnabled: response.autoTitleEnabled ?? null,
			autoScrollEnabled: response.autoScrollEnabled ?? null,
			notificationSound: response.notificationSound ?? null,
			thinkingBlockDefault: response.thinkingBlockDefault ?? null,
			notifySharedConversation: response.notifySharedConversation ?? null,
			notifySystemAnnouncements: response.notifySystemAnnouncements ?? null,
			notifyQuotaWarnings: response.notifyQuotaWarnings ?? null,
			customKeybindings: response.customKeybindings ?? null,
			maxCustomInstructionsLength: response.maxCustomInstructionsLength
		};
		loaded = true;
	} catch {
		// non-fatal — user can retry
	} finally {
		isLoading = false;
	}
}

async function update(
	partial: Partial<Omit<UserPreferences, 'maxCustomInstructionsLength'>>
): Promise<void> {
	const previous = { ...preferences };

	// Only reassign the reactive object if values actually differ —
	// avoids a full component-tree re-render for a no-op change.
	const current = preferences as unknown as Record<string, unknown>;
	const needsOptimisticUpdate = Object.entries(partial).some(
		([key, value]) => current[key] !== value
	);
	if (needsOptimisticUpdate) {
		preferences = { ...previous, ...partial };
	}

	isSaving = true;
	saveError = null;
	try {
		const response = await api.put<PreferencesResponse>('/api/preferences', partial);
		const fromServer: UserPreferences = {
			customInstructions: response.customInstructions,
			verbosity: response.verbosity,
			formality: response.formality,
			codeStyle: response.codeStyle,
			preferredResponseLanguage: response.preferredResponseLanguage,
			autoRoutingEnabled: response.autoRoutingEnabled ?? null,
			personalDefaultModelId: response.personalDefaultModelId ?? null,
			sendBehavior: response.sendBehavior ?? null,
			messageFontSize: response.messageFontSize ?? null,
			codeBlockTheme: response.codeBlockTheme ?? null,
			autoTitleEnabled: response.autoTitleEnabled ?? null,
			autoScrollEnabled: response.autoScrollEnabled ?? null,
			notificationSound: response.notificationSound ?? null,
			thinkingBlockDefault: response.thinkingBlockDefault ?? null,
			notifySharedConversation: response.notifySharedConversation ?? null,
			notifySystemAnnouncements: response.notifySystemAnnouncements ?? null,
			notifyQuotaWarnings: response.notifyQuotaWarnings ?? null,
			customKeybindings: response.customKeybindings ?? null,
			maxCustomInstructionsLength: response.maxCustomInstructionsLength
		};
		if (JSON.stringify(fromServer) !== JSON.stringify(preferences)) {
			preferences = fromServer;
		}
		lastSavedAt = Date.now();
	} catch (err: unknown) {
		preferences = previous;
		if (err && typeof err === 'object' && 'body' in err) {
			const body = (err as { body?: { message?: string } }).body;
			saveError = body?.message ?? 'Failed to save preferences';
		} else {
			saveError = 'Failed to save preferences';
		}
	} finally {
		isSaving = false;
	}
}

async function reset(): Promise<void> {
	const previous = { ...preferences };
	const maxLen = preferences.maxCustomInstructionsLength;
	preferences = { ...DEFAULT_PREFERENCES, maxCustomInstructionsLength: maxLen };
	isSaving = true;
	saveError = null;
	try {
		await api.delete('/api/preferences');
		lastSavedAt = Date.now();
		loaded = false;
	} catch {
		preferences = previous;
		saveError = 'Failed to reset preferences';
	} finally {
		isSaving = false;
	}
}

function clearOnLogout(): void {
	preferences = { ...DEFAULT_PREFERENCES };
	isLoading = false;
	isSaving = false;
	saveError = null;
	lastSavedAt = null;
	loaded = false;
}

export const preferencesStore = {
	get preferences() {
		return preferences;
	},
	get isLoading() {
		return isLoading;
	},
	get isSaving() {
		return isSaving;
	},
	get saveError() {
		return saveError;
	},
	get lastSavedAt() {
		return lastSavedAt;
	},
	get loaded() {
		return loaded;
	},
	load,
	update,
	reset,
	clearOnLogout
};
