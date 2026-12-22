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

import { describe, it, expect, beforeEach } from 'vitest';
import { saveDraft, loadDraft, removeDraft, clearAllDrafts } from '../draftStore.svelte.ts';

describe('draftStore', () => {
	beforeEach(() => {
		localStorage.clear();
	});

	it('saves and loads a draft', () => {
		saveDraft('thread-1', 'Hello world');
		expect(loadDraft('thread-1')).toBe('Hello world');
	});

	it('returns empty string for missing draft', () => {
		expect(loadDraft('nonexistent')).toBe('');
	});

	it('returns empty string for empty threadId', () => {
		expect(loadDraft('')).toBe('');
	});

	it('removes draft on empty content', () => {
		saveDraft('thread-1', 'Hello');
		saveDraft('thread-1', '   ');
		expect(loadDraft('thread-1')).toBe('');
	});

	it('removeDraft clears a saved draft', () => {
		saveDraft('thread-1', 'Draft text');
		removeDraft('thread-1');
		expect(loadDraft('thread-1')).toBe('');
	});

	it('truncates content exceeding max length', () => {
		const longText = 'a'.repeat(60_000);
		saveDraft('thread-1', longText);
		const loaded = loadDraft('thread-1');
		expect(loaded.length).toBe(50_000);
	});

	it('clearAllDrafts removes all drafts', () => {
		saveDraft('thread-1', 'Draft A');
		saveDraft('thread-2', 'Draft B');
		localStorage.setItem('other_key', 'keep');
		clearAllDrafts();
		expect(loadDraft('thread-1')).toBe('');
		expect(loadDraft('thread-2')).toBe('');
		expect(localStorage.getItem('other_key')).toBe('keep');
	});

	it('handles multiple threads independently', () => {
		saveDraft('thread-1', 'First');
		saveDraft('thread-2', 'Second');
		expect(loadDraft('thread-1')).toBe('First');
		expect(loadDraft('thread-2')).toBe('Second');
	});

	it('overwrites existing draft', () => {
		saveDraft('thread-1', 'Old');
		saveDraft('thread-1', 'New');
		expect(loadDraft('thread-1')).toBe('New');
	});
});

it('cancels delayed writes when a draft is cleared, deleted or signed out', async () => {
	const { scheduleDraft, flushDraft } = await import('../draftStore.svelte.ts');
	scheduleDraft('one', 'saved');
	flushDraft('one');
	scheduleDraft('one', '');
	scheduleDraft('two', 'pending');
	removeDraft('two');
	flushDraft('two');
	expect(loadDraft('one')).toBe('');
	expect(loadDraft('two')).toBe('');
	scheduleDraft('three', 'pending');
	clearAllDrafts();
	flushDraft('three');
	expect(loadDraft('three')).toBe('');
});
