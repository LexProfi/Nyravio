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

vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: {
		get user() {
			return { id: 'user-1', displayName: 'Test', role: 'SYSTEM_ADMIN' };
		}
	}
}));

import ProjectHeader from '../ProjectHeader.svelte';

afterEach(() => {
	cleanup();
});

const baseProject = {
	id: 'p1',
	ownerId: 'user-1',
	name: 'Test Project',
	description: 'A test project',
	archived: false,
	settings: null,
	systemPrompt: null,
	memberCount: 3,
	createdAt: '2026-01-01T00:00:00Z',
	updatedAt: '2026-01-02T00:00:00Z'
};

describe('ProjectHeader', () => {
	it('renders project name as heading', () => {
		render(ProjectHeader, { project: baseProject, onback: vi.fn() });
		expect(screen.getByRole('heading', { name: 'Test Project' })).toBeTruthy();
	});

	it('renders breadcrumb with "Projects" link', () => {
		render(ProjectHeader, { project: baseProject, onback: vi.fn() });
		expect(screen.getByText('Projects')).toBeTruthy();
	});

	it('calls onback when "Projects" breadcrumb clicked', async () => {
		const onback = vi.fn();
		render(ProjectHeader, { project: baseProject, onback });
		await fireEvent.click(screen.getByText('Projects'));
		expect(onback).toHaveBeenCalledOnce();
	});

	it('shows "Owner" badge when user is owner', () => {
		render(ProjectHeader, { project: baseProject, onback: vi.fn() });
		expect(screen.getByText('Owner')).toBeTruthy();
	});

	it('does not show "Owner" badge when user is not owner', () => {
		const project = { ...baseProject, ownerId: 'other-user' };
		render(ProjectHeader, { project, onback: vi.fn() });
		expect(screen.queryByText('Owner')).toBeNull();
	});

	it('shows "Archived" badge when project.archived is true', () => {
		const project = { ...baseProject, archived: true };
		render(ProjectHeader, { project, onback: vi.fn() });
		expect(screen.getByText('Archived')).toBeTruthy();
	});

	it('does not show "Archived" badge when project is not archived', () => {
		render(ProjectHeader, { project: baseProject, onback: vi.fn() });
		expect(screen.queryByText('Archived')).toBeNull();
	});

	it('renders description when project has one', () => {
		render(ProjectHeader, { project: baseProject, onback: vi.fn() });
		expect(screen.getByText('A test project')).toBeTruthy();
	});

	it('does not render description when null', () => {
		const project = { ...baseProject, description: null };
		const { container } = render(ProjectHeader, { project, onback: vi.fn() });
		expect(container.querySelector('.project-description')).toBeNull();
	});

	it('shows member count text (plural)', () => {
		render(ProjectHeader, { project: baseProject, onback: vi.fn() });
		expect(screen.getByText('3 members')).toBeTruthy();
	});

	it('shows member count text (singular)', () => {
		const project = { ...baseProject, memberCount: 1 };
		render(ProjectHeader, { project, onback: vi.fn() });
		expect(screen.getByText('1 member')).toBeTruthy();
	});

	it('has navigation aria-label on breadcrumb nav', () => {
		const { container } = render(ProjectHeader, { project: baseProject, onback: vi.fn() });
		const nav = container.querySelector('nav[aria-label="Navigation"]');
		expect(nav).toBeTruthy();
	});
});
