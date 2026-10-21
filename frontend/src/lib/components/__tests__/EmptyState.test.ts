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
import EmptyState from '../EmptyState.svelte';

afterEach(() => {
	cleanup();
});

describe('EmptyState', () => {
	it('renders heading text', () => {
		render(EmptyState, { heading: 'No items found' });
		expect(screen.getByText('No items found')).toBeTruthy();
	});

	it('renders description when provided', () => {
		render(EmptyState, { heading: 'No items', description: 'Try adding something' });
		expect(screen.getByText('Try adding something')).toBeTruthy();
	});

	it('does not render description when omitted', () => {
		const { container } = render(EmptyState, { heading: 'No items' });
		expect(container.querySelector('.empty-state-description')).toBeNull();
	});

	it('renders action button when actionLabel and onaction provided', () => {
		render(EmptyState, { heading: 'No items', actionLabel: 'Create', onaction: vi.fn() });
		expect(screen.getByText('Create')).toBeTruthy();
	});

	it('does not render action button when actionLabel omitted', () => {
		const { container } = render(EmptyState, { heading: 'No items' });
		expect(container.querySelector('.empty-state-action')).toBeNull();
	});

	it('calls onaction when button clicked', async () => {
		const onaction = vi.fn();
		render(EmptyState, { heading: 'No items', actionLabel: 'Create', onaction });
		await fireEvent.click(screen.getByText('Create'));
		expect(onaction).toHaveBeenCalledOnce();
	});

	it('has role="status" on container', () => {
		render(EmptyState, { heading: 'No items' });
		expect(screen.getByRole('status')).toBeTruthy();
	});

	it('does not render icon area when icon snippet not provided', () => {
		const { container } = render(EmptyState, { heading: 'No items' });
		expect(container.querySelector('.empty-state-icon')).toBeNull();
	});
});
