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

import { registerSessionStore } from '#lib/session/registry.ts';

const STORAGE_KEY_PREFIX = 'nyravio_draft_';
const MAX_DRAFT_LENGTH = 50_000;

/**
 * Save a composer draft for a conversation.
 * Silently drops content exceeding MAX_DRAFT_LENGTH.
 */
export function saveDraft(threadId: string, content: string): void {
	if (!threadId || !content.trim()) {
		removeDraft(threadId);
		return;
	}
	const text = content.length > MAX_DRAFT_LENGTH ? content.slice(0, MAX_DRAFT_LENGTH) : content;
	try {
		localStorage.setItem(STORAGE_KEY_PREFIX + threadId, text);
	} catch {
		// localStorage full — silently ignore per spec
	}
}

/**
 * Load a saved draft for a conversation. Returns empty string if none.
 */
export function loadDraft(threadId: string): string {
	if (!threadId) return '';
	try {
		return localStorage.getItem(STORAGE_KEY_PREFIX + threadId) ?? '';
	} catch {
		return '';
	}
}

/**
 * Remove a draft after successful send.
 */
export function removeDraft(threadId: string): void {
	if (!threadId) return;
	try {
		localStorage.removeItem(STORAGE_KEY_PREFIX + threadId);
	} catch {
		// ignore
	}
}

/**
 * Clear all drafts (e.g., on logout).
 */
export function clearAllDrafts(): void {
	try {
		const keys: string[] = [];
		for (let i = 0; i < localStorage.length; i++) {
			const key = localStorage.key(i);
			if (key?.startsWith(STORAGE_KEY_PREFIX)) keys.push(key);
		}
		for (const key of keys) {
			localStorage.removeItem(key);
		}
	} catch {
		// ignore
	}
}

registerSessionStore(clearAllDrafts);
