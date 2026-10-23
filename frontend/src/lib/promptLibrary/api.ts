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
	PromptTemplate,
	CreatePromptRequest,
	UpdatePromptRequest
} from './types.ts';

const BASE = '/api/prompts';

export function listPrompts(params: {
	page?: number;
	size?: number;
	search?: string;
	category?: string;
	sort?: string;
}): Promise<PageResponse<PromptTemplate>> {
	const query = new URLSearchParams();
	query.set('page', String(params.page ?? 0));
	query.set('size', String(params.size ?? 20));
	if (params.search) query.set('search', params.search);
	if (params.category) query.set('category', params.category);
	query.set('sort', params.sort ?? 'updatedAt,desc');
	return api.get<PageResponse<PromptTemplate>>(`${BASE}?${query.toString()}`);
}

export function getPrompt(id: string): Promise<PromptTemplate> {
	return api.get<PromptTemplate>(`${BASE}/${id}`);
}

export function createPrompt(req: CreatePromptRequest): Promise<PromptTemplate> {
	return api.post<PromptTemplate>(BASE, req);
}

export function updatePrompt(id: string, req: UpdatePromptRequest): Promise<PromptTemplate> {
	return api.put<PromptTemplate>(`${BASE}/${id}`, req);
}

export function deletePrompt(id: string): Promise<void> {
	return api.delete<void>(`${BASE}/${id}`);
}

export function duplicatePrompt(id: string): Promise<PromptTemplate> {
	return api.post<PromptTemplate>(`${BASE}/${id}/duplicate`, {});
}

export function listCategories(): Promise<string[]> {
	return api.get<string[]>(`${BASE}/categories`);
}

export function listFeatured(): Promise<PromptTemplate[]> {
	return api.get<PromptTemplate[]>(`${BASE}/featured`);
}

export function setFeatured(id: string, featured: boolean): Promise<{ featured: boolean }> {
	return api.put<{ featured: boolean }>(`${BASE}/${id}/featured`, { featured });
}
