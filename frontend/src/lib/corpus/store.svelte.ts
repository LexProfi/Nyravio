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
	FileIngestionDetail,
	SemanticSearchHit,
	DocumentChunk,
	KnowledgeSource
} from './types.ts';
import { HttpError } from '#lib/api/types.ts';
import * as corpusApi from './api.ts';
import { fetchFileUrl, fetchFileText } from '#lib/api/client.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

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
let corpusListSearchQuery = $state('');
let scopeFilter = $state('');
let fileSearchQuery = $state('');
let uploads: CorpusUploadEntry[] = $state([]);
let pollingTimer: ReturnType<typeof setTimeout> | null = null;

// Two-group layout state
let personalCorpora: Corpus[] = $state([]);
let orgCorpora: Corpus[] = $state([]);
let personalTotalElements = $state(0);
let personalTotalPages = $state(0);
let personalCurrentPage = $state(0);
let orgTotalElements = $state(0);
let orgTotalPages = $state(0);
let orgCurrentPage = $state(0);
let isLoadingPersonal = $state(false);
let isLoadingOrg = $state(false);

// Semantic search state
let semanticSearchQuery = $state('');
let searchResults: SemanticSearchHit[] = $state([]);
let searchStatus: import('./types').RetrievalStatus = $state('disabled');
let searchTotal = $state(0);
let isSearching = $state(false);
let searchRequestId = $state(0);
let recentSearches: string[] = $state([]);

// Preview state
let previewFileId: string | null = $state(null);
let previewContent: string | null = $state(null);
let previewBlobUrl: string | null = $state(null);
let previewContentType: string | null = $state(null);
let previewFilename: string | null = $state(null);
let isLoadingPreview = $state(false);

// Chunk state
let chunks: DocumentChunk[] = $state([]);
let chunkTotal = $state(0);
let chunkTotalPages = $state(0);
let chunkCurrentPage = $state(0);
let isLoadingChunks = $state(false);

// Knowledge sources state
let knowledgeSources: KnowledgeSource[] = $state([]);
let isLoadingKnowledgeSources = $state(false);
let knowledgeSourcesCacheKey = $state('');

// Plain counter (not $state) — staleness guard for in-flight operations.
let generation = 0;

async function loadCorpora(page = 0) {
	const guard = authService.createSessionGuard();
	const gen = generation;
	isLoading = true;
	error = null;
	try {
		const result = await corpusApi.listCorpora({
			page,
			size: pageSize,
			scope: scopeFilter || undefined,
			search: corpusListSearchQuery || undefined
		});
		if (!guard.isValid() || gen !== generation) return;
		corpora = result.content;
		totalElements = result.totalElements;
		totalPages = result.totalPages;
		currentPage = result.number;
	} catch {
		if (!guard.isValid()) return;
		error = 'Failed to load collections.';
	} finally {
		if (guard.isValid()) isLoading = false;
	}
}

async function loadPersonalCorpora(page = 0) {
	const guard = authService.createSessionGuard();
	const gen = generation;
	isLoadingPersonal = true;
	error = null;
	try {
		const result = await corpusApi.listCorpora({
			page,
			size: pageSize,
			scope: 'USER_PRIVATE',
			search: corpusListSearchQuery || undefined
		});
		if (!guard.isValid() || gen !== generation) return;
		personalCorpora = result.content;
		personalTotalElements = result.totalElements;
		personalTotalPages = result.totalPages;
		personalCurrentPage = result.number;
	} catch {
		if (!guard.isValid()) return;
		error = 'Failed to load personal collections.';
	} finally {
		if (guard.isValid()) isLoadingPersonal = false;
	}
}

async function loadOrgCorpora(page = 0) {
	const guard = authService.createSessionGuard();
	const gen = generation;
	isLoadingOrg = true;
	error = null;
	try {
		const result = await corpusApi.listCorpora({
			page,
			size: pageSize,
			scope: 'TENANT_SHARED',
			search: corpusListSearchQuery || undefined
		});
		if (!guard.isValid() || gen !== generation) return;
		orgCorpora = result.content;
		orgTotalElements = result.totalElements;
		orgTotalPages = result.totalPages;
		orgCurrentPage = result.number;
	} catch {
		if (!guard.isValid()) return;
		error = 'Failed to load organization collections.';
	} finally {
		if (guard.isValid()) isLoadingOrg = false;
	}
}

async function createCorpus(req: CreateCorpusRequest): Promise<Corpus | null> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const corpus = await corpusApi.createCorpus(req);
		if (!guard.isValid()) return null;
		await loadCorpora(currentPage);
		await loadPersonalCorpora(personalCurrentPage);
		return corpus;
	} catch {
		if (!guard.isValid()) return null;
		error = 'Failed to create collection.';
		return null;
	}
}

async function updateCorpus(id: string, req: UpdateCorpusRequest): Promise<Corpus | null> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const corpus = await corpusApi.updateCorpus(id, req);
		if (!guard.isValid()) return null;
		await loadCorpora(currentPage);
		if (currentCorpus?.id === id) {
			currentCorpus = {
				...currentCorpus,
				name: corpus.name,
				description: corpus.description,
				enabled: corpus.enabled
			};
		}
		return corpus;
	} catch {
		if (!guard.isValid()) return null;
		error = 'Failed to update collection.';
		return null;
	}
}

async function deleteCorpus(id: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		await corpusApi.deleteCorpus(id);
		if (!guard.isValid()) return false;
		await Promise.all([
			loadCorpora(currentPage),
			loadPersonalCorpora(personalCurrentPage),
			loadOrgCorpora(orgCurrentPage)
		]);
		if (currentCorpus?.id === id) {
			currentCorpus = null;
		}
		return true;
	} catch {
		if (!guard.isValid()) return false;
		error = 'Failed to delete collection.';
		return false;
	}
}

async function toggleEnabled(id: string, enabled: boolean): Promise<boolean> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		await corpusApi.toggleEnabled(id, enabled);
		if (!guard.isValid()) return false;
		await Promise.all([
			loadCorpora(currentPage),
			loadPersonalCorpora(personalCurrentPage),
			loadOrgCorpora(orgCurrentPage)
		]);
		if (currentCorpus?.id === id) {
			currentCorpus = { ...currentCorpus, enabled };
		}
		return true;
	} catch {
		if (!guard.isValid()) return false;
		error = 'Failed to update collection status.';
		return false;
	}
}

// One refresh chain per open collection. A newer page or mutation supersedes
// a pending read without starting a second request for the same collection.
const MAX_POLLS = 120;
interface CollectionView {
	id: string;
	page: number;
	revision: number;
	remaining: number;
	running?: Promise<void>;
}
let view: CollectionView | undefined;

function stopPolling() {
	if (pollingTimer) clearTimeout(pollingTimer);
	pollingTimer = null;
}

function closeCollection() {
	stopPolling();
	view = undefined;
	for (const upload of uploads) upload.abortController.abort();
	uploads = [];
	currentCorpus = null;
	corpusFiles = [];
	fileCurrentPage = fileTotalElements = fileTotalPages = 0;
	fileSearchQuery = '';
	isLoading = isLoadingFiles = false;
	closePreview();
}

function scheduleRefresh(current: CollectionView) {
	if (view !== current || pollingTimer || current.remaining <= 0) return;
	pollingTimer = setTimeout(() => {
		pollingTimer = null;
		if (view !== current) return;
		current.remaining--;
		void refreshCollection(current, true);
	}, 5000);
}

function refreshCollection(current: CollectionView, background = false): Promise<void> {
	stopPolling();
	current.revision++;
	if (!background) current.remaining = MAX_POLLS;
	if (current.running) return current.running;
	const guard = authService.createSessionGuard();
	const valid = () => guard.isValid() && current === view;
	current.running = (async () => {
		if (!background) {
			isLoading = currentCorpus === null;
			isLoadingFiles = true;
		}
		while (valid()) {
			const revision = current.revision;
			try {
				const result = await corpusApi.listCorpusFiles(current.id, {
					page: current.page,
					size: pageSize
				});
				if (!valid()) return;
				if (revision !== current.revision) continue;
				const last = Math.max(0, result.totalPages - 1);
				if (current.page > last) {
					current.page = last;
					continue;
				}
				const detail = await corpusApi.getCorpus(current.id);
				if (!valid()) return;
				if (revision !== current.revision) continue;
				corpusFiles = result.content;
				fileTotalElements = result.totalElements;
				fileTotalPages = result.totalPages;
				fileCurrentPage = result.number;
				currentCorpus = detail;
				error = null;
				if (
					detail.hasPendingFiles ||
					result.content.some(
						(f) => f.ingestionStatus === 'UPLOADED' || f.ingestionStatus === 'PROCESSING'
					)
				)
					scheduleRefresh(current);
			} catch (cause) {
				if (!valid()) return;
				if (revision !== current.revision) continue;
				error = 'Failed to load collection files.';
				if (
					!(cause instanceof HttpError) ||
					cause.status >= 500 ||
					cause.status === 429 ||
					cause.status === 408
				)
					scheduleRefresh(current);
			}
			break;
		}
	})().finally(() => {
		current.running = undefined;
		if (valid()) isLoading = isLoadingFiles = false;
	});
	return current.running;
}

function loadCorpusFiles(id: string, page = 0) {
	if (view?.id !== id) {
		closeCollection();
		view = { id, page, revision: 0, remaining: MAX_POLLS };
	}
	view.page = page;
	return refreshCollection(view);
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
	corpusListSearchQuery = query;
	loadCorpora(0);
	loadPersonalCorpora(0);
	loadOrgCorpora(0);
}

async function reingestFile(corpusId: string, fileId: string): Promise<boolean> {
	const currentView = view;
	const guard = authService.createSessionGuard();
	generation++;
	try {
		await corpusApi.reingestFile(corpusId, fileId);
		if (!guard.isValid() || currentView !== view) return false;
		await loadCorpusFiles(corpusId, currentView?.page ?? 0);
		return true;
	} catch {
		if (!guard.isValid() || currentView !== view) return false;
		return false;
	}
}

async function deleteFile(corpusId: string, fileId: string): Promise<boolean> {
	const currentView = view;
	const guard = authService.createSessionGuard();
	generation++;
	try {
		await corpusApi.deleteCorpusFile(corpusId, fileId);
		if (!guard.isValid() || currentView !== view) return false;
		await loadCorpusFiles(corpusId, currentView?.page ?? 0);
		return true;
	} catch {
		if (!guard.isValid() || currentView !== view) return false;
		return false;
	}
}

async function uploadFiles(corpusId: string, files: File[]) {
	const currentView = view;
	const guard = authService.createSessionGuard();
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

	let changed = false;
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
			if (!guard.isValid() || currentView !== view) return;
			uploads = uploads.filter((u) => u.localId !== entry.localId);
			changed = true;
		} catch (err) {
			if (!guard.isValid() || currentView !== view) return;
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
	if (changed && guard.isValid() && view === currentView)
		await loadCorpusFiles(corpusId, currentView?.page ?? 0);
}

function cancelUpload(localId: string) {
	const entry = uploads.find((u) => u.localId === localId);
	if (entry) {
		entry.abortController.abort();
		uploads = uploads.filter((u) => u.localId !== localId);
	}
}

async function retryUpload(corpusId: string, localId: string) {
	const currentView = view;
	const guard = authService.createSessionGuard();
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
		if (!guard.isValid() || currentView !== view) return;
		uploads = uploads.filter((u) => u.localId !== localId);
		await loadCorpusFiles(corpusId, currentView?.page ?? 0);
	} catch (err) {
		if (!guard.isValid() || currentView !== view) return;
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

// --- Semantic search ---

async function semanticSearch(corpusId: string, query: string, maxResults = 10) {
	if (!query.trim()) {
		clearSearch();
		return;
	}
	const guard = authService.createSessionGuard();
	semanticSearchQuery = query;
	searchStatus = 'disabled';
	isSearching = true;
	searchRequestId++;
	const thisRequestId = searchRequestId;
	try {
		const response = await corpusApi.searchCorpus(corpusId, { q: query, maxResults });
		if (!guard.isValid()) return;
		if (thisRequestId !== searchRequestId) return;
		searchStatus = response.status ?? 'ok';
		searchResults = response.hits;
		searchTotal = response.total;
		const trimmed = query.trim();
		if (trimmed) {
			recentSearches = [trimmed, ...recentSearches.filter((s) => s !== trimmed)].slice(0, 10);
		}
	} catch {
		if (!guard.isValid()) return;
		if (thisRequestId !== searchRequestId) return;
		searchStatus = 'unavailable';
		searchResults = [];
		searchTotal = 0;
	} finally {
		if (guard.isValid() && thisRequestId === searchRequestId) {
			isSearching = false;
		}
	}
}

function clearSearch() {
	searchRequestId++;
	searchStatus = 'disabled';
	semanticSearchQuery = '';
	searchResults = [];
	searchTotal = 0;
	isSearching = false;
}

// --- Document preview ---

const TEXT_MIME_PREFIXES = ['text/'];
const TEXT_MIME_EXACT = [
	'application/json',
	'application/xml',
	'application/javascript',
	'application/x-yaml',
	'application/x-sh'
];

function isTextMime(contentType: string): boolean {
	return (
		TEXT_MIME_PREFIXES.some((p) => contentType.startsWith(p)) ||
		TEXT_MIME_EXACT.includes(contentType)
	);
}

function isImageMime(contentType: string): boolean {
	return contentType.startsWith('image/');
}

async function openPreview(corpusId: string, file: CorpusFile) {
	const guard = authService.createSessionGuard();
	if (previewBlobUrl) {
		URL.revokeObjectURL(previewBlobUrl);
	}
	previewFileId = file.id;
	previewContentType = file.contentType;
	previewFilename = file.originalFilename;
	previewContent = null;
	previewBlobUrl = null;
	isLoadingPreview = true;

	try {
		if (isTextMime(file.contentType)) {
			const text = await fetchFileText(file.id);
			if (!guard.isValid()) return;
			previewContent = text;
		} else if (isImageMime(file.contentType)) {
			const blobUrl = await fetchFileUrl(file.id);
			if (!guard.isValid()) return;
			previewBlobUrl = blobUrl;
		}
		// For unsupported types, leave both null — component shows "unsupported" message
	} catch {
		if (!guard.isValid()) return;
		previewContent = null;
		previewBlobUrl = null;
	} finally {
		if (guard.isValid()) isLoadingPreview = false;
	}
}

function closePreview() {
	if (previewBlobUrl) {
		URL.revokeObjectURL(previewBlobUrl);
	}
	previewFileId = null;
	previewContent = null;
	previewBlobUrl = null;
	previewContentType = null;
	previewFilename = null;
	isLoadingPreview = false;
}

// --- Chunk visualization ---

async function loadChunks(corpusId: string, fileId: string, page = 0) {
	const guard = authService.createSessionGuard();
	isLoadingChunks = true;
	try {
		const result = await corpusApi.listFileChunks(corpusId, fileId, {
			page,
			size: pageSize
		});
		if (!guard.isValid()) return;
		chunks = result.content;
		chunkTotal = result.totalElements;
		chunkTotalPages = result.totalPages;
		chunkCurrentPage = result.number;
	} catch {
		if (!guard.isValid()) return;
		chunks = [];
		chunkTotal = 0;
	} finally {
		if (guard.isValid()) isLoadingChunks = false;
	}
}

function clearChunks() {
	chunks = [];
	chunkTotal = 0;
	chunkTotalPages = 0;
	chunkCurrentPage = 0;
	isLoadingChunks = false;
}

// --- Knowledge sources ---

let sourcesRevision = 0;
async function loadKnowledgeSources(projectId?: string) {
	const guard = authService.createSessionGuard();
	const cacheKey = projectId ?? '__global__';
	if (knowledgeSourcesCacheKey === cacheKey) return;
	const revision = ++sourcesRevision;
	knowledgeSourcesCacheKey = '';
	knowledgeSources = [];
	isLoadingKnowledgeSources = true;
	try {
		const sources = await corpusApi.getKnowledgeSources({
			projectId: projectId || undefined
		});
		if (!guard.isValid() || revision !== sourcesRevision) return;
		knowledgeSources = sources;
		knowledgeSourcesCacheKey = cacheKey;
	} catch {
		if (!guard.isValid() || revision !== sourcesRevision) return;
		knowledgeSources = [];
	} finally {
		if (guard.isValid() && revision === sourcesRevision) isLoadingKnowledgeSources = false;
	}
}

function clearKnowledgeSources() {
	sourcesRevision++;
	knowledgeSources = [];
	knowledgeSourcesCacheKey = '';
	isLoadingKnowledgeSources = false;
}

function clearOnLogout() {
	generation++;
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
	corpusListSearchQuery = '';
	scopeFilter = '';
	fileSearchQuery = '';
	personalCorpora = [];
	orgCorpora = [];
	personalTotalElements = 0;
	personalTotalPages = 0;
	personalCurrentPage = 0;
	orgTotalElements = 0;
	orgTotalPages = 0;
	orgCurrentPage = 0;
	isLoadingPersonal = false;
	isLoadingOrg = false;
	closeCollection();
	clearSearch();
	closePreview();
	clearChunks();
	clearKnowledgeSources();
}

registerSessionStore(clearOnLogout);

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
		return corpusListSearchQuery;
	},
	get scopeFilter() {
		return scopeFilter;
	},
	// Two-group layout getters
	get personalCorpora() {
		return personalCorpora;
	},
	get orgCorpora() {
		return orgCorpora;
	},
	get personalTotalElements() {
		return personalTotalElements;
	},
	get personalTotalPages() {
		return personalTotalPages;
	},
	get personalCurrentPage() {
		return personalCurrentPage;
	},
	get orgTotalElements() {
		return orgTotalElements;
	},
	get orgTotalPages() {
		return orgTotalPages;
	},
	get orgCurrentPage() {
		return orgCurrentPage;
	},
	get isLoadingPersonal() {
		return isLoadingPersonal;
	},
	get isLoadingOrg() {
		return isLoadingOrg;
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
	// Semantic search getters
	get semanticSearchQuery() {
		return semanticSearchQuery;
	},
	get searchStatus() {
		return searchStatus;
	},
	get searchResults() {
		return searchResults;
	},
	get searchTotal() {
		return searchTotal;
	},
	get isSearching() {
		return isSearching;
	},
	get recentSearches() {
		return recentSearches;
	},
	// Preview getters
	get previewFileId() {
		return previewFileId;
	},
	get previewContent() {
		return previewContent;
	},
	get previewBlobUrl() {
		return previewBlobUrl;
	},
	get previewContentType() {
		return previewContentType;
	},
	get previewFilename() {
		return previewFilename;
	},
	get isLoadingPreview() {
		return isLoadingPreview;
	},
	// Chunk getters
	get chunks() {
		return chunks;
	},
	get chunkTotal() {
		return chunkTotal;
	},
	get chunkTotalPages() {
		return chunkTotalPages;
	},
	get chunkCurrentPage() {
		return chunkCurrentPage;
	},
	get isLoadingChunks() {
		return isLoadingChunks;
	},
	// Knowledge sources getters
	get knowledgeSources() {
		return knowledgeSources;
	},
	get isLoadingKnowledgeSources() {
		return isLoadingKnowledgeSources;
	},
	loadCorpora,
	loadPersonalCorpora,
	loadOrgCorpora,
	createCorpus,
	updateCorpus,
	deleteCorpus,
	toggleEnabled,
	closeCollection,
	loadCorpusFiles,
	getFileStatus,
	reingestFile,
	deleteFile,
	uploadFiles,
	cancelUpload,
	retryUpload,
	setFileSearch,
	stopPolling,
	setScopeFilter,
	setSearch,
	semanticSearch,
	clearSearch,
	openPreview,
	closePreview,
	loadChunks,
	clearChunks,
	loadKnowledgeSources,
	clearKnowledgeSources,
	clearOnLogout
};
