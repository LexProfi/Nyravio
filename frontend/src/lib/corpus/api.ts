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

import {
	api,
	getApiBaseUrl,
	getAuthHeaders,
	getSessionSignal,
	attemptRefresh
} from '#lib/api/client.ts';
import { HttpError, NetworkError } from '#lib/api/types.ts';
import type { PageResponse } from '#lib/api/types.ts';
import type {
	Corpus,
	CorpusFile,
	CreateCorpusRequest,
	UpdateCorpusRequest,
	FileIngestionDetail,
	SemanticSearchResponse,
	DocumentChunk,
	KnowledgeSource
} from './types.ts';

const BASE = '/api/corpora';

export function listCorpora(params: {
	page?: number;
	size?: number;
	scope?: string;
	search?: string;
	projectId?: string;
}): Promise<PageResponse<Corpus>> {
	const query = new URLSearchParams();
	query.set('page', String(params.page ?? 0));
	query.set('size', String(params.size ?? 20));
	if (params.scope) query.set('scope', params.scope);
	if (params.search) query.set('search', params.search);
	if (params.projectId) query.set('projectId', params.projectId);
	return api.get<PageResponse<Corpus>>(`${BASE}?${query.toString()}`);
}

export function listCorporaAdmin(params: {
	page?: number;
	size?: number;
	search?: string;
}): Promise<PageResponse<Corpus>> {
	const query = new URLSearchParams();
	query.set('page', String(params.page ?? 0));
	query.set('size', String(params.size ?? 20));
	if (params.search) query.set('search', params.search);
	return api.get<PageResponse<Corpus>>(`${BASE}/admin?${query.toString()}`);
}

export function getKnowledgeSources(params: { projectId?: string }): Promise<KnowledgeSource[]> {
	const query = new URLSearchParams();
	if (params.projectId) query.set('projectId', params.projectId);
	const qs = query.toString();
	return api.get<KnowledgeSource[]>(`${BASE}/knowledge-sources${qs ? `?${qs}` : ''}`);
}

export function getCorpus(id: string): Promise<Corpus> {
	return api.get<Corpus>(`${BASE}/${encodeURIComponent(id)}`);
}

export function createCorpus(req: CreateCorpusRequest): Promise<Corpus> {
	return api.post<Corpus>(BASE, req);
}

export function updateCorpus(id: string, req: UpdateCorpusRequest): Promise<Corpus> {
	return api.put<Corpus>(`${BASE}/${encodeURIComponent(id)}`, req);
}

export function deleteCorpus(id: string): Promise<void> {
	return api.delete<void>(`${BASE}/${encodeURIComponent(id)}`);
}

export function toggleEnabled(id: string, enabled: boolean): Promise<{ enabled: boolean }> {
	return api.put<{ enabled: boolean }>(`${BASE}/${encodeURIComponent(id)}/enabled`, { enabled });
}

export function listCorpusFiles(
	corpusId: string,
	params: { page?: number; size?: number }
): Promise<PageResponse<CorpusFile>> {
	const query = new URLSearchParams();
	query.set('page', String(params.page ?? 0));
	query.set('size', String(params.size ?? 20));
	return api.get<PageResponse<CorpusFile>>(
		`${BASE}/${encodeURIComponent(corpusId)}/files?${query.toString()}`
	);
}

export function assignFile(corpusId: string, fileId: string): Promise<CorpusFile> {
	return api.post<CorpusFile>(
		`${BASE}/${encodeURIComponent(corpusId)}/files/${encodeURIComponent(fileId)}/assign`
	);
}

export function getFileStatus(corpusId: string, fileId: string): Promise<FileIngestionDetail> {
	return api.get<FileIngestionDetail>(
		`${BASE}/${encodeURIComponent(corpusId)}/files/${encodeURIComponent(fileId)}/status`
	);
}

export function reingestFile(corpusId: string, fileId: string): Promise<void> {
	return api.post<void>(
		`${BASE}/${encodeURIComponent(corpusId)}/files/${encodeURIComponent(fileId)}/reingest`
	);
}

export function deleteCorpusFile(corpusId: string, fileId: string): Promise<void> {
	return api.delete<void>(
		`${BASE}/${encodeURIComponent(corpusId)}/files/${encodeURIComponent(fileId)}`
	);
}

export function searchCorpus(
	corpusId: string,
	params: { q: string; maxResults?: number }
): Promise<SemanticSearchResponse> {
	const query = new URLSearchParams();
	query.set('q', params.q);
	if (params.maxResults) query.set('maxResults', String(params.maxResults));
	return api.get<SemanticSearchResponse>(
		`${BASE}/${encodeURIComponent(corpusId)}/search?${query.toString()}`
	);
}

export function listFileChunks(
	corpusId: string,
	fileId: string,
	params: { page?: number; size?: number }
): Promise<PageResponse<DocumentChunk>> {
	const query = new URLSearchParams();
	query.set('page', String(params.page ?? 0));
	query.set('size', String(params.size ?? 20));
	return api.get<PageResponse<DocumentChunk>>(
		`${BASE}/${encodeURIComponent(corpusId)}/files/${encodeURIComponent(fileId)}/chunks?${query.toString()}`
	);
}

export function uploadCorpusFile(
	corpusId: string,
	file: File,
	onProgress: (loaded: number, total: number) => void,
	signal: AbortSignal
): Promise<CorpusFile> {
	return doUploadCorpusFile(corpusId, file, onProgress, signal, false);
}

function doUploadCorpusFile(
	corpusId: string,
	file: File,
	onProgress: (loaded: number, total: number) => void,
	signal: AbortSignal,
	isRetry: boolean
): Promise<CorpusFile> {
	if (signal.aborted) {
		return Promise.reject(new DOMException('Upload cancelled', 'AbortError'));
	}

	return new Promise((resolve, reject) => {
		const xhr = new XMLHttpRequest();
		const url = `${getApiBaseUrl()}/api/corpora/${encodeURIComponent(corpusId)}/files`;

		const sessionSig = getSessionSignal();
		const onAbort = () => xhr.abort();
		signal.addEventListener('abort', onAbort);
		const onSessionAbort = () => xhr.abort();
		sessionSig.addEventListener('abort', onSessionAbort, { once: true });

		xhr.upload.onprogress = (event) => {
			if (event.lengthComputable) {
				onProgress(event.loaded, event.total);
			}
		};

		xhr.onload = () => {
			signal.removeEventListener('abort', onAbort);
			sessionSig.removeEventListener('abort', onSessionAbort);
			if (xhr.status === 201) {
				try {
					resolve(JSON.parse(xhr.responseText) as CorpusFile);
				} catch {
					reject(new NetworkError('Failed to parse upload response'));
				}
			} else if (xhr.status === 401 && !isRetry) {
				attemptRefresh()
					.then((refreshed) => {
						if (refreshed) {
							doUploadCorpusFile(corpusId, file, onProgress, signal, true).then(resolve, reject);
						} else {
							reject(new HttpError(401, { status: 401, message: 'Session expired' }));
						}
					})
					.catch(() => {
						reject(new HttpError(401, { status: 401, message: 'Session expired' }));
					});
			} else {
				let message = xhr.statusText || `HTTP ${xhr.status}`;
				try {
					const body = JSON.parse(xhr.responseText);
					if (body.message) message = body.message;
				} catch {
					// use statusText fallback
				}
				reject(new HttpError(xhr.status, { status: xhr.status, message }));
			}
		};

		xhr.onerror = () => {
			signal.removeEventListener('abort', onAbort);
			sessionSig.removeEventListener('abort', onSessionAbort);
			reject(new NetworkError('Upload failed'));
		};
		xhr.onabort = () => {
			signal.removeEventListener('abort', onAbort);
			sessionSig.removeEventListener('abort', onSessionAbort);
			reject(new DOMException('Upload cancelled', 'AbortError'));
		};

		const headers = getAuthHeaders();
		xhr.open('POST', url);
		for (const [key, value] of Object.entries(headers)) {
			if (key !== 'Content-Type') {
				xhr.setRequestHeader(key, value);
			}
		}

		const formData = new FormData();
		formData.append('file', file);
		xhr.send(formData);
	});
}
