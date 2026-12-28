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

import { SvelteSet } from 'svelte/reactivity';
import { authService } from '#lib/auth/service.svelte.ts';
import type {
	MemoryFact,
	MemoryStats,
	CreateMemoryFactRequest,
	UpdateMemoryFactRequest,
	SortOption,
	MemoryExportResponse,
	MemoryImportRequest,
	MemoryImportResponse
} from './types.ts';
import * as memoryApi from './api.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

let facts: MemoryFact[] = $state([]);
let stats: MemoryStats | null = $state(null);
let isLoading = $state(false);
let isLoadingStats = $state(false);
let error: string | null = $state(null);
let totalElements = $state(0);
let totalPages = $state(0);
let currentPage = $state(0);
const pageSize = 20;
let searchQuery = $state('');
let categoryFilter = $state('');
let sortOption: SortOption = $state('createdAt,desc');
const selectedIds = new SvelteSet<string>();

// Plain counter (not $state) — staleness guard for in-flight operations.
import { memoryChanged } from './outcome.ts';
let generation = 0;
let listRequest = 0;
let statsRequest = 0;

async function loadFacts(page = 0): Promise<void> {
	const guard = authService.createSessionGuard();
	const gen = generation;
	const request = ++listRequest;
	isLoading = true;
	error = null;
	try {
		const result = await memoryApi.listFacts({
			page,
			size: pageSize,
			search: searchQuery || undefined,
			category: categoryFilter || undefined,
			sort: sortOption
		});
		if (!guard.isValid() || gen !== generation || request !== listRequest) return;
		if (page > 0 && result.totalPages <= page)
			return await loadFacts(Math.max(0, result.totalPages - 1));
		facts = result.content;
		totalElements = result.totalElements;
		totalPages = result.totalPages;
		currentPage = result.number;
	} catch {
		if (!guard.isValid() || gen !== generation || request !== listRequest) return;
		error = 'Failed to load memory facts.';
	} finally {
		if (guard.isValid() && request === listRequest) isLoading = false;
	}
}

async function loadStats() {
	const guard = authService.createSessionGuard();
	const gen = generation;
	const request = ++statsRequest;
	isLoadingStats = true;
	try {
		const result = await memoryApi.getStats();
		if (!guard.isValid() || gen !== generation || request !== statsRequest) return;
		stats = result;
	} catch {
		// stats are supplementary, don't block UX
	} finally {
		if (guard.isValid() && request === statsRequest) isLoadingStats = false;
	}
}

async function createFact(req: CreateMemoryFactRequest): Promise<MemoryFact | null> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const fact = await memoryApi.createFact(req);
		if (!guard.isValid()) return null;
		await loadFacts(currentPage);
		await loadStats();
		if (guard.isValid()) memoryChanged(false);
		return fact;
	} catch {
		throw new Error('Failed to create memory fact.');
	}
}

async function updateFact(id: string, req: UpdateMemoryFactRequest): Promise<MemoryFact | null> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const fact = await memoryApi.updateFact(id, req);
		if (!guard.isValid()) return null;
		await loadFacts(currentPage);
		await loadStats();
		if (guard.isValid()) memoryChanged(false);
		return fact;
	} catch {
		throw new Error('Failed to update memory fact.');
	}
}

async function deleteFact(id: string, version?: number): Promise<void> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const factVersion = version ?? facts.find((f) => f.id === id)?.version ?? 0;
		await memoryApi.deleteFact(id, factVersion);
		if (!guard.isValid()) return;
		facts = facts.filter((f) => f.id !== id);
		selectedIds.delete(id);
		await loadFacts(currentPage);
		await loadStats();
		if (guard.isValid()) memoryChanged(false);
	} catch {
		throw new Error('Failed to delete memory fact.');
	}
}

async function batchDelete(): Promise<number> {
	if (selectedIds.size === 0) return 0;
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const ids = [...selectedIds];
		const result = await memoryApi.batchForget(ids);
		if (!guard.isValid()) return 0;
		for (const id of ids) {
			selectedIds.delete(id);
		}
		await loadFacts(currentPage);
		await loadStats();
		if (guard.isValid()) memoryChanged(false);
		return result.forgotten;
	} catch {
		throw new Error('Failed to delete selected facts.');
	}
}

async function exportMemories(): Promise<MemoryExportResponse> {
	try {
		return await memoryApi.exportFacts();
	} catch {
		throw new Error('Failed to export memories.');
	}
}

async function importMemories(req: MemoryImportRequest): Promise<MemoryImportResponse> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const result = await memoryApi.importFacts(req);
		if (!guard.isValid()) return result;
		await loadFacts(0);
		await loadStats();
		if (guard.isValid()) memoryChanged(false);
		return result;
	} catch {
		throw new Error('Failed to import memories.');
	}
}

function setSearch(query: string) {
	searchQuery = query;
}

function setCategory(category: string) {
	categoryFilter = category;
}

function setSort(sort: SortOption) {
	sortOption = sort;
}

function toggleSelection(id: string) {
	if (selectedIds.has(id)) {
		selectedIds.delete(id);
	} else {
		selectedIds.add(id);
	}
}

function selectAll() {
	for (const fact of facts) {
		selectedIds.add(fact.id);
	}
}

function clearSelection() {
	selectedIds.clear();
}

function clearOnLogout() {
	generation++;
	facts = [];
	stats = null;
	isLoading = false;
	isLoadingStats = false;
	error = null;
	totalElements = 0;
	totalPages = 0;
	currentPage = 0;
	searchQuery = '';
	categoryFilter = '';
	sortOption = 'createdAt,desc';
	selectedIds.clear();
}

registerSessionStore(clearOnLogout);

export const memoryStore = {
	get facts() {
		return facts;
	},
	get stats() {
		return stats;
	},
	get isLoading() {
		return isLoading;
	},
	get isLoadingStats() {
		return isLoadingStats;
	},
	get error() {
		return error;
	},
	get totalElements() {
		return totalElements;
	},
	get totalPages() {
		return totalPages;
	},
	get currentPage() {
		return currentPage;
	},
	get pageSize() {
		return pageSize;
	},
	get searchQuery() {
		return searchQuery;
	},
	get categoryFilter() {
		return categoryFilter;
	},
	get sortOption() {
		return sortOption;
	},
	get selectedIds() {
		return selectedIds;
	},
	get hasSelection() {
		return selectedIds.size > 0;
	},
	loadFacts,
	loadStats,
	createFact,
	updateFact,
	deleteFact,
	batchDelete,
	exportMemories,
	importMemories,
	setSearch,
	setCategory,
	setSort,
	toggleSelection,
	selectAll,
	clearSelection,
	clearOnLogout
};
