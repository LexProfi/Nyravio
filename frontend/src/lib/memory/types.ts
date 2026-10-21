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
	conversationId: string | null;
	projectId: string | null;
	confidence: number | null;
	createdAt: string;
	updatedAt: string;
}

export interface CreateMemoryFactRequest {
	content: string;
	category?: string;
	projectId?: string;
}

export interface UpdateMemoryFactRequest {
	content: string;
	category?: string;
}

export interface MemoryStats {
	totalFacts: number;
	maxFacts: number;
	categoryCounts: Record<string, number>;
}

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
