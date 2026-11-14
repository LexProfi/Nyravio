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
import { render, screen, cleanup, fireEvent } from '@testing-library/svelte';
import SettingsSearch from '../SettingsSearch.svelte';

const ALL_TABS = ['profile', 'chat', 'display', 'accessibility', 'account', 'shortcuts', 'tools'];

afterEach(() => {
	cleanup();
});

describe('SettingsSearch', () => {
	it('renders search input', () => {
		render(SettingsSearch, {
			onNavigate: vi.fn(),
			availableTabs: ALL_TABS
		});
		expect(screen.getByLabelText('Search settings')).toBeTruthy();
	});

	it('shows placeholder with shortcut hint', () => {
		render(SettingsSearch, {
			onNavigate: vi.fn(),
			availableTabs: ALL_TABS
		});
		const input = screen.getByPlaceholderText('Search settings... (Ctrl+/)');
		expect(input).toBeTruthy();
	});

	it('shows search results when query matches', async () => {
		render(SettingsSearch, {
			onNavigate: vi.fn(),
			availableTabs: ALL_TABS
		});
		const input = screen.getByLabelText('Search settings');
		await fireEvent.input(input, { target: { value: 'Theme' } });

		expect(screen.getByText('Display')).toBeTruthy();
	});

	it('shows no-results message for unmatched query', async () => {
		render(SettingsSearch, {
			onNavigate: vi.fn(),
			availableTabs: ALL_TABS
		});
		const input = screen.getByLabelText('Search settings');
		await fireEvent.input(input, { target: { value: 'xyznonexistent' } });

		expect(screen.getByText('Try a different search term, or browse:')).toBeTruthy();
	});

	it('navigates to tab on result click', async () => {
		const onNavigate = vi.fn();
		render(SettingsSearch, {
			onNavigate,
			availableTabs: ALL_TABS
		});
		const input = screen.getByLabelText('Search settings');
		await fireEvent.input(input, { target: { value: 'Verbosity' } });

		const resultItems = document.querySelectorAll('.result-item');
		expect(resultItems.length).toBeGreaterThan(0);
		await fireEvent.click(resultItems[0]);

		expect(onNavigate).toHaveBeenCalledWith('chat');
	});

	it('clears search on Escape key', async () => {
		render(SettingsSearch, {
			onNavigate: vi.fn(),
			availableTabs: ALL_TABS
		});
		const input = screen.getByLabelText('Search settings') as HTMLInputElement;
		await fireEvent.input(input, { target: { value: 'Theme' } });
		expect(input.value).toBe('Theme');

		await fireEvent.keyDown(input, { key: 'Escape' });
		expect(input.value).toBe('');
	});

	it('shows clear button when query is present', async () => {
		render(SettingsSearch, {
			onNavigate: vi.fn(),
			availableTabs: ALL_TABS
		});
		const input = screen.getByLabelText('Search settings');
		await fireEvent.input(input, { target: { value: 'font' } });

		const clearBtn = screen.getByLabelText('Clear search');
		expect(clearBtn).toBeTruthy();
	});

	it('clears search when clear button clicked', async () => {
		render(SettingsSearch, {
			onNavigate: vi.fn(),
			availableTabs: ALL_TABS
		});
		const input = screen.getByLabelText('Search settings') as HTMLInputElement;
		await fireEvent.input(input, { target: { value: 'font' } });

		const clearBtn = screen.getByLabelText('Clear search');
		await fireEvent.click(clearBtn);

		expect(input.value).toBe('');
	});

	it('renders highlighted matches', async () => {
		render(SettingsSearch, {
			onNavigate: vi.fn(),
			availableTabs: ALL_TABS
		});
		const input = screen.getByLabelText('Search settings');
		await fireEvent.input(input, { target: { value: 'Verb' } });

		const marks = document.querySelectorAll('mark.search-highlight');
		expect(marks.length).toBeGreaterThan(0);
	});

	it('has search role on container', () => {
		render(SettingsSearch, {
			onNavigate: vi.fn(),
			availableTabs: ALL_TABS
		});
		expect(screen.getByRole('search')).toBeTruthy();
	});
});
