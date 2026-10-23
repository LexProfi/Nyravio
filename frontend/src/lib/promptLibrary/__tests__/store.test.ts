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

import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import type { PromptTemplate } from '../types.ts';

let fetchMock: ReturnType<typeof vi.fn>;

function mockFetchJson(data: unknown): Response {
	return {
		ok: true,
		status: 200,
		statusText: 'OK',
		json: () => Promise.resolve(data),
		headers: new Headers(),
		redirected: false,
		type: 'basic',
		url: '',
		body: null,
		bodyUsed: false,
		clone: vi.fn(),
		arrayBuffer: vi.fn(),
		blob: vi.fn(),
		formData: vi.fn(),
		text: vi.fn(),
		bytes: vi.fn()
	} as unknown as Response;
}

function mockFetch204(): Response {
	return {
		ok: true,
		status: 204,
		statusText: 'No Content',
		json: vi.fn(),
		headers: new Headers(),
		redirected: false,
		type: 'basic',
		url: '',
		body: null,
		bodyUsed: false,
		clone: vi.fn(),
		arrayBuffer: vi.fn(),
		blob: vi.fn(),
		formData: vi.fn(),
		text: vi.fn(),
		bytes: vi.fn()
	} as unknown as Response;
}

function makePrompt(overrides: Partial<PromptTemplate> = {}): PromptTemplate {
	return {
		id: 'p1',
		title: 'Test Prompt',
		description: null,
		systemComponent: null,
		userComponent: 'Hello {{name}}',
		category: null,
		visibility: 'PRIVATE',
		projectId: null,
		ownerId: 'u1',
		featured: false,
		featuredPosition: null,
		variables: [],
		createdAt: '2026-01-01T00:00:00Z',
		updatedAt: '2026-01-01T00:00:00Z',
		...overrides
	};
}

function mockPageResponse(content: PromptTemplate[]) {
	return {
		content,
		totalElements: content.length,
		totalPages: 1,
		number: 0,
		size: 20
	};
}

beforeEach(() => {
	vi.resetModules();
	fetchMock = vi.fn();
	vi.stubGlobal('fetch', fetchMock);
	vi.stubGlobal('localStorage', {
		getItem: vi.fn(() => null),
		setItem: vi.fn(),
		removeItem: vi.fn()
	});
});

afterEach(() => {
	vi.unstubAllGlobals();
});

describe('promptLibraryStore.extractVariableNames', () => {
	it('extracts from both components', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const names = promptLibraryStore.extractVariableNames(
			'You are {{role}}',
			'Translate {{text}} to {{language}}'
		);
		expect(names).toEqual(['role', 'text', 'language']);
	});

	it('deduplicates case-insensitively', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const names = promptLibraryStore.extractVariableNames(
			'{{Name}} says',
			'Hello {{name}}'
		);
		expect(names).toEqual(['Name']);
	});

	it('returns empty array for no variables', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const names = promptLibraryStore.extractVariableNames('No vars here', 'Plain text');
		expect(names).toEqual([]);
	});

	it('handles undefined components', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const names = promptLibraryStore.extractVariableNames(undefined, undefined);
		expect(names).toEqual([]);
	});

	it('handles whitespace in braces', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const names = promptLibraryStore.extractVariableNames('{{  topic  }}', undefined);
		expect(names).toEqual(['topic']);
	});
});

describe('promptLibraryStore.substituteVariables', () => {
	it('replaces matched variables', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const result = promptLibraryStore.substituteVariables(
			'Hello {{name}}, welcome to {{place}}',
			{ name: 'Alice', place: 'Wonderland' }
		);
		expect(result).toBe('Hello Alice, welcome to Wonderland');
	});

	it('case-insensitive matching', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const result = promptLibraryStore.substituteVariables(
			'Hello {{Name}}',
			{ name: 'Bob' }
		);
		expect(result).toBe('Hello Bob');
	});

	it('keeps unmatched placeholders', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const result = promptLibraryStore.substituteVariables(
			'Hello {{name}} in {{city}}',
			{ name: 'Eve' }
		);
		expect(result).toBe('Hello Eve in {{city}}');
	});
});

describe('promptLibraryStore.loadPrompts', () => {
	it('loads prompts from API', async () => {
		const p = makePrompt();
		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse([p])));

		const { promptLibraryStore } = await import('../store.svelte');
		await promptLibraryStore.loadPrompts();

		expect(promptLibraryStore.prompts).toHaveLength(1);
		expect(promptLibraryStore.prompts[0].title).toBe('Test Prompt');
		expect(promptLibraryStore.totalElements).toBe(1);
		expect(promptLibraryStore.isLoading).toBe(false);
	});

	it('sets error on failure', async () => {
		fetchMock.mockRejectedValue(new Error('Network'));

		const { promptLibraryStore } = await import('../store.svelte');
		await promptLibraryStore.loadPrompts();

		expect(promptLibraryStore.error).toBe('Failed to load prompts.');
		expect(promptLibraryStore.isLoading).toBe(false);
	});
});

describe('promptLibraryStore.loadCategories', () => {
	it('loads categories', async () => {
		fetchMock.mockResolvedValue(mockFetchJson(['coding', 'writing']));

		const { promptLibraryStore } = await import('../store.svelte');
		await promptLibraryStore.loadCategories();

		expect(promptLibraryStore.categories).toEqual(['coding', 'writing']);
	});

	it('silently handles failure', async () => {
		fetchMock.mockRejectedValue(new Error('fail'));

		const { promptLibraryStore } = await import('../store.svelte');
		await promptLibraryStore.loadCategories();

		expect(promptLibraryStore.categories).toEqual([]);
	});
});

describe('promptLibraryStore.loadFeatured', () => {
	it('loads featured prompts', async () => {
		const p = makePrompt({ featured: true });
		fetchMock.mockResolvedValue(mockFetchJson([p]));

		const { promptLibraryStore } = await import('../store.svelte');
		await promptLibraryStore.loadFeatured();

		expect(promptLibraryStore.featured).toHaveLength(1);
	});
});

describe('promptLibraryStore.createPrompt', () => {
	it('creates and reloads', async () => {
		const created = makePrompt({ id: 'new-1', title: 'New Prompt' });
		fetchMock
			.mockResolvedValueOnce(mockFetchJson(created))
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse([created])))
			.mockResolvedValueOnce(mockFetchJson(['coding']));

		const { promptLibraryStore } = await import('../store.svelte');
		const result = await promptLibraryStore.createPrompt({ title: 'New Prompt' });

		expect(result).not.toBeNull();
		expect(result!.title).toBe('New Prompt');
	});

	it('throws on failure', async () => {
		fetchMock.mockResolvedValue({
			...mockFetchJson(null),
			ok: false,
			status: 500
		} as Response);

		const { promptLibraryStore } = await import('../store.svelte');
		await expect(promptLibraryStore.createPrompt({ title: 'X' })).rejects.toThrow(
			'Failed to create prompt.'
		);
	});
});

describe('promptLibraryStore.deletePrompt', () => {
	it('deletes and reloads', async () => {
		const p = makePrompt();
		fetchMock
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse([p])))
			.mockResolvedValueOnce(mockFetch204())
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse([])))
			.mockResolvedValueOnce(mockFetchJson([]));

		const { promptLibraryStore } = await import('../store.svelte');
		await promptLibraryStore.loadPrompts();
		await promptLibraryStore.deletePrompt('p1');

		expect(promptLibraryStore.prompts).toHaveLength(0);
	});
});

describe('promptLibraryStore.invokePrompt', () => {
	it('returns user and system text', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const p = makePrompt({
			systemComponent: 'You are a {{role}}',
			userComponent: 'Help me with {{task}}'
		});

		const result = promptLibraryStore.invokePrompt(p, { role: 'teacher', task: 'math' });

		expect(result.systemText).toBe('You are a teacher');
		expect(result.userText).toBe('Help me with math');
	});

	it('sets pendingSystemComponent', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const p = makePrompt({ systemComponent: 'Be helpful' });

		promptLibraryStore.invokePrompt(p);

		expect(promptLibraryStore.pendingSystemComponent).toBe('Be helpful');
	});

	it('does not set pendingSystemComponent when no system text', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const p = makePrompt({ systemComponent: null, userComponent: 'Just user text' });

		promptLibraryStore.invokePrompt(p);

		expect(promptLibraryStore.pendingSystemComponent).toBeNull();
	});

	it('returns null texts when components missing', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const p = makePrompt({ systemComponent: null, userComponent: null });

		const result = promptLibraryStore.invokePrompt(p);

		expect(result.userText).toBeNull();
		expect(result.systemText).toBeNull();
	});
});

describe('promptLibraryStore.consumePendingSystemComponent', () => {
	it('returns and clears pending system component', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const p = makePrompt({ systemComponent: 'System text' });

		promptLibraryStore.invokePrompt(p);
		expect(promptLibraryStore.pendingSystemComponent).toBe('System text');

		const consumed = promptLibraryStore.consumePendingSystemComponent();
		expect(consumed).toBe('System text');
		expect(promptLibraryStore.pendingSystemComponent).toBeNull();
	});

	it('returns null when nothing pending', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		const result = promptLibraryStore.consumePendingSystemComponent();
		expect(result).toBeNull();
	});
});

describe('promptLibraryStore.setSearch and setCategoryFilter', () => {
	it('sets search query', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		promptLibraryStore.setSearch('coding');
		expect(promptLibraryStore.searchQuery).toBe('coding');
	});

	it('sets category filter', async () => {
		const { promptLibraryStore } = await import('../store.svelte');
		promptLibraryStore.setCategoryFilter('writing');
		expect(promptLibraryStore.categoryFilter).toBe('writing');
	});
});

describe('promptLibraryStore.clearOnLogout', () => {
	it('resets all state', async () => {
		const p = makePrompt();
		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse([p])));

		const { promptLibraryStore } = await import('../store.svelte');
		await promptLibraryStore.loadPrompts();
		promptLibraryStore.setSearch('test');
		promptLibraryStore.setCategoryFilter('cat');
		promptLibraryStore.invokePrompt(
			makePrompt({ systemComponent: 'sys' })
		);

		promptLibraryStore.clearOnLogout();

		expect(promptLibraryStore.prompts).toEqual([]);
		expect(promptLibraryStore.categories).toEqual([]);
		expect(promptLibraryStore.featured).toEqual([]);
		expect(promptLibraryStore.isLoading).toBe(false);
		expect(promptLibraryStore.error).toBeNull();
		expect(promptLibraryStore.totalElements).toBe(0);
		expect(promptLibraryStore.totalPages).toBe(0);
		expect(promptLibraryStore.currentPage).toBe(0);
		expect(promptLibraryStore.searchQuery).toBe('');
		expect(promptLibraryStore.categoryFilter).toBe('');
		expect(promptLibraryStore.pendingSystemComponent).toBeNull();
	});
});
