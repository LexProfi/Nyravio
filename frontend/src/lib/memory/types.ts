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
	id: string;
	content: string;
	category: string;
	source: string;
	conversationId: string | null;
	projectId: string | null;
	confidence: number | null;
	accessCount: number;
	contentVersion: number;
	originAuthor: string | null;
	extractionMethod: string | null;
	lastModifiedBy: string | null;
	sourceMessageId: string | null;
	sourceConversationId: string | null;
	lastAccessedAt: string | null;
	createdAt: string;
	updatedAt: string;
	version: number;
}

export interface CreateMemoryFactRequest {
	content: string;
	category?: string;
	projectId?: string;
}

export interface UpdateMemoryFactRequest {
	content: string;
	category?: string;
	expectedVersion: number;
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
	originAuthor: string | null;
	extractionMethod: string | null;
	lastModifiedBy: string | null;
	accessCount: number | null;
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
	facts: MemoryExportEntry[];
}

export interface MemoryImportResponse {
	totalInFile: number;
	imported: number;
	skipped: number;
	skippedDuplicate: number;
	skippedResurrection: number;
	skippedProjectDenied: number;
	skippedQuotaExceeded: number;
	skippedValidation: number;
	formatVersion: number;
	message: string;
}

export interface ChangeScopeRequest {
	projectId: string | null;
	expectedVersion: number;
}

export interface BatchForgetResponse {
	forgotten: number;
	total: number;
	outcomes: Record<string, string>;
}

export interface ImportPreviewEntry {
	content: string | null;
	category: string;
	projectId: string | null;
	predictedOutcome: string;
}

export interface ImportPreviewResponse {
	previewToken: string | null;
	totalEntries: number;
	willImport: number;
	willSkipDuplicate: number;
	willSkipResurrection: number;
	willSkipProjectDenied: number;
	willSkipQuotaExceeded: number;
	willSkipValidation: number;
	entries: ImportPreviewEntry[];
	expiresAt: string;
	operationToken: string | null;
}

export interface ImportConfirmRequest {
	previewToken: string;
	allowResurrection: boolean;
	operationToken: string;
}

export type ScopeFilter = 'ALL' | 'GLOBAL' | 'PROJECT';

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
