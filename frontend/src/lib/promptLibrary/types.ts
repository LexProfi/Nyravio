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

export type PromptVisibility = 'PRIVATE' | 'PROJECT' | 'TENANT';

export interface PromptVariableDefinition {
	name: string;
	label: string | null;
	description: string | null;
	defaultValue: string | null;
}

export interface PromptTemplate {
	id: string;
	title: string;
	description: string | null;
	systemComponent: string | null;
	userComponent: string | null;
	category: string | null;
	visibility: PromptVisibility;
	projectId: string | null;
	ownerId: string;
	featured: boolean;
	featuredPosition: number | null;
	variables: PromptVariableDefinition[];
	createdAt: string;
	updatedAt: string;
}

export interface CreatePromptRequest {
	title: string;
	description?: string;
	systemComponent?: string;
	userComponent?: string;
	category?: string;
	visibility?: PromptVisibility;
	projectId?: string;
	variables?: PromptVariableDefinition[];
}

export interface UpdatePromptRequest {
	title: string;
	description?: string;
	systemComponent?: string;
	userComponent?: string;
	category?: string;
	visibility?: PromptVisibility;
	projectId?: string;
	variables?: PromptVariableDefinition[];
}
