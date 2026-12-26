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
import { uploadFile } from '#lib/api/client.ts';
import {
	MAX_FILE_SIZE,
	MAX_FILES_PER_MESSAGE,
	isImageType,
	type FileAttachment,
	type UploadState
} from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

let files: FileAttachment[] = $state([]);

const abortControllers = new SvelteMap<string, AbortController>();

function addFiles(fileList: FileList | File[]): string[] {
	const errors: string[] = [];
	const newFiles: File[] = Array.from(fileList);

	for (const file of newFiles) {
		if (file.size > MAX_FILE_SIZE) {
			errors.push(`${file.name}: exceeds ${MAX_FILE_SIZE / (1024 * 1024)} MB limit`);
			continue;
		}

		if (files.length >= MAX_FILES_PER_MESSAGE) {
			errors.push(`Maximum ${MAX_FILES_PER_MESSAGE} files per message`);
			break;
		}

		const localId = crypto.randomUUID();
		const contentType = file.type || 'application/octet-stream';
		const thumbnailUrl = isImageType(contentType) ? URL.createObjectURL(file) : null;

		const attachment: FileAttachment = {
			localId,
			file,
			name: file.name || 'unnamed',
			size: file.size,
			contentType,
			state: 'pending',
			progress: 0,
			speed: 0,
			error: null,
			serverId: null,
			thumbnailUrl
		};

		files = [...files, attachment];
		startUpload(localId);
	}

	return errors;
}

function removeFile(localId: string): void {
	const controller = abortControllers.get(localId);
	if (controller) {
		controller.abort();
		abortControllers.delete(localId);
	}

	const attachment = files.find((f) => f.localId === localId);
	if (attachment?.thumbnailUrl) {
		URL.revokeObjectURL(attachment.thumbnailUrl);
	}

	files = files.filter((f) => f.localId !== localId);
}

function retryFile(localId: string): void {
	const idx = files.findIndex((f) => f.localId === localId);
	if (idx === -1) return;

	const attachment = files[idx];
	if (attachment.state !== 'failed') return;

	files = files.map((f) =>
		f.localId === localId
			? { ...f, state: 'pending' as UploadState, progress: 0, speed: 0, error: null }
			: f
	);

	startUpload(localId);
}

function clearAll(): void {
	for (const controller of abortControllers.values()) {
		controller.abort();
	}
	abortControllers.clear();

	for (const attachment of files) {
		if (attachment.thumbnailUrl) {
			URL.revokeObjectURL(attachment.thumbnailUrl);
		}
	}

	files = [];
}

function restoreReady(submitted: FileAttachment[]): void {
	if (files.length) return;
	files = submitted
		.filter((f) => f.state === 'ready' && f.serverId)
		.map((f) => ({
			...f,
			thumbnailUrl: isImageType(f.contentType) ? URL.createObjectURL(f.file) : null
		}));
}

function getReadyFileIds(): string[] {
	return files.filter((f) => f.state === 'ready' && f.serverId).map((f) => f.serverId!);
}

function updateFile(localId: string, updates: Partial<FileAttachment>): void {
	files = files.map((f) => (f.localId === localId ? { ...f, ...updates } : f));
}

function startUpload(localId: string): void {
	const attachment = files.find((f) => f.localId === localId);
	if (!attachment) return;

	const controller = new AbortController();
	abortControllers.set(localId, controller);

	updateFile(localId, { state: 'uploading' });

	let lastLoaded = 0;
	let lastTime = Date.now();

	uploadFile(
		attachment.file,
		(loaded: number, total: number) => {
			const now = Date.now();
			const elapsed = (now - lastTime) / 1000;
			const byteDelta = loaded - lastLoaded;
			const speed = elapsed > 0 ? byteDelta / elapsed : 0;

			lastLoaded = loaded;
			lastTime = now;

			updateFile(localId, {
				progress: total > 0 ? (loaded / total) * 100 : 0,
				speed
			});
		},
		controller.signal
	)
		.then((response) => {
			abortControllers.delete(localId);
			updateFile(localId, {
				state: 'ready',
				progress: 100,
				speed: 0,
				serverId: response.id
			});
		})
		.catch((err: unknown) => {
			abortControllers.delete(localId);
			if (err instanceof DOMException && err.name === 'AbortError') {
				return;
			}
			updateFile(localId, {
				state: 'failed',
				progress: 0,
				speed: 0,
				error: err instanceof Error ? err.message : 'Upload failed'
			});
		});
}

registerSessionStore(clearAll);

export const uploadStore = {
	get files(): FileAttachment[] {
		return files;
	},
	get hasFiles(): boolean {
		return files.length > 0;
	},
	get allReady(): boolean {
		return files.length > 0 && files.every((f) => f.state === 'ready');
	},
	get hasPending(): boolean {
		return files.some((f) => f.state === 'pending' || f.state === 'uploading');
	},
	addFiles,
	removeFile,
	retryFile,
	clearAll,
	clearOnLogout: clearAll,
	restoreReady,
	getReadyFileIds
};
