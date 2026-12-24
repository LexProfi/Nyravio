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

export interface MemoryFact {
	persistentPreference?: boolean;
	singleValueKey?: string | null;
	id: string;
	content: string;
	category: string;
	source: string;
	conversationId: string | null;
	projectId: string | null;
	confidence: number | null;
	accessCount: number;
	lastAccessedAt: string | null;
	createdAt: string;
	updatedAt: string;
	version: number;
	originAuthor: string;
	provenance?: string;
	lastModifiedBy: string;
}

export interface CreateMemoryFactRequest {
	persistentPreference?: boolean;
	singleValueKey?: string | null;
	content: string;
	category?: string;
	projectId?: string;
}

export interface UpdateMemoryFactRequest {
	persistentPreference?: boolean;
	singleValueKey?: string | null;
	content: string;
	category?: string;
	version: number;
}

export interface MemoryStats {
	totalFacts: number;
	maxFacts: number;
	categoryCounts: Record<string, number>;
	recentlyAdded: number;
	recentlyAccessed: number;
}

export interface MemoryExportEntry {
	content: string;
	category: string;
	source: string;
	projectId: string | null;
	conversationId: string | null;
	createdAt: string;
	lastAccessedAt: string | null;
}

export interface MemoryExportResponse {
	version: number;
	tenantId: string;
	exportedAt: string;
	totalFacts: number;
	facts: MemoryExportEntry[];
}

export interface MemoryImportRequest {
	version: number;
	tenantId?: string;
	facts: (MemoryExportEntry | null)[];
}

export interface MemoryImportResponse {
	imported: number;
	skipped: number;
	failed: number;
	message: string;
}

export type SortOption = 'createdAt,desc' | 'createdAt,asc' | 'updatedAt,desc' | 'content,asc';

export const KNOWN_CATEGORIES = [
	'identity',
	'profession',
	'project',
	'preference',
	'relationship',
	'location',
	'technical_skill',
	'communication_style',
	'general',
	'uncategorized'
] as const;

export type FactCategory = (typeof KNOWN_CATEGORIES)[number];
