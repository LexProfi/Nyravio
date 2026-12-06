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
	ChangeScopeRequest,
	MemoryStats,
	MemoryExportResponse,
	MemoryImportRequest,
	MemoryImportResponse,
	BatchForgetResponse,
	ImportPreviewResponse,
	ImportConfirmRequest,
	ScopeFilter
} from './types.ts';

const BASE = '/api/memory';

export function listFacts(params: {
	page?: number;
	size?: number;
	search?: string;
	category?: string;
	scope?: ScopeFilter;
	sourceType?: string;
	sort?: string;
}): Promise<PageResponse<MemoryFact>> {
	const query = new URLSearchParams();
	query.set('page', String(params.page ?? 0));
	query.set('size', String(params.size ?? 20));
	if (params.search) query.set('search', params.search);
	if (params.category) query.set('category', params.category);
	if (params.scope && params.scope !== 'ALL') query.set('scope', params.scope);
	if (params.sourceType) query.set('sourceType', params.sourceType);
	query.set('sort', params.sort ?? 'createdAt,desc');
	return api.get<PageResponse<MemoryFact>>(`${BASE}/facts?${query.toString()}`);
}

export function createFact(req: CreateMemoryFactRequest): Promise<MemoryFact> {
	return api.post<MemoryFact>(`${BASE}/facts`, req);
}

export function updateFact(id: string, req: UpdateMemoryFactRequest): Promise<MemoryFact> {
	return api.put<MemoryFact>(`${BASE}/facts/${encodeURIComponent(id)}`, req);
}

export function deleteFact(id: string, expectedVersion: number): Promise<void> {
	return api.delete<void>(
		`${BASE}/facts/${encodeURIComponent(id)}?expectedVersion=${expectedVersion}`
	);
}

export function batchForget(ids: string[]): Promise<BatchForgetResponse> {
	return api.post<BatchForgetResponse>(`${BASE}/facts/batch-forget`, ids);
}

export function getStats(): Promise<MemoryStats> {
	return api.get<MemoryStats>(`${BASE}/stats`);
}

export function exportFacts(): Promise<MemoryExportResponse> {
	return api.get<MemoryExportResponse>(`${BASE}/export`);
}

export function importFacts(req: MemoryImportRequest): Promise<MemoryImportResponse> {
	return api.post<MemoryImportResponse>(`${BASE}/import`, req);
}

export function changeScope(factId: string, req: ChangeScopeRequest): Promise<MemoryFact> {
	return api.patch<MemoryFact>(`${BASE}/facts/${encodeURIComponent(factId)}/scope`, req);
}

export function previewImport(req: MemoryImportRequest): Promise<ImportPreviewResponse> {
	return api.post<ImportPreviewResponse>(`${BASE}/import/preview`, req);
}

export function confirmImport(req: ImportConfirmRequest): Promise<MemoryImportResponse> {
	return api.post<MemoryImportResponse>(`${BASE}/import/confirm`, req);
}

export function forgetByScope(projectId?: string): Promise<{ forgotten: number }> {
	const query = projectId ? `?projectId=${encodeURIComponent(projectId)}` : '';
	return api.delete<{ forgotten: number }>(`${BASE}/facts/by-scope${query}`);
}
