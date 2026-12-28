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

import { SvelteMap } from 'svelte/reactivity';
import { registerSessionStore } from '#lib/session/registry.ts';
import { authService } from '#lib/auth/service.svelte.ts';

export function draftKey(context: string): string {
	const user = authService.user;
	return user && context ? JSON.stringify([user.id, context]) : '';
}

// A pending save belongs to the original key even during route teardown.
const pending = new SvelteMap<string, { text: string; timer: number }>();

function cancelPending(key: string) {
	const item = pending.get(key);
	if (item) {
		clearTimeout(item.timer);
		pending.delete(key);
	}
}

export function scheduleDraft(key: string, text: string) {
	if (!key) return;
	cancelPending(key);
	if (!text.trim()) return removeDraft(key);
	pending.set(key, { text, timer: window.setTimeout(() => flushDraft(key), 2000) });
}

export function flushDraft(key: string) {
	const item = pending.get(key);
	if (item) saveDraft(key, item.text);
}

const STORAGE_KEY_PREFIX = 'nyravio_draft_';
const MAX_DRAFT_LENGTH = 50_000;

/**
 * Save a composer draft for a conversation.
 * Limit persisted text to MAX_DRAFT_LENGTH.
 */
export function saveDraft(threadId: string, content: string): void {
	cancelPending(threadId);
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
		return pending.get(threadId)?.text ?? localStorage.getItem(STORAGE_KEY_PREFIX + threadId) ?? '';
	} catch {
		return '';
	}
}

/**
 * Remove a draft after successful send.
 */
export function removeDraft(threadId: string): void {
	cancelPending(threadId);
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
	for (const key of pending.keys()) cancelPending(key);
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
