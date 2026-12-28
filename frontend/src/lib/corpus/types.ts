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

export interface Corpus {
	id: string;
	ownerId: string | null;
	projectId: string | null;
	name: string;
	description: string | null;
	scope: CorpusScope;
	enabled: boolean;
	createdAt: string;
	updatedAt: string;
	fileCount: number;
	hasPendingFiles?: boolean | null;
	totalSizeBytes: number;
	chunkCount: number;
}

export type CorpusScope = 'TENANT_SHARED' | 'USER_PRIVATE' | 'PROJECT_PRIVATE';

export interface CreateCorpusRequest {
	name: string;
	description?: string;
	scope: CorpusScope;
	projectId?: string;
}

export interface UpdateCorpusRequest {
	name?: string;
	description?: string;
}

export interface CorpusFile {
	id: string;
	originalFilename: string;
	fileSize: number;
	contentType: string;
	ingestionStatus: FileIngestionStatus;
	createdAt: string;
}

export type FileIngestionStatus =
	'UPLOADED' | 'PROCESSING' | 'INDEXED' | 'PARTIALLY_INDEXED' | 'FAILED';

export interface FileIngestionDetail {
	fileId: string;
	originalFilename: string;
	ingestionStatus: FileIngestionStatus;
	parseStatus: string | null;
	parseError: string | null;
	ingestStatus: string | null;
	ingestError: string | null;
}

export interface CorpusUploadEntry {
	localId: string;
	file: File;
	filename: string;
	size: number;
	state: 'pending' | 'uploading' | 'done' | 'failed';
	progress: number;
	error: string | null;
	abortController: AbortController;
}

export interface SemanticSearchHit {
	chunkId: string;
	fileId: string;
	corpusId: string;
	chunkIndex: number;
	textContent: string;
	similarity: number | null;
	lexical_rank?: number | null;
	fusion_score?: number | null;
	fileName: string;
}

export type RetrievalStatus = 'disabled' | 'ok' | 'partial' | 'unavailable';

export interface SemanticSearchResponse {
	hits: SemanticSearchHit[];
	total: number;
	query: string;
	status?: RetrievalStatus;
	diagnostic?: string | null;
}

export interface DocumentChunk {
	id: string;
	chunkIndex: number;
	textContent: string;
	charLength: number;
}

export interface KnowledgeSource {
	id: string;
	name: string;
	scope: CorpusScope;
	enabled: boolean;
}

export type RelevanceTier = 'high' | 'medium' | 'low';

export function relevanceTier(similarity: number): RelevanceTier {
	if (similarity >= 0.75) return 'high';
	if (similarity >= 0.5) return 'medium';
	return 'low';
}

export const RELEVANCE_LABELS: Record<RelevanceTier, string> = {
	high: 'High relevance',
	medium: 'Medium relevance',
	low: 'Low relevance'
};

export const SCOPE_LABELS: Record<CorpusScope, string> = {
	TENANT_SHARED: 'Shared',
	USER_PRIVATE: 'Personal',
	PROJECT_PRIVATE: 'Project'
};

export const STATUS_LABELS: Record<FileIngestionStatus, string> = {
	UPLOADED: 'Uploaded',
	PROCESSING: 'Processing',
	INDEXED: 'Indexed',
	PARTIALLY_INDEXED: 'Partially indexed',
	FAILED: 'Failed'
};
