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
import { authService } from '#lib/auth/service.svelte.ts';
import { errorStore } from '#lib/errors/store.svelte.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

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
	customInstructionsEnabled?: boolean;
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
	customInstructionsEnabled?: boolean;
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

// Session guard is provided by authService.createSessionGuard() —
// no store-local token needed. The centralized generation counter
// prevents cross-session state contamination.

// Sequential operation queue: at most one PUT/DELETE in flight at a time.
// While an operation is in flight, incoming mutations queue up and are
// processed when the current operation completes. A queued reset cancels
// any pending put (reset supersedes partial updates).
type QueuedOperation =
	| { type: 'put'; partial: Record<string, unknown>; rollback: Record<string, unknown> }
	| { type: 'reset'; rollback: Record<string, unknown> };
let saveInFlight = false;
let queuedOp: QueuedOperation | null = null;

async function load(): Promise<void> {
	if (isLoading || saveInFlight) return;
	isLoading = true;
	const guard = authService.createSessionGuard();
	try {
		const response = await api.get<PreferencesResponse>('/api/preferences');
		if (!guard.isValid()) return;
		if (saveInFlight || queuedOp) {
			loaded = true;
			return;
		}
		applyPartial(preferences, snapshotResponse(response));
		loaded = true;
		saveError = null;
	} catch (err: unknown) {
		if (!guard.isValid()) return;
		if (err instanceof HttpError && err.status === 401) {
			saveError = 'Session expired — sign in to load preferences';
		}
	} finally {
		if (guard.isValid()) {
			isLoading = false;
		}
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
		customInstructionsEnabled: response.customInstructionsEnabled ?? true,
		maxCustomInstructionsLength: response.maxCustomInstructionsLength
	};
}

async function update(
	partial: Partial<Omit<UserPreferences, 'maxCustomInstructionsLength'>>
): Promise<void> {
	if (saveInFlight) {
		// An operation is already in progress — accumulate this partial into
		// the queue instead of firing a concurrent PUT. Keep the earliest
		// rollback snapshot so failure restores the true pre-mutation state.
		if (queuedOp?.type === 'reset') {
			// A reset is queued but the user is already making new changes on
			// top of the default state. Convert the reset to a full-state put
			// that sends every field (defaults + partial). The backend treats
			// each present field as an explicit set, so null values clear the
			// field — equivalent to DELETE then PUT-partial in one request.
			applyPartial(preferences, partial as Record<string, unknown>);
			const fullState: Record<string, unknown> = {
				...(DEFAULT_PREFERENCES as unknown as Record<string, unknown>),
				...(partial as Record<string, unknown>)
			};
			delete fullState.maxCustomInstructionsLength;
			delete fullState.customInstructionsEnabled;
			queuedOp = {
				type: 'put',
				partial: fullState,
				rollback: queuedOp.rollback
			};
			return;
		}
		const rollback = { ...preferences };
		applyPartial(preferences, partial as Record<string, unknown>);
		queuedOp = {
			type: 'put',
			partial: {
				...(queuedOp?.type === 'put' ? queuedOp.partial : {}),
				...(partial as Record<string, unknown>)
			},
			rollback: (queuedOp?.type === 'put' ? queuedOp.rollback : null) ?? rollback
		};
		return;
	}

	// Snapshot before optimistic mutation so rollback restores the real prior state.
	const rollback = { ...preferences };
	// Apply optimistic update immediately so the UI reflects the change.
	applyPartial(preferences, partial as Record<string, unknown>);

	await doSave(partial as Record<string, unknown>, rollback);
}

async function doSave(
	partial: Record<string, unknown>,
	rollback?: Record<string, unknown>
): Promise<void> {
	const guard = authService.createSessionGuard();
	const previous = rollback ?? { ...preferences };

	saveInFlight = true;
	isSaving = true;
	saveError = null;

	try {
		const response = await api.put<PreferencesResponse>('/api/preferences', partial);
		if (!guard.isValid()) return;
		applyPartial(preferences, snapshotResponse(response));
		if (queuedOp) {
			queuedOp.rollback = { ...preferences } as unknown as Record<string, unknown>;
		}
		reapplyQueuedOptimistic();
		lastSavedAt = Date.now();
	} catch (err: unknown) {
		const is401 = err instanceof HttpError && err.status === 401;
		if (!is401 && !guard.isValid()) return;
		applyPartial(preferences, previous as unknown as Record<string, unknown>);
		if (queuedOp) {
			queuedOp.rollback = { ...preferences } as unknown as Record<string, unknown>;
		}
		reapplyQueuedOptimistic();
		if (is401) {
			saveError = 'Session expired — sign in to save changes';
			errorStore.dismissSessionExpired();
		} else if (err && typeof err === 'object' && 'body' in err) {
			const body = (err as { body?: { message?: string } }).body;
			saveError = body?.message ?? 'Failed to save preferences';
		} else {
			saveError = 'Failed to save preferences';
		}
	} finally {
		if (guard.isValid() || saveError) {
			saveInFlight = false;
			if (guard.isValid()) {
				await drainQueue();
			}
		}
	}
}

async function reset(): Promise<void> {
	const rollback = { ...preferences };
	const maxLen = preferences.maxCustomInstructionsLength;

	// Apply optimistic reset immediately.
	applyPartial(preferences, {
		...DEFAULT_PREFERENCES,
		maxCustomInstructionsLength: maxLen
	} as unknown as Record<string, unknown>);

	if (saveInFlight) {
		// Serialize through the queue — reset supersedes any pending put.
		queuedOp = { type: 'reset', rollback };
		return;
	}

	await doReset(rollback);
}

async function doReset(rollback: Record<string, unknown>): Promise<void> {
	const guard = authService.createSessionGuard();

	saveInFlight = true;
	isSaving = true;
	saveError = null;

	try {
		await api.delete('/api/preferences');
		if (!guard.isValid()) return;
		if (queuedOp) {
			queuedOp.rollback = {
				...DEFAULT_PREFERENCES,
				maxCustomInstructionsLength: preferences.maxCustomInstructionsLength
			} as unknown as Record<string, unknown>;
		}
		lastSavedAt = Date.now();
		loaded = false;
	} catch (err: unknown) {
		if (!guard.isValid()) return;
		applyPartial(preferences, rollback);
		if (queuedOp) {
			queuedOp.rollback = { ...preferences } as unknown as Record<string, unknown>;
		}
		reapplyQueuedOptimistic();
		if (err instanceof HttpError && err.status === 401) {
			saveError = 'Session expired — sign in to reset preferences';
		} else {
			saveError = 'Failed to reset preferences';
		}
	} finally {
		if (guard.isValid()) {
			saveInFlight = false;
			await drainQueue();
		}
	}
}

function reapplyQueuedOptimistic(): void {
	if (!queuedOp) return;
	if (queuedOp.type === 'put') {
		applyPartial(preferences, queuedOp.partial);
	} else if (queuedOp.type === 'reset') {
		const maxLen = preferences.maxCustomInstructionsLength;
		applyPartial(preferences, {
			...DEFAULT_PREFERENCES,
			maxCustomInstructionsLength: maxLen
		} as unknown as Record<string, unknown>);
	}
}

async function drainQueue(): Promise<void> {
	if (!queuedOp) {
		isSaving = false;
		return;
	}
	const op = queuedOp;
	queuedOp = null;
	if (op.type === 'reset') {
		await doReset(op.rollback);
	} else {
		await doSave(op.partial, op.rollback);
	}
}

function clearOnLogout(): void {
	// authService.advanceSession() already invalidated all guards from
	// the previous session — in-flight callbacks will early-return.
	queuedOp = null;
	saveInFlight = false;

	applyPartial(preferences, { ...DEFAULT_PREFERENCES } as unknown as Record<string, unknown>);
	isLoading = false;
	isSaving = false;
	saveError = null;
	lastSavedAt = null;
	loaded = false;
}

registerSessionStore(clearOnLogout);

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
