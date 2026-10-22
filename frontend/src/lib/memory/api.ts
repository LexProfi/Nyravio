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
	MemoryFact,
	CreateMemoryFactRequest,
	UpdateMemoryFactRequest,
	MemoryStats,
	TagCount,
	MemoryExportResponse,
	MemoryImportRequest,
	MemoryImportResponse
} from './types.ts';

const BASE = '/api/memory';

export function listFacts(params: {
	page?: number;
	size?: number;
	search?: string;
	category?: string;
	sort?: string;
}): Promise<PageResponse<MemoryFact>> {
	const query = new URLSearchParams();
	query.set('page', String(params.page ?? 0));
	query.set('size', String(params.size ?? 20));
	if (params.search) query.set('search', params.search);
	if (params.category) query.set('category', params.category);
	query.set('sort', params.sort ?? 'createdAt,desc');
	return api.get<PageResponse<MemoryFact>>(`${BASE}/facts?${query.toString()}`);
}

export function createFact(req: CreateMemoryFactRequest): Promise<MemoryFact> {
	return api.post<MemoryFact>(`${BASE}/facts`, req);
}

export function updateFact(id: string, req: UpdateMemoryFactRequest): Promise<MemoryFact> {
	return api.put<MemoryFact>(`${BASE}/facts/${id}`, req);
}

export function deleteFact(id: string): Promise<void> {
	return api.delete<void>(`${BASE}/facts/${id}`);
}

export function batchForget(ids: string[]): Promise<{ forgotten: number }> {
	return api.post<{ forgotten: number }>(`${BASE}/facts/batch-forget`, ids);
}

export function getStats(): Promise<MemoryStats> {
	return api.get<MemoryStats>(`${BASE}/stats`);
}

export function getTags(): Promise<TagCount[]> {
	return api.get<TagCount[]>(`${BASE}/tags`);
}

export function addTag(factId: string, tag: string): Promise<MemoryFact> {
	return api.post<MemoryFact>(`${BASE}/facts/${factId}/tags`, { tag });
}

export function removeTag(factId: string, tag: string): Promise<MemoryFact> {
	return api.delete<MemoryFact>(`${BASE}/facts/${factId}/tags/${encodeURIComponent(tag)}`);
}

export function bulkAddTag(factIds: string[], tag: string): Promise<{ updated: number }> {
	return api.post<{ updated: number }>(`${BASE}/facts/bulk-add-tag`, { factIds, tag });
}

export function bulkRemoveTag(factIds: string[], tag: string): Promise<{ updated: number }> {
	return api.post<{ updated: number }>(`${BASE}/facts/bulk-remove-tag`, { factIds, tag });
}

export function renameTag(
	oldTag: string,
	newTag: string
): Promise<{ renamed: string; to: string; updated: number }> {
	return api.put<{ renamed: string; to: string; updated: number }>(
		`${BASE}/tags/${encodeURIComponent(oldTag)}`,
		{ newTag }
	);
}

export function deleteTag(tag: string): Promise<{ updated: number }> {
	return api.delete<{ updated: number }>(`${BASE}/tags/${encodeURIComponent(tag)}`);
}

export function exportFacts(): Promise<MemoryExportResponse> {
	return api.get<MemoryExportResponse>(`${BASE}/export`);
}

export function importFacts(req: MemoryImportRequest): Promise<MemoryImportResponse> {
	return api.post<MemoryImportResponse>(`${BASE}/import`, req);
}
