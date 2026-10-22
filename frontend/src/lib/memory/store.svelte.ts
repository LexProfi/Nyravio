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
import type {
	MemoryFact,
	MemoryStats,
	CreateMemoryFactRequest,
	UpdateMemoryFactRequest,
	TagCount,
	SortOption,
	MemoryExportResponse,
	MemoryImportRequest,
	MemoryImportResponse
} from './types.ts';
import * as memoryApi from './api.ts';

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
let tagFilter = $state('');
let allTags: TagCount[] = $state([]);
let viewMode: 'list' | 'timeline' = $state('list');
const selectedIds = new SvelteSet<string>();

async function loadFacts(page = 0) {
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
		facts = result.content;
		totalElements = result.totalElements;
		totalPages = result.totalPages;
		currentPage = result.number;
	} catch {
		error = 'Failed to load memory facts.';
	} finally {
		isLoading = false;
	}
}

async function loadStats() {
	isLoadingStats = true;
	try {
		stats = await memoryApi.getStats();
	} catch {
		// stats are supplementary, don't block UX
	} finally {
		isLoadingStats = false;
	}
}

async function loadTags() {
	try {
		allTags = await memoryApi.getTags();
	} catch {
		// non-blocking
	}
}

async function createFact(req: CreateMemoryFactRequest): Promise<MemoryFact | null> {
	try {
		const fact = await memoryApi.createFact(req);
		await loadFacts(currentPage);
		await loadStats();
		await loadTags();
		return fact;
	} catch {
		throw new Error('Failed to create memory fact.');
	}
}

async function updateFact(id: string, req: UpdateMemoryFactRequest): Promise<MemoryFact | null> {
	try {
		const fact = await memoryApi.updateFact(id, req);
		const idx = facts.findIndex((f) => f.id === id);
		if (idx !== -1) {
			facts[idx] = fact;
		}
		await loadStats();
		await loadTags();
		return fact;
	} catch {
		throw new Error('Failed to update memory fact.');
	}
}

async function deleteFact(id: string): Promise<void> {
	try {
		await memoryApi.deleteFact(id);
		facts = facts.filter((f) => f.id !== id);
		selectedIds.delete(id);
		totalElements = Math.max(0, totalElements - 1);
		await loadStats();
		await loadTags();
	} catch {
		throw new Error('Failed to delete memory fact.');
	}
}

async function batchDelete(): Promise<number> {
	if (selectedIds.size === 0) return 0;
	try {
		const ids = [...selectedIds];
		const result = await memoryApi.batchForget(ids);
		for (const id of ids) {
			selectedIds.delete(id);
		}
		await loadFacts(currentPage);
		await loadStats();
		await loadTags();
		return result.forgotten;
	} catch {
		throw new Error('Failed to delete selected facts.');
	}
}

async function addTag(factId: string, tag: string): Promise<MemoryFact | null> {
	try {
		const fact = await memoryApi.addTag(factId, tag);
		const idx = facts.findIndex((f) => f.id === factId);
		if (idx !== -1) {
			facts[idx] = fact;
		}
		await loadTags();
		return fact;
	} catch {
		throw new Error('Failed to add tag.');
	}
}

async function removeTag(factId: string, tag: string): Promise<MemoryFact | null> {
	try {
		const fact = await memoryApi.removeTag(factId, tag);
		const idx = facts.findIndex((f) => f.id === factId);
		if (idx !== -1) {
			facts[idx] = fact;
		}
		await loadTags();
		return fact;
	} catch {
		throw new Error('Failed to remove tag.');
	}
}

async function bulkAddTag(tag: string): Promise<number> {
	if (selectedIds.size === 0) return 0;
	try {
		const result = await memoryApi.bulkAddTag([...selectedIds], tag);
		await loadFacts(currentPage);
		await loadTags();
		return result.updated;
	} catch {
		throw new Error('Failed to add tag to selected facts.');
	}
}

async function bulkRemoveTag(tag: string): Promise<number> {
	if (selectedIds.size === 0) return 0;
	try {
		const result = await memoryApi.bulkRemoveTag([...selectedIds], tag);
		await loadFacts(currentPage);
		await loadTags();
		return result.updated;
	} catch {
		throw new Error('Failed to remove tag from selected facts.');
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
	try {
		const result = await memoryApi.importFacts(req);
		await loadFacts(0);
		await loadStats();
		await loadTags();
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

function setTagFilter(tag: string) {
	tagFilter = tag;
}

function setViewMode(mode: 'list' | 'timeline') {
	viewMode = mode;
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
	tagFilter = '';
	allTags = [];
	viewMode = 'list';
	selectedIds.clear();
}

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
	get tagFilter() {
		return tagFilter;
	},
	get allTags() {
		return allTags;
	},
	get viewMode() {
		return viewMode;
	},
	get selectedIds() {
		return selectedIds;
	},
	get hasSelection() {
		return selectedIds.size > 0;
	},
	loadFacts,
	loadStats,
	loadTags,
	createFact,
	updateFact,
	deleteFact,
	batchDelete,
	addTag,
	removeTag,
	bulkAddTag,
	bulkRemoveTag,
	exportMemories,
	importMemories,
	setSearch,
	setCategory,
	setSort,
	setTagFilter,
	setViewMode,
	toggleSelection,
	selectAll,
	clearSelection,
	clearOnLogout
};
