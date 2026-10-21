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

// @vitest-environment jsdom
import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import type { MemoryFact, MemoryStats } from '../types.ts';

if (typeof Element.prototype.animate === 'undefined') {
	Element.prototype.animate = vi.fn().mockReturnValue({
		onfinish: null,
		cancel: vi.fn(),
		finished: Promise.resolve()
	});
}

let mockFacts: MemoryFact[] = [];
let mockStats: MemoryStats | null = null;
let mockIsLoading = false;
let mockError: string | null = null;
let mockTotalElements = 0;
let mockTotalPages = 0;
let mockCurrentPage = 0;
let mockSearchQuery = '';
let mockCategoryFilter = '';
const mockSelectedIds = new Set<string>();

const mockLoadFacts = vi.fn();
const mockLoadStats = vi.fn();
const mockCreateFact = vi.fn();
const mockUpdateFact = vi.fn();
const mockDeleteFact = vi.fn();
const mockBatchDelete = vi.fn();
const mockSetSearch = vi.fn();
const mockSetCategory = vi.fn();
const mockToggleSelection = vi.fn();
const mockSelectAll = vi.fn();
const mockClearSelection = vi.fn();

vi.mock('#lib/memory/store.svelte.ts', () => ({
	memoryStore: {
		get facts() { return mockFacts; },
		get stats() { return mockStats; },
		get isLoading() { return mockIsLoading; },
		get isLoadingStats() { return false; },
		get error() { return mockError; },
		get totalElements() { return mockTotalElements; },
		get totalPages() { return mockTotalPages; },
		get currentPage() { return mockCurrentPage; },
		get pageSize() { return 20; },
		get searchQuery() { return mockSearchQuery; },
		get categoryFilter() { return mockCategoryFilter; },
		get selectedIds() { return mockSelectedIds; },
		get hasSelection() { return mockSelectedIds.size > 0; },
		loadFacts: mockLoadFacts,
		loadStats: mockLoadStats,
		createFact: mockCreateFact,
		updateFact: mockUpdateFact,
		deleteFact: mockDeleteFact,
		batchDelete: mockBatchDelete,
		setSearch: mockSetSearch,
		setCategory: mockSetCategory,
		toggleSelection: mockToggleSelection,
		selectAll: mockSelectAll,
		clearSelection: mockClearSelection,
		clearOnLogout: vi.fn()
	}
}));

vi.mock('#lib/memory/types.ts', async (importOriginal) => {
	const orig = await importOriginal<typeof import('../types.ts')>();
	return orig;
});

vi.mock('$app/navigation', () => ({
	goto: vi.fn()
}));

vi.mock('svelte-sonner', () => ({
	toast: { success: vi.fn(), error: vi.fn() }
}));

vi.mock('#lib/utils/time.ts', () => ({
	formatTimestamp: (date: string) => date
}));

vi.mock('#lib/stores/displaySettings.svelte.ts', () => ({
	displaySettingsStore: { get timestampFormat() { return 'relative'; } }
}));

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: { get active() { return true; } }
}));

// Dynamic import to avoid hoisting issues
const importPage = () => import('../../../routes/(app)/memory/+page.svelte');

afterEach(() => {
	cleanup();
	mockFacts = [];
	mockStats = null;
	mockIsLoading = false;
	mockError = null;
	mockTotalElements = 0;
	mockTotalPages = 0;
	mockCurrentPage = 0;
	mockSearchQuery = '';
	mockCategoryFilter = '';
	mockSelectedIds.clear();
	vi.clearAllMocks();
});

describe('Memory Page', () => {
	it('calls loadFacts and loadStats on mount', async () => {
		const Page = (await importPage()).default;
		render(Page);
		expect(mockLoadFacts).toHaveBeenCalled();
		expect(mockLoadStats).toHaveBeenCalled();
	});

	it('shows loading spinner when isLoading is true', async () => {
		mockIsLoading = true;
		const Page = (await importPage()).default;
		const { container } = render(Page);
		expect(container.querySelector('.memory-loading')).toBeTruthy();
	});

	it('shows error state', async () => {
		mockError = 'Failed to load memory facts.';
		const Page = (await importPage()).default;
		render(Page);
		expect(screen.getByText('Failed to load memory facts.')).toBeTruthy();
	});

	it('shows empty state when no facts', async () => {
		const Page = (await importPage()).default;
		render(Page);
		expect(screen.getByText('No memory facts yet')).toBeTruthy();
		expect(screen.getByText('Add your first fact')).toBeTruthy();
	});

	it('renders fact list', async () => {
		mockFacts = [
			{
				id: 'f1',
				content: 'I prefer dark mode',
				category: 'preference',
				conversationId: null,
				projectId: null,
				confidence: null,
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T00:00:00Z'
			},
			{
				id: 'f2',
				content: 'I am a senior engineer',
				category: 'profession',
				conversationId: null,
				projectId: null,
				confidence: null,
				createdAt: '2026-01-02T00:00:00Z',
				updatedAt: '2026-01-02T00:00:00Z'
			}
		];
		mockTotalElements = 2;
		const Page = (await importPage()).default;
		render(Page);
		expect(screen.getByText('I prefer dark mode')).toBeTruthy();
		expect(screen.getByText('I am a senior engineer')).toBeTruthy();
	});

	it('renders category badges on fact cards', async () => {
		mockFacts = [
			{
				id: 'f1',
				content: 'test fact',
				category: 'technical_skill',
				conversationId: null,
				projectId: null,
				confidence: null,
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T00:00:00Z'
			}
		];
		const Page = (await importPage()).default;
		const { container } = render(Page);
		const badge = container.querySelector('.memory-card-category');
		expect(badge?.textContent).toBe('Technical Skill');
	});

	it('shows usage stats', async () => {
		mockStats = { totalFacts: 42, maxFacts: 500, categoryCounts: { preference: 10, identity: 5 } };
		const Page = (await importPage()).default;
		render(Page);
		expect(screen.getByText('42 / 500 facts')).toBeTruthy();
		expect(screen.getByText('8% used')).toBeTruthy();
	});

	it('opens create form when clicking Add fact', async () => {
		const Page = (await importPage()).default;
		const { container } = render(Page);
		await fireEvent.click(screen.getByText('Add fact'));
		const formTitle = container.querySelector('.form-title');
		expect(formTitle?.textContent?.trim()).toBe('Add fact');
		expect(container.querySelector('.form-textarea')).toBeTruthy();
	});

	it('opens edit form when clicking edit button', async () => {
		mockFacts = [
			{
				id: 'f1',
				content: 'My fact content',
				category: 'general',
				conversationId: null,
				projectId: null,
				confidence: null,
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T00:00:00Z'
			}
		];
		const Page = (await importPage()).default;
		render(Page);
		const editBtn = screen.getByLabelText('Edit fact');
		await fireEvent.click(editBtn);
		expect(screen.getByText('Edit fact')).toBeTruthy();
	});

	it('shows delete confirmation dialog', async () => {
		mockFacts = [
			{
				id: 'f1',
				content: 'Deletable fact',
				category: 'general',
				conversationId: null,
				projectId: null,
				confidence: null,
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T00:00:00Z'
			}
		];
		const Page = (await importPage()).default;
		render(Page);
		const forgetBtn = screen.getByLabelText('Forget fact');
		await fireEvent.click(forgetBtn);
		expect(screen.getByText('Forget this fact')).toBeTruthy();
	});

	it('renders pagination when multiple pages', async () => {
		mockFacts = [
			{
				id: 'f1',
				content: 'page fact',
				category: 'general',
				conversationId: null,
				projectId: null,
				confidence: null,
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T00:00:00Z'
			}
		];
		mockTotalPages = 3;
		mockCurrentPage = 1;
		const Page = (await importPage()).default;
		render(Page);
		expect(screen.getByText('Page 2 of 3')).toBeTruthy();
		expect(screen.getByText('Previous')).toBeTruthy();
		expect(screen.getByText('Next')).toBeTruthy();
	});

	it('shows search input', async () => {
		const Page = (await importPage()).default;
		render(Page);
		const searchInput = screen.getByPlaceholderText('Search facts...');
		expect(searchInput).toBeTruthy();
	});

	it('shows project scope badge', async () => {
		mockFacts = [
			{
				id: 'f1',
				content: 'project-scoped fact',
				category: 'general',
				conversationId: null,
				projectId: 'proj-123',
				confidence: null,
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T00:00:00Z'
			}
		];
		const Page = (await importPage()).default;
		render(Page);
		expect(screen.getByText('project')).toBeTruthy();
	});

	it('has category select filter', async () => {
		const Page = (await importPage()).default;
		const { container } = render(Page);
		const select = container.querySelector('.memory-category-select') as HTMLSelectElement;
		expect(select).toBeTruthy();
		expect(select.querySelector('option[value=""]')?.textContent).toBe('All categories');
	});
});
