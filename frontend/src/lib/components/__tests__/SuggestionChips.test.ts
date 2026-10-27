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
import SuggestionChips from '../SuggestionChips.svelte';

afterEach(() => {
	cleanup();
});

describe('SuggestionChips', () => {
	const defaultProps = {
		suggestions: ['What are the benefits?', 'How does it work?'],
		onselect: vi.fn(),
		ondismiss: vi.fn()
	};

	it('renders suggestion buttons from props', () => {
		render(SuggestionChips, defaultProps);
		expect(screen.getByText('What are the benefits?')).toBeTruthy();
		expect(screen.getByText('How does it work?')).toBeTruthy();
	});

	it('renders group with accessible label', () => {
		render(SuggestionChips, defaultProps);
		expect(screen.getByRole('group', { name: 'Suggested follow-up questions' })).toBeTruthy();
	});

	it('calls onselect with suggestion text on click', async () => {
		const onselect = vi.fn();
		render(SuggestionChips, { ...defaultProps, onselect });
		await fireEvent.click(screen.getByText('What are the benefits?'));
		expect(onselect).toHaveBeenCalledWith('What are the benefits?');
	});

	it('calls ondismiss on dismiss button click', async () => {
		const ondismiss = vi.fn();
		render(SuggestionChips, { ...defaultProps, ondismiss });
		await fireEvent.click(screen.getByLabelText('Dismiss suggestions'));
		expect(ondismiss).toHaveBeenCalledOnce();
	});

	it('renders nothing when suggestions is empty', () => {
		const { container } = render(SuggestionChips, {
			...defaultProps,
			suggestions: []
		});
		expect(container.querySelector('.suggestion-chips')).toBeNull();
	});

	it('renders correct number of chip buttons', () => {
		render(SuggestionChips, {
			...defaultProps,
			suggestions: ['Q1?', 'Q2?', 'Q3?']
		});
		const chips = screen.getAllByRole('button').filter((btn) => !btn.getAttribute('aria-label'));
		expect(chips).toHaveLength(3);
	});

	it('renders duplicate suggestions without error', () => {
		render(SuggestionChips, {
			...defaultProps,
			suggestions: ['Same question?', 'Same question?']
		});
		const chips = screen.getAllByText('Same question?');
		expect(chips).toHaveLength(2);
	});

	it('provides aria-live announcement for screen readers', () => {
		render(SuggestionChips, defaultProps);
		const status = screen.getByRole('status');
		expect(status).toBeTruthy();
		expect(status.textContent).toContain('2 follow-up suggestions available');
	});

	it('sets title attribute for truncation accessibility', () => {
		render(SuggestionChips, defaultProps);
		const chip = screen.getByText('What are the benefits?');
		expect(chip.getAttribute('title')).toBe('What are the benefits?');
	});
});
