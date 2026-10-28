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

import { api } from '#lib/api/client.ts';
import type { PageResponse } from '#lib/api/types.ts';
import type {
	Corpus,
	CorpusFile,
	CreateCorpusRequest,
	UpdateCorpusRequest,
	FileIngestionDetail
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

export function getCorpus(id: string): Promise<Corpus> {
	return api.get<Corpus>(`${BASE}/${id}`);
}

export function createCorpus(req: CreateCorpusRequest): Promise<Corpus> {
	return api.post<Corpus>(BASE, req);
}

export function updateCorpus(id: string, req: UpdateCorpusRequest): Promise<Corpus> {
	return api.put<Corpus>(`${BASE}/${id}`, req);
}

export function deleteCorpus(id: string): Promise<void> {
	return api.delete<void>(`${BASE}/${id}`);
}

export function toggleEnabled(id: string, enabled: boolean): Promise<{ enabled: boolean }> {
	return api.put<{ enabled: boolean }>(`${BASE}/${id}/enabled`, { enabled });
}

export function listCorpusFiles(
	corpusId: string,
	params: { page?: number; size?: number }
): Promise<PageResponse<CorpusFile>> {
	const query = new URLSearchParams();
	query.set('page', String(params.page ?? 0));
	query.set('size', String(params.size ?? 20));
	return api.get<PageResponse<CorpusFile>>(`${BASE}/${corpusId}/files?${query.toString()}`);
}

export function assignFile(corpusId: string, fileId: string): Promise<CorpusFile> {
	return api.post<CorpusFile>(`${BASE}/${corpusId}/files/${fileId}/assign`);
}

export function getFileStatus(corpusId: string, fileId: string): Promise<FileIngestionDetail> {
	return api.get<FileIngestionDetail>(`${BASE}/${corpusId}/files/${fileId}/status`);
}
