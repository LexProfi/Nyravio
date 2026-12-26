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

import { describe, it, expect, vi, beforeEach } from 'vitest';
import { MAX_FILE_SIZE, MAX_FILES_PER_MESSAGE } from '../types.ts';

vi.mock('#lib/api/client.ts', () => ({
	uploadFile: vi.fn().mockResolvedValue({
		id: 'server-file-1',
		originalFilename: 'test.txt',
		fileSize: 1024,
		contentType: 'text/plain',
		status: 'READY',
		createdAt: '2026-10-19T00:00:00Z'
	})
}));

function makeFile(name: string, size: number, type = 'text/plain'): File {
	const content = new Uint8Array(Math.min(size, 64));
	const file = new File([content], name, { type });
	Object.defineProperty(file, 'size', { value: size });
	return file;
}

describe('upload store', () => {
	let uploadStore: typeof import('../store.svelte.ts').uploadStore;

	beforeEach(async () => {
		vi.resetModules();
		const mod = await import('../store.svelte.ts');
		uploadStore = mod.uploadStore;
		uploadStore.clearAll();
	});

	it('starts with no files', () => {
		expect(uploadStore.files).toEqual([]);
		expect(uploadStore.hasFiles).toBe(false);
	});

	it('addFiles creates attachment entries', () => {
		const file = makeFile('test.txt', 1024);
		uploadStore.addFiles([file]);

		expect(uploadStore.files.length).toBe(1);
		expect(uploadStore.files[0].name).toBe('test.txt');
		expect(uploadStore.files[0].size).toBe(1024);
		expect(uploadStore.hasFiles).toBe(true);
	});

	it('rejects oversized files', () => {
		const file = makeFile('big.bin', MAX_FILE_SIZE + 1);
		const errors = uploadStore.addFiles([file]);

		expect(errors.length).toBe(1);
		expect(errors[0]).toContain('exceeds');
		expect(uploadStore.files.length).toBe(0);
	});

	it('rejects files beyond max count', () => {
		const files: File[] = [];
		for (let i = 0; i < MAX_FILES_PER_MESSAGE + 2; i++) {
			files.push(makeFile(`file-${i}.txt`, 100));
		}
		const errors = uploadStore.addFiles(files);

		expect(errors.length).toBeGreaterThan(0);
		expect(errors.some((e) => e.includes('Maximum'))).toBe(true);
		expect(uploadStore.files.length).toBe(MAX_FILES_PER_MESSAGE);
	});

	it('removeFile removes from list', () => {
		const file = makeFile('test.txt', 1024);
		uploadStore.addFiles([file]);
		const localId = uploadStore.files[0].localId;

		uploadStore.removeFile(localId);
		expect(uploadStore.files.length).toBe(0);
	});

	it('clearAll removes all files', () => {
		uploadStore.addFiles([makeFile('a.txt', 100), makeFile('b.txt', 200)]);
		expect(uploadStore.files.length).toBe(2);

		uploadStore.clearAll();
		expect(uploadStore.files.length).toBe(0);
		expect(uploadStore.hasFiles).toBe(false);
	});

	it('getReadyFileIds returns server IDs of ready files', async () => {
		const file = makeFile('test.txt', 1024);
		uploadStore.addFiles([file]);

		await vi.waitFor(
			() => {
				expect(uploadStore.files[0]?.state).toBe('ready');
			},
			{ timeout: 2000 }
		);

		const ids = uploadStore.getReadyFileIds();
		expect(ids).toEqual(['server-file-1']);
		const submitted = [...uploadStore.files];
		uploadStore.clearAll();
		uploadStore.restoreReady(submitted);
		expect(uploadStore.getReadyFileIds()).toEqual(ids);
		uploadStore.clearAll();
		uploadStore.addFiles([makeFile('next.txt', 30)]);
		uploadStore.restoreReady(submitted);
		expect(uploadStore.files.map((f) => f.name)).toEqual(['next.txt']);
	});

	it('generates thumbnail URLs for image files', () => {
		const createObjectURL = vi.fn(() => 'blob:thumb-url');
		vi.stubGlobal('URL', { ...URL, createObjectURL, revokeObjectURL: vi.fn() });

		const img = makeFile('photo.png', 1024, 'image/png');
		uploadStore.addFiles([img]);

		expect(uploadStore.files[0].thumbnailUrl).toBeTruthy();
		vi.unstubAllGlobals();
	});

	it('does not generate thumbnail for non-image files', () => {
		const file = makeFile('doc.pdf', 1024, 'application/pdf');
		uploadStore.addFiles([file]);

		expect(uploadStore.files[0].thumbnailUrl).toBeNull();
	});

	it('retryFile resets failed state and re-uploads', async () => {
		const { uploadFile } = await import('#lib/api/client.ts');
		vi.mocked(uploadFile).mockRejectedValueOnce(new Error('Network error')).mockResolvedValueOnce({
			id: 'server-file-retry',
			originalFilename: 'test.txt',
			fileSize: 1024,
			contentType: 'text/plain',
			status: 'READY',
			createdAt: '2026-10-19T00:00:00Z'
		});

		const file = makeFile('test.txt', 1024);
		uploadStore.addFiles([file]);

		await vi.waitFor(
			() => {
				expect(uploadStore.files[0]?.state).toBe('failed');
			},
			{ timeout: 2000 }
		);

		uploadStore.retryFile(uploadStore.files[0].localId);

		await vi.waitFor(
			() => {
				expect(uploadStore.files[0]?.state).toBe('ready');
			},
			{ timeout: 2000 }
		);

		expect(uploadStore.files[0].serverId).toBe('server-file-retry');
	});

	it('hasPending is true during upload', async () => {
		const { uploadFile } = vi.mocked(await import('#lib/api/client.ts'));
		uploadFile.mockReturnValue(new Promise(() => {}));

		uploadStore.addFiles([makeFile('slow.txt', 100)]);
		expect(uploadStore.hasPending).toBe(true);
	});
});
