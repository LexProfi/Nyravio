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

import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/svelte';
import ChatSearchBar from '../ChatSearchBar.svelte';

describe('ChatSearchBar', () => {
	const defaultProps = {
		open: true,
		query: '',
		currentIndex: -1,
		totalMatches: 0,
		onquery: vi.fn(),
		onclose: vi.fn(),
		onnext: vi.fn(),
		onprev: vi.fn()
	};

	beforeEach(() => {
		vi.clearAllMocks();
	});

	it('does not render when closed', () => {
		const { container } = render(ChatSearchBar, { ...defaultProps, open: false });
		expect(container.querySelector('[role="search"]')).toBeNull();
	});

	it('renders search bar when open', () => {
		const { container } = render(ChatSearchBar, defaultProps);
		expect(container.querySelector('[role="search"]')).toBeTruthy();
		expect(screen.getByLabelText('Search text')).toBeTruthy();
	});

	it('shows placeholder text', () => {
		render(ChatSearchBar, defaultProps);
		expect(screen.getByPlaceholderText('Find in conversation…')).toBeTruthy();
	});

	it('calls onquery when typing', async () => {
		render(ChatSearchBar, defaultProps);
		const input = screen.getByLabelText('Search text');
		await fireEvent.input(input, { target: { value: 'test' } });
		expect(defaultProps.onquery).toHaveBeenCalledWith('test');
	});

	it('calls onclose on Escape', async () => {
		render(ChatSearchBar, defaultProps);
		const input = screen.getByLabelText('Search text');
		await fireEvent.keyDown(input, { key: 'Escape' });
		expect(defaultProps.onclose).toHaveBeenCalled();
	});

	it('calls onnext on Enter', async () => {
		render(ChatSearchBar, { ...defaultProps, totalMatches: 5, currentIndex: 0 });
		const input = screen.getByLabelText('Search text');
		await fireEvent.keyDown(input, { key: 'Enter' });
		expect(defaultProps.onnext).toHaveBeenCalled();
	});

	it('calls onprev on Shift+Enter', async () => {
		render(ChatSearchBar, { ...defaultProps, totalMatches: 5, currentIndex: 0 });
		const input = screen.getByLabelText('Search text');
		await fireEvent.keyDown(input, { key: 'Enter', shiftKey: true });
		expect(defaultProps.onprev).toHaveBeenCalled();
	});

	it('displays match counter with results', () => {
		render(ChatSearchBar, { ...defaultProps, totalMatches: 17, currentIndex: 2, query: 'test' });
		expect(screen.getByText('3 / 17')).toBeTruthy();
	});

	it('displays "0 results" when query present but no matches', () => {
		render(ChatSearchBar, { ...defaultProps, totalMatches: 0, query: 'no' });
		expect(screen.getByText('0 results')).toBeTruthy();
	});

	it('does not display counter for short query', () => {
		render(ChatSearchBar, { ...defaultProps, totalMatches: 0, query: 'x' });
		expect(screen.queryByText('0 results')).toBeNull();
	});

	it('disables nav buttons when no matches', () => {
		render(ChatSearchBar, defaultProps);
		const prev = screen.getByLabelText('Previous match') as HTMLButtonElement;
		const next = screen.getByLabelText('Next match') as HTMLButtonElement;
		expect(prev.disabled).toBe(true);
		expect(next.disabled).toBe(true);
	});

	it('enables nav buttons when matches exist', () => {
		render(ChatSearchBar, { ...defaultProps, totalMatches: 3, currentIndex: 0 });
		const prev = screen.getByLabelText('Previous match') as HTMLButtonElement;
		const next = screen.getByLabelText('Next match') as HTMLButtonElement;
		expect(prev.disabled).toBe(false);
		expect(next.disabled).toBe(false);
	});

	it('calls onclose when close button clicked', async () => {
		render(ChatSearchBar, defaultProps);
		await fireEvent.click(screen.getByLabelText('Close search'));
		expect(defaultProps.onclose).toHaveBeenCalled();
	});

	it('calls onnext when next button clicked', async () => {
		render(ChatSearchBar, { ...defaultProps, totalMatches: 3, currentIndex: 0 });
		await fireEvent.click(screen.getByLabelText('Next match'));
		expect(defaultProps.onnext).toHaveBeenCalled();
	});

	it('calls onprev when prev button clicked', async () => {
		render(ChatSearchBar, { ...defaultProps, totalMatches: 3, currentIndex: 0 });
		await fireEvent.click(screen.getByLabelText('Previous match'));
		expect(defaultProps.onprev).toHaveBeenCalled();
	});

	it('always renders aria-live counter element when open', () => {
		const { container } = render(ChatSearchBar, { ...defaultProps, query: '', totalMatches: 0 });
		expect(container.querySelector('[aria-live="polite"]')).not.toBeNull();
	});

	it('has accessible search role and label', () => {
		const { container } = render(ChatSearchBar, defaultProps);
		const searchEl = container.querySelector('[role="search"]');
		expect(searchEl).toBeTruthy();
		expect(searchEl?.getAttribute('aria-label')).toBe('Find in conversation');
	});
});
