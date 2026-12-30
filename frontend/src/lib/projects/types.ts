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

export interface ProjectSummary {
	id: string;
	ownerId: string;
	name: string;
	description: string | null;
	archived: boolean;
	deletionRequested?: boolean;
	managementOnly?: boolean;
	settings: string | null;
	systemPrompt: string | null;
	memberCount: number;
	createdAt: string;
	updatedAt: string;
}

export interface ProjectMember {
	id: string;
	projectId: string;
	userId: string;
	roleLabel: string;
	joinedAt: string;
}

export interface CreateProjectPayload {
	name: string;
	description?: string;
	systemPrompt?: string;
}

export interface UpdateProjectPayload {
	name?: string;
	description?: string;
	settings?: string;
	systemPrompt?: string | null;
}

export type WorkspaceContext =
	{ type: 'personal' } | { type: 'project'; projectId: string; projectName: string };

export interface CorpusBinding {
	name: string;
	scope: import('#lib/corpus/types.ts').Corpus['scope'];
	owned: boolean;
	projectUse: boolean;
	id: string;
	projectId: string;
	corpusId: string;
	createdBy: string;
	createdAt: string;
}
