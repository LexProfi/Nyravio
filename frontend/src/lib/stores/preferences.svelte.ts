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
import { HttpError } from '#lib/api/types.ts';
import { errorStore } from '#lib/errors/store.svelte.ts';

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

// eslint-disable-next-line prefer-const -- $state() rune requires let for Svelte 5 reactivity
let preferences: UserPreferences = $state({ ...DEFAULT_PREFERENCES });
let isLoading: boolean = $state(false);
let isSaving: boolean = $state(false);
let saveError: string | null = $state(null);
let lastSavedAt: number | null = $state(null);
let loaded: boolean = $state(false);
let requestEpoch = 0;

async function load(): Promise<void> {
	if (isLoading) return;
	isLoading = true;
	try {
		const response = await api.get<PreferencesResponse>('/api/preferences');
		applyPartial(preferences, snapshotResponse(response));
		loaded = true;
	} catch (err: unknown) {
		if (err instanceof HttpError && err.status === 401) {
			errorStore.dismissSessionExpired();
		}
		// non-fatal — user can retry
	} finally {
		isLoading = false;
	}
}

// Mutate only the properties that actually changed — Svelte 5 deep proxy
// tracks property-level reads, so only bindings that read the specific
// changed property will re-render, instead of the entire component tree.
function applyPartial(target: UserPreferences, source: Record<string, unknown>): void {
	const t = target as unknown as Record<string, unknown>;
	for (const [key, value] of Object.entries(source)) {
		if (t[key] !== value) {
			t[key] = value;
		}
	}
}

function snapshotResponse(response: PreferencesResponse): Record<string, unknown> {
	return {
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
}

async function update(
	partial: Partial<Omit<UserPreferences, 'maxCustomInstructionsLength'>>
): Promise<void> {
	const previous = { ...preferences };

	// Mutate in-place so only the changed property triggers re-render.
	applyPartial(preferences, partial as Record<string, unknown>);

	// Capture the current epoch BEFORE the await. If another update()
	// fires while this one is in flight, it increments the epoch and
	// this response becomes stale — we must not overwrite newer state.
	const epoch = ++requestEpoch;

	isSaving = true;
	saveError = null;
	try {
		const response = await api.put<PreferencesResponse>('/api/preferences', partial);
		if (epoch === requestEpoch) {
			// Reconcile server state — only touch properties that differ.
			applyPartial(preferences, snapshotResponse(response));
			lastSavedAt = Date.now();
		}
		// epoch !== requestEpoch → a newer request is in flight; discard
		// this stale response to prevent out-of-order overwrites.
	} catch (err: unknown) {
		if (epoch === requestEpoch) {
			// Rollback to previous state, property by property.
			applyPartial(preferences, previous as unknown as Record<string, unknown>);
			if (err instanceof HttpError && err.status === 401) {
				// Session expired during preferences save.  The global
				// onAuthFailure handler has already shown the full-screen
				// SessionExpiredModal, but covering the entire settings page
				// is jarring for a background save.  Dismiss the modal and
				// show an inline error so the user stays oriented.
				errorStore.dismissSessionExpired();
				saveError = 'Session expired — sign in to save changes';
			} else if (err && typeof err === 'object' && 'body' in err) {
				const body = (err as { body?: { message?: string } }).body;
				saveError = body?.message ?? 'Failed to save preferences';
			} else {
				saveError = 'Failed to save preferences';
			}
		}
		// epoch !== requestEpoch → newer request owns error handling.
	} finally {
		if (epoch === requestEpoch) {
			isSaving = false;
		}
	}
}

async function reset(): Promise<void> {
	const previous = { ...preferences };
	const maxLen = preferences.maxCustomInstructionsLength;
	applyPartial(preferences, {
		...DEFAULT_PREFERENCES,
		maxCustomInstructionsLength: maxLen
	} as unknown as Record<string, unknown>);
	isSaving = true;
	saveError = null;
	try {
		await api.delete('/api/preferences');
		lastSavedAt = Date.now();
		loaded = false;
	} catch (err: unknown) {
		applyPartial(preferences, previous as unknown as Record<string, unknown>);
		if (err instanceof HttpError && err.status === 401) {
			errorStore.dismissSessionExpired();
			saveError = 'Session expired — sign in to reset preferences';
		} else {
			saveError = 'Failed to reset preferences';
		}
	} finally {
		isSaving = false;
	}
}

function clearOnLogout(): void {
	applyPartial(preferences, { ...DEFAULT_PREFERENCES } as unknown as Record<string, unknown>);
	isLoading = false;
	isSaving = false;
	saveError = null;
	lastSavedAt = null;
	loaded = false;
	requestEpoch = 0;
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
