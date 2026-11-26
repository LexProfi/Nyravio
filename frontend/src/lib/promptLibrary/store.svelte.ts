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

import type { PromptTemplate, CreatePromptRequest, UpdatePromptRequest } from './types.ts';
import * as promptApi from './api.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

let prompts: PromptTemplate[] = $state([]);
let categories: string[] = $state([]);
let featured: PromptTemplate[] = $state([]);
let isLoading = $state(false);
let error: string | null = $state(null);
let totalElements = $state(0);
let totalPages = $state(0);
let currentPage = $state(0);
const pageSize = 20;
let searchQuery = $state('');
let categoryFilter = $state('');
let pendingSystemComponent: string | null = $state(null);

const VARIABLE_PATTERN = /\{\{\s*(\w+)\s*}}/g;

function extractVariableNames(systemComponent?: string, userComponent?: string): string[] {
	// eslint-disable-next-line svelte/prefer-svelte-reactivity -- local non-reactive set
	const seen = new Set<string>();
	const names: string[] = [];
	for (const text of [systemComponent, userComponent]) {
		if (!text) continue;
		for (const match of text.matchAll(VARIABLE_PATTERN)) {
			const name = match[1];
			const lower = name.toLowerCase();
			if (!seen.has(lower)) {
				seen.add(lower);
				names.push(name);
			}
		}
	}
	return names;
}

function substituteVariables(text: string, values: Record<string, string>): string {
	return text.replace(VARIABLE_PATTERN, (_match, name: string) => {
		const lower = name.toLowerCase();
		for (const [key, val] of Object.entries(values)) {
			if (key.toLowerCase() === lower) return val;
		}
		return `{{${name}}}`;
	});
}

async function loadPrompts(page = 0) {
	const guard = authService.createSessionGuard();
	isLoading = true;
	error = null;
	try {
		const result = await promptApi.listPrompts({
			page,
			size: pageSize,
			search: searchQuery || undefined,
			category: categoryFilter || undefined
		});
		if (!guard.isValid()) return;
		prompts = result.content;
		totalElements = result.totalElements;
		totalPages = result.totalPages;
		currentPage = result.number;
	} catch {
		if (!guard.isValid()) return;
		error = 'Failed to load prompts.';
	} finally {
		if (guard.isValid()) isLoading = false;
	}
}

async function loadPromptsForSlash() {
	const guard = authService.createSessionGuard();
	try {
		const result = await promptApi.listPrompts({ page: 0, size: 50 });
		if (!guard.isValid()) return;
		prompts = result.content;
		totalElements = result.totalElements;
		totalPages = result.totalPages;
		currentPage = result.number;
	} catch {
		// slash overlay can silently fail
	}
}

async function loadCategories() {
	const guard = authService.createSessionGuard();
	try {
		const result = await promptApi.listCategories();
		if (!guard.isValid()) return;
		categories = result;
	} catch {
		// supplementary data
	}
}

async function loadFeatured() {
	const guard = authService.createSessionGuard();
	try {
		const result = await promptApi.listFeatured();
		if (!guard.isValid()) return;
		featured = result;
	} catch {
		// supplementary data
	}
}

async function createPrompt(req: CreatePromptRequest): Promise<PromptTemplate | null> {
	const guard = authService.createSessionGuard();
	try {
		const prompt = await promptApi.createPrompt(req);
		if (!guard.isValid()) return null;
		await loadPrompts(currentPage);
		if (!guard.isValid()) return null;
		await loadCategories();
		return prompt;
	} catch {
		throw new Error('Failed to create prompt.');
	}
}

async function updatePrompt(id: string, req: UpdatePromptRequest): Promise<PromptTemplate | null> {
	const guard = authService.createSessionGuard();
	try {
		const prompt = await promptApi.updatePrompt(id, req);
		if (!guard.isValid()) return null;
		const idx = prompts.findIndex((p) => p.id === id);
		if (idx !== -1) {
			prompts[idx] = prompt;
		}
		await loadCategories();
		return prompt;
	} catch {
		throw new Error('Failed to update prompt.');
	}
}

async function deletePrompt(id: string): Promise<void> {
	const guard = authService.createSessionGuard();
	try {
		await promptApi.deletePrompt(id);
		if (!guard.isValid()) return;
		await loadPrompts(currentPage);
		if (!guard.isValid()) return;
		await loadCategories();
	} catch {
		throw new Error('Failed to delete prompt.');
	}
}

async function duplicatePrompt(id: string): Promise<PromptTemplate | null> {
	const guard = authService.createSessionGuard();
	try {
		const copy = await promptApi.duplicatePrompt(id);
		if (!guard.isValid()) return null;
		await loadPrompts(currentPage);
		return copy;
	} catch {
		throw new Error('Failed to duplicate prompt.');
	}
}

function setSearch(query: string) {
	searchQuery = query;
}

function setCategoryFilter(category: string) {
	categoryFilter = category;
}

function invokePrompt(
	prompt: PromptTemplate,
	variableValues?: Record<string, string>
): { userText: string | null; systemText: string | null } {
	let userText = prompt.userComponent ?? null;
	let systemText = prompt.systemComponent ?? null;

	if (variableValues && Object.keys(variableValues).length > 0) {
		if (userText) userText = substituteVariables(userText, variableValues);
		if (systemText) systemText = substituteVariables(systemText, variableValues);
	}

	pendingSystemComponent = systemText;

	return { userText, systemText };
}

function clearPendingSystemComponent() {
	pendingSystemComponent = null;
}

function consumePendingSystemComponent(): string | null {
	const value = pendingSystemComponent;
	pendingSystemComponent = null;
	return value;
}

function clearOnLogout() {
	prompts = [];
	categories = [];
	featured = [];
	isLoading = false;
	error = null;
	totalElements = 0;
	totalPages = 0;
	currentPage = 0;
	searchQuery = '';
	categoryFilter = '';
	pendingSystemComponent = null;
}

registerSessionStore(clearOnLogout);

export const promptLibraryStore = {
	get prompts(): PromptTemplate[] {
		return prompts;
	},
	get categories(): string[] {
		return categories;
	},
	get featured(): PromptTemplate[] {
		return featured;
	},
	get isLoading(): boolean {
		return isLoading;
	},
	get error(): string | null {
		return error;
	},
	get totalElements(): number {
		return totalElements;
	},
	get totalPages(): number {
		return totalPages;
	},
	get currentPage(): number {
		return currentPage;
	},
	get pageSize(): number {
		return pageSize;
	},
	get searchQuery(): string {
		return searchQuery;
	},
	get categoryFilter(): string {
		return categoryFilter;
	},
	get pendingSystemComponent(): string | null {
		return pendingSystemComponent;
	},
	loadPrompts,
	loadPromptsForSlash,
	loadCategories,
	loadFeatured,
	createPrompt,
	updatePrompt,
	deletePrompt,
	duplicatePrompt,
	setSearch,
	setCategoryFilter,
	invokePrompt,
	clearPendingSystemComponent,
	consumePendingSystemComponent,
	extractVariableNames,
	substituteVariables,
	clearOnLogout
};
