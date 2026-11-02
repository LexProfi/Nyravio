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
import type { KnowledgeSource } from '#lib/corpus/types.ts';

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: {
		get active() {
			return true;
		}
	}
}));

import KnowledgeSourcesBar from '../KnowledgeSourcesBar.svelte';

afterEach(() => {
	cleanup();
});

const sources: KnowledgeSource[] = [
	{ id: 'c1', name: 'Company KB', scope: 'TENANT_SHARED', enabled: true },
	{ id: 'c2', name: 'My Notes', scope: 'USER_PRIVATE', enabled: true },
	{ id: 'c3', name: 'Project Docs', scope: 'PROJECT_PRIVATE', enabled: true }
];

describe('KnowledgeSourcesBar', () => {
	it('renders nothing when sources empty and not loading', () => {
		const { container } = render(KnowledgeSourcesBar, { sources: [] });
		expect(container.querySelector('.knowledge-bar')).toBeNull();
	});

	it('shows loading text when loading is true', () => {
		render(KnowledgeSourcesBar, { sources: [], loading: true });
		expect(screen.getByText('Loading sources…')).toBeTruthy();
	});

	it('shows singular count label for one source', () => {
		render(KnowledgeSourcesBar, { sources: [sources[0]] });
		expect(screen.getByText('1 knowledge source')).toBeTruthy();
	});

	it('shows plural count label for multiple sources', () => {
		render(KnowledgeSourcesBar, { sources });
		expect(screen.getByText('3 knowledge sources')).toBeTruthy();
	});

	it('starts collapsed — source list not visible', () => {
		const { container } = render(KnowledgeSourcesBar, { sources });
		expect(container.querySelector('#knowledge-sources-list')).toBeNull();
	});

	it('expands on toggle click and shows source names', async () => {
		render(KnowledgeSourcesBar, { sources });
		const toggle = screen.getByRole('button');
		await fireEvent.click(toggle);
		expect(screen.getByText('Company KB')).toBeTruthy();
		expect(screen.getByText('My Notes')).toBeTruthy();
		expect(screen.getByText('Project Docs')).toBeTruthy();
	});

	it('each source chip links to /collections/{id}', async () => {
		render(KnowledgeSourcesBar, { sources });
		await fireEvent.click(screen.getByRole('button'));
		const links = screen.getAllByRole('link');
		expect(links).toHaveLength(3);
		expect(links[0].getAttribute('href')).toBe('/collections/c1');
		expect(links[1].getAttribute('href')).toBe('/collections/c2');
		expect(links[2].getAttribute('href')).toBe('/collections/c3');
	});

	it('each source chip shows scope label', async () => {
		render(KnowledgeSourcesBar, { sources });
		await fireEvent.click(screen.getByRole('button'));
		expect(screen.getByText('Shared')).toBeTruthy();
		expect(screen.getByText('Personal')).toBeTruthy();
		expect(screen.getByText('Project')).toBeTruthy();
	});

	it('scope dots have correct CSS classes', async () => {
		const { container } = render(KnowledgeSourcesBar, { sources });
		await fireEvent.click(screen.getByRole('button'));
		const dots = container.querySelectorAll('.scope-dot');
		expect(dots).toHaveLength(3);
		expect(dots[0].classList.contains('scope-shared')).toBe(true);
		expect(dots[1].classList.contains('scope-personal')).toBe(true);
		expect(dots[2].classList.contains('scope-project')).toBe(true);
	});

	it('collapses again on second toggle click', async () => {
		const { container } = render(KnowledgeSourcesBar, { sources });
		const toggle = screen.getByRole('button');
		await fireEvent.click(toggle);
		expect(container.querySelector('#knowledge-sources-list')).toBeTruthy();
		await fireEvent.click(toggle);
		expect(container.querySelector('#knowledge-sources-list')).toBeNull();
	});

	it('hides source list when loading even with sources present', () => {
		const { container } = render(KnowledgeSourcesBar, { sources, loading: true });
		expect(screen.getByText('Loading sources…')).toBeTruthy();
		expect(container.querySelector('#knowledge-sources-list')).toBeNull();
	});

	it('toggle button has correct aria-expanded state', async () => {
		render(KnowledgeSourcesBar, { sources });
		const toggle = screen.getByRole('button');
		expect(toggle.getAttribute('aria-expanded')).toBe('false');
		await fireEvent.click(toggle);
		expect(toggle.getAttribute('aria-expanded')).toBe('true');
	});
});
