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
import BranchNavigation from '../BranchNavigation.svelte';

afterEach(() => {
	cleanup();
});

describe('BranchNavigation', () => {
	it('renders nothing when totalCount is 1', () => {
		render(BranchNavigation, {
			currentIndex: 0,
			totalCount: 1,
			onprevious: vi.fn(),
			onnext: vi.fn()
		});
		expect(screen.queryByRole('navigation')).toBeNull();
	});

	it('renders nothing when totalCount is 0', () => {
		render(BranchNavigation, {
			currentIndex: 0,
			totalCount: 0,
			onprevious: vi.fn(),
			onnext: vi.fn()
		});
		expect(screen.queryByRole('navigation')).toBeNull();
	});

	it('renders navigation when totalCount > 1', () => {
		render(BranchNavigation, {
			currentIndex: 0,
			totalCount: 3,
			onprevious: vi.fn(),
			onnext: vi.fn()
		});
		expect(screen.getByRole('navigation')).toBeTruthy();
	});

	it('shows correct counter text', () => {
		render(BranchNavigation, {
			currentIndex: 1,
			totalCount: 3,
			onprevious: vi.fn(),
			onnext: vi.fn()
		});
		expect(screen.getByText('2 / 3')).toBeTruthy();
	});

	it('disables previous button at first index', () => {
		render(BranchNavigation, {
			currentIndex: 0,
			totalCount: 3,
			onprevious: vi.fn(),
			onnext: vi.fn()
		});
		const prevBtn = screen.getByLabelText('Previous response');
		expect(prevBtn).toBeTruthy();
		expect((prevBtn as HTMLButtonElement).disabled).toBe(true);
	});

	it('disables next button at last index', () => {
		render(BranchNavigation, {
			currentIndex: 2,
			totalCount: 3,
			onprevious: vi.fn(),
			onnext: vi.fn()
		});
		const nextBtn = screen.getByLabelText('Next response');
		expect(nextBtn).toBeTruthy();
		expect((nextBtn as HTMLButtonElement).disabled).toBe(true);
	});

	it('enables both buttons at middle index', () => {
		render(BranchNavigation, {
			currentIndex: 1,
			totalCount: 3,
			onprevious: vi.fn(),
			onnext: vi.fn()
		});
		expect((screen.getByLabelText('Previous response') as HTMLButtonElement).disabled).toBe(false);
		expect((screen.getByLabelText('Next response') as HTMLButtonElement).disabled).toBe(false);
	});

	it('calls onprevious when previous button clicked', async () => {
		const onprevious = vi.fn();
		render(BranchNavigation, {
			currentIndex: 1,
			totalCount: 3,
			onprevious,
			onnext: vi.fn()
		});
		await fireEvent.click(screen.getByLabelText('Previous response'));
		expect(onprevious).toHaveBeenCalledOnce();
	});

	it('calls onnext when next button clicked', async () => {
		const onnext = vi.fn();
		render(BranchNavigation, {
			currentIndex: 1,
			totalCount: 3,
			onprevious: vi.fn(),
			onnext
		});
		await fireEvent.click(screen.getByLabelText('Next response'));
		expect(onnext).toHaveBeenCalledOnce();
	});

	it('has appropriate aria-label on navigation', () => {
		render(BranchNavigation, {
			currentIndex: 0,
			totalCount: 2,
			onprevious: vi.fn(),
			onnext: vi.fn()
		});
		const nav = screen.getByRole('navigation');
		expect(nav.getAttribute('aria-label')).toBe('Alternative responses');
	});
});
