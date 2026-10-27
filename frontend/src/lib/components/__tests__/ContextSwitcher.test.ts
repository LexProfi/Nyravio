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
import { describe, it, expect, vi, afterEach, beforeEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import ContextSwitcher from '../ContextSwitcher.svelte';

let mockProjects: { id: string; name: string }[] = [];
let mockActiveContext: { type: string; projectId?: string; projectName?: string } = {
	type: 'personal'
};

vi.mock('#lib/projects/store.svelte.ts', () => ({
	projectStore: {
		get projects() {
			return mockProjects;
		},
		get activeContext() {
			return mockActiveContext;
		},
		setContext: vi.fn()
	}
}));

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: {
		get active() {
			return true;
		}
	}
}));

afterEach(() => {
	cleanup();
});

const sampleProjects = [
	{
		id: 'p1',
		name: 'Project Alpha',
		archived: false,
		ownerId: 'u1',
		description: null,
		settings: null,
		systemPrompt: null,
		memberCount: 2,
		createdAt: '2026-01-01T00:00:00Z',
		updatedAt: '2026-01-02T00:00:00Z'
	},
	{
		id: 'p2',
		name: 'Project Beta',
		archived: false,
		ownerId: 'u1',
		description: null,
		settings: null,
		systemPrompt: null,
		memberCount: 1,
		createdAt: '2026-01-01T00:00:00Z',
		updatedAt: '2026-01-02T00:00:00Z'
	}
];

const baseProps = {
	onnewproject: vi.fn()
};

describe('ContextSwitcher', () => {
	beforeEach(() => {
		mockProjects = [];
		mockActiveContext = { type: 'personal' };
		baseProps.onnewproject = vi.fn();
	});

	it('renders trigger button with "Nyravio" label when in personal context', () => {
		render(ContextSwitcher, baseProps);
		expect(screen.getByText('Nyravio')).toBeTruthy();
	});

	it('renders trigger button with project name when in project context', () => {
		mockActiveContext = { type: 'project', projectId: 'p1', projectName: 'Project Alpha' };
		render(ContextSwitcher, baseProps);
		expect(screen.getByText('Project Alpha')).toBeTruthy();
	});

	it('opens dropdown on click, shows "Personal" option', async () => {
		render(ContextSwitcher, baseProps);
		await fireEvent.click(screen.getByText('Nyravio'));
		expect(screen.getByText('Personal')).toBeTruthy();
	});

	it('shows project items in dropdown when projects exist', async () => {
		mockProjects = sampleProjects;
		render(ContextSwitcher, baseProps);
		await fireEvent.click(screen.getByText('Nyravio'));
		expect(screen.getByText('Project Alpha')).toBeTruthy();
		expect(screen.getByText('Project Beta')).toBeTruthy();
	});

	it('shows "New project" action in dropdown', async () => {
		render(ContextSwitcher, baseProps);
		await fireEvent.click(screen.getByText('Nyravio'));
		expect(screen.getByText('New project')).toBeTruthy();
	});

	it('has aria-haspopup="listbox" on trigger', () => {
		render(ContextSwitcher, baseProps);
		const trigger = screen.getByText('Nyravio').closest('button');
		expect(trigger?.getAttribute('aria-haspopup')).toBe('listbox');
	});

	it('has aria-expanded="true" when open, "false" when closed', async () => {
		render(ContextSwitcher, baseProps);
		const trigger = screen.getByText('Nyravio').closest('button')!;
		expect(trigger.getAttribute('aria-expanded')).toBe('false');
		await fireEvent.click(trigger);
		expect(trigger.getAttribute('aria-expanded')).toBe('true');
	});

	it('calls onnewproject when "New project" clicked', async () => {
		render(ContextSwitcher, baseProps);
		await fireEvent.click(screen.getByText('Nyravio'));
		await fireEvent.click(screen.getByText('New project'));
		expect(baseProps.onnewproject).toHaveBeenCalledOnce();
	});

	it('closes dropdown on Escape key', async () => {
		const { container } = render(ContextSwitcher, baseProps);
		await fireEvent.click(screen.getByText('Nyravio'));
		expect(screen.getByText('Personal')).toBeTruthy();
		const listbox = container.querySelector('[role="listbox"]')!;
		await fireEvent.keyDown(listbox, { key: 'Escape' });
		expect(screen.queryByText('Personal')).toBeNull();
	});
});
