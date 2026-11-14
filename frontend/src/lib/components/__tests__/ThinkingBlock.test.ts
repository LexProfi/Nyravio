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
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/svelte';
import ThinkingBlock from '../ThinkingBlock.svelte';

const mockPrefs = vi.hoisted(() => ({
	thinkingBlockDefault: null as string | null
}));

vi.mock('#lib/stores/preferences.svelte.ts', () => ({
	preferencesStore: {
		get preferences() {
			return mockPrefs;
		}
	}
}));

beforeEach(() => {
	mockPrefs.thinkingBlockDefault = null;
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

describe('ThinkingBlock', () => {
	it('renders the Thinking label', () => {
		render(ThinkingBlock, { content: 'some thought', isStreaming: false });
		expect(screen.getByText('Thinking')).toBeTruthy();
	});

	it('shows token count estimate', () => {
		const content = 'a'.repeat(100);
		render(ThinkingBlock, { content, isStreaming: false });
		expect(screen.getByText('25 tokens')).toBeTruthy();
	});

	it('is collapsed by default (no content visible)', () => {
		render(ThinkingBlock, { content: 'hidden thought', isStreaming: false });
		expect(screen.queryByText('hidden thought')).toBeNull();
	});

	it('expands on toggle click to show content', async () => {
		render(ThinkingBlock, { content: 'revealed thought', isStreaming: false });
		const toggleBtn = screen.getByLabelText('Expand thinking');
		await fireEvent.click(toggleBtn);
		expect(screen.getByText('revealed thought')).toBeTruthy();
	});

	it('collapses again on second toggle click', async () => {
		render(ThinkingBlock, { content: 'toggle me', isStreaming: false });
		const expandBtn = screen.getByLabelText('Expand thinking');
		await fireEvent.click(expandBtn);
		expect(screen.getByText('toggle me')).toBeTruthy();
		const collapseBtn = screen.getByLabelText('Collapse thinking');
		await fireEvent.click(collapseBtn);
		expect(screen.queryByText('toggle me')).toBeNull();
	});

	it('copies thinking content when copy button is clicked', async () => {
		render(ThinkingBlock, { content: 'copy this', isStreaming: false });
		await fireEvent.click(screen.getByLabelText('Expand thinking'));
		const copyBtn = screen.getByLabelText('Copy thinking content');
		await fireEvent.click(copyBtn);
		expect(navigator.clipboard.writeText).toHaveBeenCalledWith('copy this');
	});

	it('expands by default when ALWAYS_EXPANDED preference is set', () => {
		mockPrefs.thinkingBlockDefault = 'ALWAYS_EXPANDED';
		render(ThinkingBlock, { content: 'visible thought', isStreaming: false });
		expect(screen.getByText('visible thought')).toBeTruthy();
	});

	it('stays collapsed when ALWAYS_COLLAPSED preference is set', () => {
		mockPrefs.thinkingBlockDefault = 'ALWAYS_COLLAPSED';
		render(ThinkingBlock, { content: 'hidden thought', isStreaming: false });
		expect(screen.queryByText('hidden thought')).toBeNull();
	});

	it('manual toggle overrides ALWAYS_COLLAPSED preference', async () => {
		mockPrefs.thinkingBlockDefault = 'ALWAYS_COLLAPSED';
		render(ThinkingBlock, { content: 'override collapsed', isStreaming: false });
		expect(screen.queryByText('override collapsed')).toBeNull();
		await fireEvent.click(screen.getByLabelText('Expand thinking'));
		expect(screen.getByText('override collapsed')).toBeTruthy();
	});

	it('manual toggle overrides ALWAYS_EXPANDED preference', async () => {
		mockPrefs.thinkingBlockDefault = 'ALWAYS_EXPANDED';
		render(ThinkingBlock, { content: 'override expanded', isStreaming: false });
		expect(screen.getByText('override expanded')).toBeTruthy();
		await fireEvent.click(screen.getByLabelText('Collapse thinking'));
		expect(screen.queryByText('override expanded')).toBeNull();
	});
});
