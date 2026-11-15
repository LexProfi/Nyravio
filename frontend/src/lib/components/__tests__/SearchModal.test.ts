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
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, cleanup, fireEvent } from '@testing-library/svelte';
import SearchModal from '../SearchModal.svelte';

let mockIsOpen = false;
let mockQuery = '';
let mockResults: Array<{
	threadId: string;
	title: string;
	snippet: string;
	score: number;
	projectId: string | null;
	updatedAt: string;
}> = [];
let mockTotal = 0;
let mockIsLoading = false;
let mockError: string | null = null;
let mockSelectedIndex = 0;
let mockSearchHistory: Array<{ query: string; timestamp: number }> = [];

const mockOpen = vi.fn(() => {
	mockIsOpen = true;
});
const mockClose = vi.fn(() => {
	mockIsOpen = false;
});
const mockSetQuery = vi.fn();
const mockExecuteSearch = vi.fn();
const mockSetProjectFilter = vi.fn();
const mockSelectNext = vi.fn();
const mockSelectPrev = vi.fn();
const mockAddToHistory = vi.fn();
const mockRemoveHistoryEntry = vi.fn();
const mockClearHistory = vi.fn();
const mockClearOnLogout = vi.fn();

vi.mock('#lib/search/store.svelte.ts', () => ({
	searchStore: {
		get isOpen() {
			return mockIsOpen;
		},
		get query() {
			return mockQuery;
		},
		get results() {
			return mockResults;
		},
		get total() {
			return mockTotal;
		},
		get isLoading() {
			return mockIsLoading;
		},
		get error() {
			return mockError;
		},
		get projectFilter() {
			return null;
		},
		get selectedIndex() {
			return mockSelectedIndex;
		},
		get searchHistory() {
			return mockSearchHistory;
		},
		open: () => mockOpen(),
		close: () => mockClose(),
		setQuery: (q: string) => mockSetQuery(q),
		executeSearch: () => mockExecuteSearch(),
		setProjectFilter: (id: string | null) => mockSetProjectFilter(id),
		selectNext: () => mockSelectNext(),
		selectPrev: () => mockSelectPrev(),
		addToHistory: (q: string) => mockAddToHistory(q),
		removeHistoryEntry: (q: string) => mockRemoveHistoryEntry(q),
		clearHistory: () => mockClearHistory(),
		clearOnLogout: () => mockClearOnLogout()
	}
}));

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: {
		get active() {
			return true;
		}
	}
}));

vi.mock('#lib/projects/store.svelte.ts', () => ({
	projectStore: {
		get projects() {
			return [];
		}
	}
}));

vi.mock('$app/navigation', () => ({
	goto: vi.fn()
}));

beforeEach(() => {
	vi.clearAllMocks();
	mockIsOpen = false;
	mockQuery = '';
	mockResults = [];
	mockTotal = 0;
	mockIsLoading = false;
	mockError = null;
	mockSelectedIndex = 0;
	mockSearchHistory = [];
});

afterEach(() => {
	cleanup();
});

describe('SearchModal', () => {
	it('does not render when open is false', () => {
		render(SearchModal, { open: false, onclose: vi.fn() });
		expect(screen.queryByRole('dialog')).toBeNull();
	});

	it('renders dialog when open is true', () => {
		render(SearchModal, { open: true, onclose: vi.fn() });
		expect(screen.getByRole('dialog')).toBeTruthy();
	});

	it('renders search input', () => {
		render(SearchModal, { open: true, onclose: vi.fn() });
		expect(screen.getByLabelText('Search query')).toBeTruthy();
	});

	it('calls onclose when Escape is pressed', async () => {
		const onclose = vi.fn();
		render(SearchModal, { open: true, onclose });
		await fireEvent.keyDown(document, { key: 'Escape' });
		expect(mockClose).toHaveBeenCalled();
		expect(onclose).toHaveBeenCalled();
	});

	it('calls onclose when backdrop is clicked', async () => {
		const onclose = vi.fn();
		render(SearchModal, { open: true, onclose });
		const backdrop = document.querySelector('.search-backdrop');
		expect(backdrop).toBeTruthy();
		await fireEvent.click(backdrop!);
		expect(onclose).toHaveBeenCalled();
	});

	it('renders loading skeleton when isLoading', () => {
		mockIsLoading = true;
		render(SearchModal, { open: true, onclose: vi.fn() });
		expect(document.querySelector('.search-skeleton')).toBeTruthy();
	});

	it('renders error message when error exists', () => {
		mockError = 'Something went wrong';
		render(SearchModal, { open: true, onclose: vi.fn() });
		expect(screen.getByText('Search is temporarily unavailable.')).toBeTruthy();
	});

	it('renders results when available', () => {
		mockResults = [
			{
				threadId: 't1',
				title: 'Test Chat',
				snippet: 'test snippet here',
				score: 0.8,
				projectId: null,
				updatedAt: '2026-01-01T00:00:00Z'
			}
		];
		mockTotal = 1;
		render(SearchModal, { open: true, onclose: vi.fn() });
		expect(screen.getByText('Test Chat')).toBeTruthy();
		expect(screen.getByText('Showing 1 result')).toBeTruthy();
	});

	it('renders empty state when no results and query present', () => {
		mockQuery = 'no match query';
		render(SearchModal, { open: true, onclose: vi.fn() });
		expect(screen.getByText(/No results for/)).toBeTruthy();
	});

	it('renders search history when no query', () => {
		mockSearchHistory = [
			{ query: 'previous search', timestamp: Date.now() },
			{ query: 'another search', timestamp: Date.now() - 1000 }
		];
		render(SearchModal, { open: true, onclose: vi.fn() });
		expect(screen.getByText('Recent searches')).toBeTruthy();
		expect(screen.getByText('previous search')).toBeTruthy();
		expect(screen.getByText('another search')).toBeTruthy();
	});

	it('renders idle hint when no query and no history', () => {
		render(SearchModal, { open: true, onclose: vi.fn() });
		expect(screen.getByText('Search all conversations')).toBeTruthy();
	});

	it('calls selectNext on ArrowDown', async () => {
		mockResults = [
			{
				threadId: 't1',
				title: 'A',
				snippet: 's',
				score: 0.5,
				projectId: null,
				updatedAt: '2026-01-01T00:00:00Z'
			}
		];
		render(SearchModal, { open: true, onclose: vi.fn() });
		await fireEvent.keyDown(document, { key: 'ArrowDown' });
		expect(mockSelectNext).toHaveBeenCalled();
	});

	it('calls selectPrev on ArrowUp', async () => {
		mockResults = [
			{
				threadId: 't1',
				title: 'A',
				snippet: 's',
				score: 0.5,
				projectId: null,
				updatedAt: '2026-01-01T00:00:00Z'
			}
		];
		render(SearchModal, { open: true, onclose: vi.fn() });
		await fireEvent.keyDown(document, { key: 'ArrowUp' });
		expect(mockSelectPrev).toHaveBeenCalled();
	});

	it('renders keyboard hints in footer', () => {
		render(SearchModal, { open: true, onclose: vi.fn() });
		expect(screen.getByText('navigate')).toBeTruthy();
		expect(screen.getByText('open')).toBeTruthy();
		expect(screen.getByText('close')).toBeTruthy();
	});

	it('renders total count with plural form', () => {
		mockResults = [
			{
				threadId: 't1',
				title: 'A',
				snippet: 's',
				score: 0.5,
				projectId: null,
				updatedAt: '2026-01-01T00:00:00Z'
			},
			{
				threadId: 't2',
				title: 'B',
				snippet: 's',
				score: 0.4,
				projectId: null,
				updatedAt: '2026-01-01T00:00:00Z'
			}
		];
		mockTotal = 2;
		render(SearchModal, { open: true, onclose: vi.fn() });
		expect(screen.getByText('Showing 2 results')).toBeTruthy();
	});

	it('has clear all button in history section', () => {
		mockSearchHistory = [{ query: 'old search', timestamp: Date.now() }];
		render(SearchModal, { open: true, onclose: vi.fn() });
		const clearBtn = screen.getByText('Clear all');
		expect(clearBtn).toBeTruthy();
	});
});
