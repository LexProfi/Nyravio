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
import type { ArtifactFull } from '../types.ts';
import { createArtifactVersion, fetchArtifactVersion } from '../api.ts';
import { artifactPreview, MAX_DISPLAY_SIZE } from '../../components/artifact/artifact-format.ts';
import { createArtifactStore } from '../store.svelte.ts';

vi.mock('../api.ts', () => ({
	fetchArtifactVersion: vi.fn(),
	createArtifactVersion: vi.fn(async () => ({ version: 4 })),
	fetchThreadArtifacts: vi.fn(async () => [{ artifactId: 'one', version: 3 }]),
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

it('keeps completed content when a sibling is blank or interrupted', async () => {
	emit('one', 'valid');
	emit('one', undefined, 'complete');
	emit('two', ' ');
	emit('two', undefined, 'complete');
	emit('three', 'unfinished');
	await store.finalizeStreamingArtifacts('thread');
	expect(store.getCurrentThreadArtifacts('thread')[0]).toMatchObject({ version: 3 });
	expect(store.getCurrentThreadArtifacts('thread').map((a) => a.artifactId)).toEqual(['one']);
	expect(store.activeArtifactId).toBe('one');
	expect(store.getActiveArtifactContent()).toBeNull(); // fetch the persisted body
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

it('keeps a complete draft and rebases typing during a save on the confirmed version', async () => {
	const body = 'x\n' + 'y'.repeat(MAX_DISPLAY_SIZE - 3) + '🌏tail';
	expect(artifactPreview(body)).toEqual(body.slice(0, MAX_DISPLAY_SIZE - 1));
	store.startEditing('one', body, 1);
	store.updateEditedContent('first' + body);
	const pending = store.saveEditedContent('one', 1);
	store.updateEditedContent('first' + body + 'last');
	expect(await pending).toBe(true);
	expect(store.isDirty).toBe(true);
	await store.saveEditedContent('one', 1);
	expect(createArtifactVersion).toHaveBeenNthCalledWith(1, 'one', 'first' + body, 1);
	expect(createArtifactVersion).toHaveBeenNthCalledWith(2, 'one', 'first' + body + 'last', 4);
});

it('shares pending version reads between history and comparison', async () => {
	const read = vi
		.mocked(fetchArtifactVersion)
		.mockReset()
		.mockResolvedValue({ content: 'source' } as ArtifactFull);
	await Promise.all([store.selectVersion('one', 1), store.startDiff('one', 1, 2)]);
	expect(read).toHaveBeenCalledTimes(2);
	expect(store.getVersionContent('one', 1)).toBe('source');
});

it('keeps a newer comparison open when an earlier version fails', async () => {
	const pending = Promise.withResolvers<ArtifactFull>();
	vi.mocked(fetchArtifactVersion)
		.mockReset()
		.mockReturnValueOnce(pending.promise)
		.mockResolvedValue({ content: 'source' } as ArtifactFull);
	const first = store.startDiff('one', 1, 2);
	await store.startDiff('one', 2, 3);
	pending.reject(new Error('gone'));
	await first;
	expect(store.diffMode).toBe('side-by-side');
	vi.mocked(fetchArtifactVersion).mockRejectedValueOnce(new Error('offline'));
	await store.startDiff('one', 1, 3);
	expect(store.diffLoadFailed).toBe(true);
	await store.startDiff('one', 1, 3);
	expect(store.diffLoadFailed).toBe(false);
});

it('waits for metadata, accepts a metadata-only event and keeps stopped markup out of the cache', () => {
	const event = {
		id: 'new',
		title: undefined,
		language: undefined,
		contentDelta: undefined,
		version: undefined
	};
	store.handleArtifactEvent('thread', { ...event, contentDelta: '<main>' });
	expect(store.getCurrentThreadArtifacts('thread')[0].type).toBeNull();
	store.handleArtifactEvent('thread', {
		...event,
		type: 'interactive_component',
		language: 'html'
	});
	store.handleArtifactEvent('thread', { ...event, contentDelta: 'body' });
	expect(store.getCurrentThreadArtifacts('thread')[0]).toMatchObject({
		type: 'interactive_component',
		language: 'html',
		content: '<main>body'
	});
	store.discardStreamingArtifacts('thread', true);
	expect(store.getActiveArtifactContent()).toBeNull();
	expect(store.interrupted?.content).toBe('<main>body');
	expect(store.activeStreaming).toBe(false);
	emit('new', 'standalone');
	expect(store.interrupted).toBeNull();
	expect(store.getActiveArtifactContent()).toBe('standalone');
});

it('does not present a completed stream as a saved page when the catalogue omits it', async () => {
	store.handleArtifactEvent('thread', {
		id: 'missing',
		type: 'document',
		language: 'html',
		title: 'Draft',
		contentDelta: '<main>Unsaved</main>',
		version: 'complete'
	});
	await store.finalizeStreamingArtifacts('thread');
	expect(store.interrupted?.content).toBe('<main>Unsaved</main>');
	expect(store.activeArtifactId).toBe('one');
	expect(store.getActiveArtifactContent()).toBeNull();
});
