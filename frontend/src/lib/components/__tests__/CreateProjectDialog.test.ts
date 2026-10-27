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
import CreateProjectDialog from '../CreateProjectDialog.svelte';

vi.mock('#lib/projects/store.svelte.ts', () => ({
	projectStore: {
		get isCreating() {
			return false;
		},
		createProject: vi.fn().mockResolvedValue({
			id: 'new-p1',
			name: 'Test',
			ownerId: 'u1',
			description: null,
			archived: false,
			settings: null,
			systemPrompt: null,
			memberCount: 1,
			createdAt: '2026-01-01T00:00:00Z',
			updatedAt: '2026-01-01T00:00:00Z'
		})
	}
}));

afterEach(() => {
	cleanup();
});

const baseProps = {
	open: true,
	onclose: vi.fn(),
	oncreated: vi.fn()
};

describe('CreateProjectDialog', () => {
	it('renders nothing when closed', () => {
		const { container } = render(CreateProjectDialog, { ...baseProps, open: false });
		expect(container.querySelector('[role="dialog"]')).toBeNull();
	});

	it('renders dialog with title "New project" when open', () => {
		render(CreateProjectDialog, baseProps);
		expect(screen.getByText('New project')).toBeTruthy();
	});

	it('has role="dialog" and aria-modal="true"', () => {
		const { container } = render(CreateProjectDialog, baseProps);
		const dialog = container.querySelector('[role="dialog"]');
		expect(dialog).toBeTruthy();
		expect(dialog?.getAttribute('aria-modal')).toBe('true');
	});

	it('shows Name input and Description textarea', () => {
		render(CreateProjectDialog, baseProps);
		expect(screen.getByText('Name')).toBeTruthy();
		expect(screen.getByText('Description')).toBeTruthy();
	});

	it('shows Cancel and Create buttons', () => {
		render(CreateProjectDialog, baseProps);
		expect(screen.getByText('Cancel')).toBeTruthy();
		expect(screen.getByText('Create')).toBeTruthy();
	});

	it('calls onclose when Cancel clicked', async () => {
		const onclose = vi.fn();
		render(CreateProjectDialog, { ...baseProps, onclose });
		await fireEvent.click(screen.getByText('Cancel'));
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('calls onclose on Escape key', async () => {
		const onclose = vi.fn();
		render(CreateProjectDialog, { ...baseProps, onclose });
		await fireEvent.keyDown(document, { key: 'Escape' });
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('Create button exists in the dialog', () => {
		const { container } = render(CreateProjectDialog, baseProps);
		const dialog = container.querySelector('[role="dialog"]');
		const createBtn = Array.from(dialog?.querySelectorAll('button') ?? []).find(
			(btn) => btn.textContent?.trim() === 'Create'
		);
		expect(createBtn).toBeTruthy();
	});
});
