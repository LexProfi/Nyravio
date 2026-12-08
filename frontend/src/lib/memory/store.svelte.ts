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
	ScopeFilter,
	MemoryExportResponse,
	MemoryImportRequest,
	MemoryImportResponse,
	BatchForgetResponse,
	ImportPreviewResponse,
	ImportConfirmRequest,
	ChangeScopeRequest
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
let scopeFilter: ScopeFilter = $state('ALL');
let sourceTypeFilter = $state('');
let sortOption: SortOption = $state('createdAt,desc');
const selectedIds = new SvelteSet<string>();

// Plain counter (not $state) — staleness guard for in-flight operations.
let generation = 0;

/**
 * Requests a server-issued operation token for idempotent mutations.
 * Fail-closed: throws on failure so callers never proceed without identity.
 */
async function acquireToken(commandType: string): Promise<string> {
	const { token } = await memoryApi.requestOperationToken(commandType);
	if (!token) throw new Error('Failed to acquire operation token');
	return token;
}

async function loadFacts(page = 0) {
	const guard = authService.createSessionGuard();
	const gen = generation;
	isLoading = true;
	error = null;
	try {
		const result = await memoryApi.listFacts({
			page,
			size: pageSize,
			search: searchQuery || undefined,
			category: categoryFilter || undefined,
			scope: scopeFilter !== 'ALL' ? scopeFilter : undefined,
			sourceType: sourceTypeFilter || undefined,
			sort: sortOption
		});
		if (!guard.isValid() || gen !== generation) return;
		facts = result.content;
		totalElements = result.totalElements;
		totalPages = result.totalPages;
		currentPage = result.number;
	} catch {
		if (!guard.isValid()) return;
		error = 'Failed to load memory facts.';
	} finally {
		if (guard.isValid()) isLoading = false;
	}
}

async function loadStats() {
	const guard = authService.createSessionGuard();
	const gen = generation;
	isLoadingStats = true;
	try {
		const result = await memoryApi.getStats();
		if (!guard.isValid() || gen !== generation) return;
		stats = result;
	} catch {
		// stats are supplementary, don't block UX
	} finally {
		if (guard.isValid()) isLoadingStats = false;
	}
}

async function createFact(req: CreateMemoryFactRequest): Promise<MemoryFact | null> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const operationToken = await acquireToken('CREATE');
		const fact = await memoryApi.createFact({ ...req, operationToken });
		if (!guard.isValid()) return null;
		await loadFacts(currentPage);
		await loadStats();
		return fact;
	} catch {
		throw new Error('Failed to create memory fact.');
	}
}

async function updateFact(id: string, req: UpdateMemoryFactRequest): Promise<MemoryFact | null> {
	const guard = authService.createSessionGuard();
	generation++;
	const operationToken = await acquireToken('UPDATE');
	const fact = await memoryApi.updateFact(id, { ...req, operationToken });
	if (!guard.isValid()) return null;
	const idx = facts.findIndex((f) => f.id === id);
	if (idx !== -1) {
		facts[idx] = fact;
	}
	await loadStats();
	return fact;
}

async function deleteFact(id: string, expectedVersion: number): Promise<void> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const operationToken = await acquireToken('FORGET_BY_ID');
		await memoryApi.deleteFact(id, expectedVersion, operationToken);
		if (!guard.isValid()) return;
		facts = facts.filter((f) => f.id !== id);
		selectedIds.delete(id);
		totalElements = Math.max(0, totalElements - 1);
		await loadStats();
	} catch {
		throw new Error('Failed to delete memory fact.');
	}
}

async function batchDelete(): Promise<BatchForgetResponse> {
	if (selectedIds.size === 0) return { forgotten: 0, total: 0, outcomes: {} };
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const ids = [...selectedIds];
		const operationToken = await acquireToken('BATCH_FORGET');
		const result = await memoryApi.batchForget(ids, operationToken);
		if (!guard.isValid()) return result;
		for (const id of ids) {
			selectedIds.delete(id);
		}
		await loadFacts(currentPage);
		await loadStats();
		return result;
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

async function changeScope(
	factId: string,
	projectId: string | null,
	expectedVersion: number
): Promise<MemoryFact | null> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const operationToken = await acquireToken('SCOPE_CHANGE');
		const fact = await memoryApi.changeScope(factId, {
			projectId,
			expectedVersion,
			operationToken
		});
		if (!guard.isValid()) return null;
		const idx = facts.findIndex((f) => f.id === factId);
		if (idx !== -1) {
			facts[idx] = fact;
		}
		return fact;
	} catch {
		throw new Error('Failed to change fact scope.');
	}
}

async function previewImport(req: MemoryImportRequest): Promise<ImportPreviewResponse> {
	try {
		return await memoryApi.previewImport(req);
	} catch {
		throw new Error('Failed to preview import.');
	}
}

async function confirmImport(
	previewToken: string,
	operationToken: string,
	allowResurrection: boolean
): Promise<MemoryImportResponse> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const result = await memoryApi.confirmImport({
			previewToken,
			allowResurrection,
			operationToken
		});
		if (!guard.isValid()) return result;
		await loadFacts(0);
		await loadStats();
		return result;
	} catch {
		throw new Error('Failed to confirm import.');
	}
}

async function forgetByScope(projectId?: string): Promise<number> {
	const guard = authService.createSessionGuard();
	generation++;
	try {
		const operationToken = await acquireToken('FORGET_BY_SCOPE');
		const result = await memoryApi.forgetByScope(projectId, operationToken);
		if (!guard.isValid()) return 0;
		await loadFacts(currentPage);
		await loadStats();
		return result.forgotten;
	} catch {
		throw new Error('Failed to delete facts by scope.');
	}
}

function setSearch(query: string) {
	searchQuery = query;
}

function setCategory(category: string) {
	categoryFilter = category;
}

function setScope(scope: ScopeFilter) {
	scopeFilter = scope;
}

function setSourceType(source: string) {
	sourceTypeFilter = source;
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
	scopeFilter = 'ALL';
	sourceTypeFilter = '';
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
	get scopeFilter() {
		return scopeFilter;
	},
	get sourceTypeFilter() {
		return sourceTypeFilter;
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
	changeScope,
	previewImport,
	confirmImport,
	forgetByScope,
	setSearch,
	setCategory,
	setScope,
	setSourceType,
	setSort,
	toggleSelection,
	selectAll,
	clearSelection,
	clearOnLogout
};
