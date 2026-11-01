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

import type {
	Corpus,
	CorpusFile,
	CorpusUploadEntry,
	CreateCorpusRequest,
	UpdateCorpusRequest,
	FileIngestionDetail
} from './types.ts';
import * as corpusApi from './api.ts';

let corpora: Corpus[] = $state([]);
let currentCorpus: Corpus | null = $state(null);
let corpusFiles: CorpusFile[] = $state([]);
let isLoading = $state(false);
let isLoadingFiles = $state(false);
let error: string | null = $state(null);
let totalElements = $state(0);
let totalPages = $state(0);
let currentPage = $state(0);
let fileTotalElements = $state(0);
let fileTotalPages = $state(0);
let fileCurrentPage = $state(0);
const pageSize = 20;
let searchQuery = $state('');
let scopeFilter = $state('');
let fileSearchQuery = $state('');
let uploads: CorpusUploadEntry[] = $state([]);
let pollingTimer: ReturnType<typeof setInterval> | null = null;

async function loadCorpora(page = 0) {
	isLoading = true;
	error = null;
	try {
		const result = await corpusApi.listCorpora({
			page,
			size: pageSize,
			scope: scopeFilter || undefined,
			search: searchQuery || undefined
		});
		corpora = result.content;
		totalElements = result.totalElements;
		totalPages = result.totalPages;
		currentPage = result.number;
	} catch {
		error = 'Failed to load collections.';
	} finally {
		isLoading = false;
	}
}

async function createCorpus(req: CreateCorpusRequest): Promise<Corpus | null> {
	try {
		const corpus = await corpusApi.createCorpus(req);
		await loadCorpora(currentPage);
		return corpus;
	} catch {
		error = 'Failed to create collection.';
		return null;
	}
}

async function updateCorpus(id: string, req: UpdateCorpusRequest): Promise<Corpus | null> {
	try {
		const corpus = await corpusApi.updateCorpus(id, req);
		await loadCorpora(currentPage);
		if (currentCorpus?.id === id) {
			currentCorpus = corpus;
		}
		return corpus;
	} catch {
		error = 'Failed to update collection.';
		return null;
	}
}

async function deleteCorpus(id: string): Promise<boolean> {
	try {
		await corpusApi.deleteCorpus(id);
		await loadCorpora(currentPage);
		if (currentCorpus?.id === id) {
			currentCorpus = null;
		}
		return true;
	} catch {
		error = 'Failed to delete collection.';
		return false;
	}
}

async function toggleEnabled(id: string, enabled: boolean): Promise<boolean> {
	try {
		await corpusApi.toggleEnabled(id, enabled);
		await loadCorpora(currentPage);
		if (currentCorpus?.id === id) {
			currentCorpus = { ...currentCorpus, enabled };
		}
		return true;
	} catch {
		error = 'Failed to update collection status.';
		return false;
	}
}

async function loadCorpusDetail(id: string) {
	isLoading = true;
	error = null;
	try {
		currentCorpus = await corpusApi.getCorpus(id);
	} catch {
		error = 'Failed to load collection details.';
		currentCorpus = null;
	} finally {
		isLoading = false;
	}
}

async function loadCorpusFiles(corpusId: string, page = 0) {
	isLoadingFiles = true;
	error = null;
	try {
		const result = await corpusApi.listCorpusFiles(corpusId, {
			page,
			size: pageSize
		});
		corpusFiles = result.content;
		fileTotalElements = result.totalElements;
		fileTotalPages = result.totalPages;
		fileCurrentPage = result.number;
	} catch {
		error = 'Failed to load collection files.';
	} finally {
		isLoadingFiles = false;
	}
}

async function getFileStatus(
	corpusId: string,
	fileId: string
): Promise<FileIngestionDetail | null> {
	try {
		return await corpusApi.getFileStatus(corpusId, fileId);
	} catch {
		return null;
	}
}

function setScopeFilter(scope: string) {
	scopeFilter = scope;
	loadCorpora(0);
}

function setSearch(query: string) {
	searchQuery = query;
	loadCorpora(0);
}

async function reingestFile(corpusId: string, fileId: string): Promise<boolean> {
	try {
		await corpusApi.reingestFile(corpusId, fileId);
		await loadCorpusFiles(corpusId, fileCurrentPage);
		return true;
	} catch {
		return false;
	}
}

async function uploadFiles(corpusId: string, files: File[]) {
	const entries: CorpusUploadEntry[] = files.map((file) => ({
		localId: crypto.randomUUID(),
		file,
		filename: file.name,
		size: file.size,
		state: 'pending' as const,
		progress: 0,
		error: null,
		abortController: new AbortController()
	}));
	uploads = [...uploads, ...entries];

	for (const entry of entries) {
		const current = uploads.find((u) => u.localId === entry.localId);
		if (!current || current.state === 'done') continue;

		uploads = uploads.map((u) =>
			u.localId === entry.localId ? { ...u, state: 'uploading' as const } : u
		);

		try {
			await corpusApi.uploadCorpusFile(
				corpusId,
				entry.file,
				(loaded, total) => {
					const pct = total > 0 ? Math.round((loaded / total) * 100) : 0;
					uploads = uploads.map((u) => (u.localId === entry.localId ? { ...u, progress: pct } : u));
				},
				entry.abortController.signal
			);
			uploads = uploads.filter((u) => u.localId !== entry.localId);
			await loadCorpusFiles(corpusId, fileCurrentPage);
			startPolling(corpusId);
		} catch (err) {
			if (err instanceof DOMException && err.name === 'AbortError') {
				uploads = uploads.filter((u) => u.localId !== entry.localId);
			} else {
				const message = err instanceof Error ? err.message : 'Upload failed';
				uploads = uploads.map((u) =>
					u.localId === entry.localId ? { ...u, state: 'failed' as const, error: message } : u
				);
			}
		}
	}
}

function cancelUpload(localId: string) {
	const entry = uploads.find((u) => u.localId === localId);
	if (entry) {
		entry.abortController.abort();
		uploads = uploads.filter((u) => u.localId !== localId);
	}
}

async function retryUpload(corpusId: string, localId: string) {
	const entry = uploads.find((u) => u.localId === localId);
	if (!entry || entry.state !== 'failed') return;

	const newController = new AbortController();
	uploads = uploads.map((u) =>
		u.localId === localId
			? {
					...u,
					state: 'uploading' as const,
					progress: 0,
					error: null,
					abortController: newController
				}
			: u
	);

	try {
		await corpusApi.uploadCorpusFile(
			corpusId,
			entry.file,
			(loaded, total) => {
				const pct = total > 0 ? Math.round((loaded / total) * 100) : 0;
				uploads = uploads.map((u) => (u.localId === localId ? { ...u, progress: pct } : u));
			},
			newController.signal
		);
		uploads = uploads.filter((u) => u.localId !== localId);
		await loadCorpusFiles(corpusId, fileCurrentPage);
		startPolling(corpusId);
	} catch (err) {
		if (err instanceof DOMException && err.name === 'AbortError') {
			uploads = uploads.filter((u) => u.localId !== localId);
		} else {
			const message = err instanceof Error ? err.message : 'Upload failed';
			uploads = uploads.map((u) =>
				u.localId === localId ? { ...u, state: 'failed' as const, error: message } : u
			);
		}
	}
}

function setFileSearch(query: string) {
	fileSearchQuery = query;
}

function getFilteredCorpusFiles(): CorpusFile[] {
	if (!fileSearchQuery) return corpusFiles;
	const q = fileSearchQuery.toLowerCase();
	return corpusFiles.filter((f) => f.originalFilename.toLowerCase().includes(q));
}

let isPollingInFlight = false;

function startPolling(corpusId: string) {
	if (pollingTimer) return;
	const hasProcessing = corpusFiles.some((f) => f.ingestionStatus === 'PROCESSING');
	if (!hasProcessing) return;

	pollingTimer = setInterval(async () => {
		if (isPollingInFlight) return;
		isPollingInFlight = true;
		try {
			await loadCorpusFiles(corpusId, fileCurrentPage);
			const stillProcessing = corpusFiles.some((f) => f.ingestionStatus === 'PROCESSING');
			if (!stillProcessing) {
				stopPolling();
			}
		} catch {
			stopPolling();
		} finally {
			isPollingInFlight = false;
		}
	}, 5000);
}

function stopPolling() {
	if (pollingTimer) {
		clearInterval(pollingTimer);
		pollingTimer = null;
	}
}

function clearOnLogout() {
	corpora = [];
	currentCorpus = null;
	corpusFiles = [];
	isLoading = false;
	isLoadingFiles = false;
	error = null;
	totalElements = 0;
	totalPages = 0;
	currentPage = 0;
	fileTotalElements = 0;
	fileTotalPages = 0;
	fileCurrentPage = 0;
	searchQuery = '';
	scopeFilter = '';
	fileSearchQuery = '';
	uploads = [];
	stopPolling();
}

export const corpusStore = {
	get corpora() {
		return corpora;
	},
	get currentCorpus() {
		return currentCorpus;
	},
	get corpusFiles() {
		return corpusFiles;
	},
	get isLoading() {
		return isLoading;
	},
	get isLoadingFiles() {
		return isLoadingFiles;
	},
	get error() {
		return error;
	},
	get totalElements() {
		return totalElements;
	},
	get totalPages() {
		return totalPages;
	},
	get currentPage() {
		return currentPage;
	},
	get fileTotalElements() {
		return fileTotalElements;
	},
	get fileTotalPages() {
		return fileTotalPages;
	},
	get fileCurrentPage() {
		return fileCurrentPage;
	},
	get pageSize() {
		return pageSize;
	},
	get searchQuery() {
		return searchQuery;
	},
	get scopeFilter() {
		return scopeFilter;
	},
	get fileSearchQuery() {
		return fileSearchQuery;
	},
	get uploads() {
		return uploads;
	},
	get filteredCorpusFiles() {
		return getFilteredCorpusFiles();
	},
	loadCorpora,
	createCorpus,
	updateCorpus,
	deleteCorpus,
	toggleEnabled,
	loadCorpusDetail,
	loadCorpusFiles,
	getFileStatus,
	reingestFile,
	uploadFiles,
	cancelUpload,
	retryUpload,
	setFileSearch,
	startPolling,
	stopPolling,
	setScopeFilter,
	setSearch,
	clearOnLogout
};
