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

import { afterEach, expect, it, vi } from 'vitest';
import { createArtifactStore } from '../store.svelte.ts';

vi.mock('../api.ts', () => ({
	fetchThreadArtifacts: vi.fn(async () => []),
	fetchArtifact: vi.fn(async () => ({
		content: null,
		files: [{ path: 'index.html', content: 'Hi' }]
	}))
}));
vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: { createSessionGuard: () => ({ isValid: () => true }) }
}));

const store = createArtifactStore();
afterEach(() => store.clearOnLogout());

function emit(id: string, contentDelta?: string, version?: 'complete') {
	store.handleArtifactEvent('thread', {
		id,
		type: 'code',
		title: undefined,
		language: undefined,
		contentDelta,
		version
	});
}

it('keeps completed content when a sibling is blank or interrupted', () => {
	emit('one', 'valid');
	emit('one', undefined, 'complete');
	emit('two', ' ');
	emit('two', undefined, 'complete');
	emit('three', 'unfinished');
	store.finalizeStreamingArtifacts('thread');
	expect(store.getCurrentThreadArtifacts('thread').map((a) => a.artifactId)).toEqual(['one']);
	expect(store.activeArtifactId).toBe('one');
	expect(store.getActiveArtifactContent()).toBe('valid');
});

it('discards a failed opening and can reuse the handle on retry', () => {
	emit('one', 'partial');
	store.discardStreamingArtifacts('thread');
	expect(store.canvasMode).toBe('hidden');
	emit('one', 'retry');
	expect(store.getActiveArtifactContent()).toBe('retry');
});

it('retains file trees without requiring a single-file body', async () => {
	store.setActiveArtifact('one');
	expect(await store.loadArtifactContent('one')).toBe('');
	expect(store.getActiveArtifactFiles()?.[0].path).toBe('index.html');
});

it('ignores editor updates outside an active edit session', () => {
	store.startEditing('draft', 'original');
	store.updateEditedContent('revision');
	expect(store.isDirty).toBe(true);
	store.cancelEditing();
	store.updateEditedContent('late notification');
	expect(store.isDirty).toBe(false);
	expect(store.editedContent).toBeNull();
});
