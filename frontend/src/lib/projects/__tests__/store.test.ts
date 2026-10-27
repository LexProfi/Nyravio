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

vi.mock('#lib/api/client.ts', () => ({
	api: {
		get: vi.fn(),
		post: vi.fn(),
		patch: vi.fn(),
		delete: vi.fn()
	}
}));

const { api } = await import('#lib/api/client.ts');
const { projectStore } = await import('../store.svelte.ts');

describe('projectStore', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		projectStore.clearOnLogout();
		localStorage.clear();
	});

	describe('clearOnLogout', () => {
		it('resets projects to empty array', () => {
			projectStore.clearOnLogout();
			expect(projectStore.projects).toEqual([]);
		});

		it('resets activeContext to personal', () => {
			projectStore.setContext({ type: 'project', projectId: 'p1', projectName: 'Test' });
			projectStore.clearOnLogout();
			expect(projectStore.activeContext).toEqual({ type: 'personal' });
		});
	});

	describe('loadProjects', () => {
		it('calls api.get with correct URL', async () => {
			vi.mocked(api.get).mockResolvedValueOnce({ content: [] });
			await projectStore.loadProjects();
			expect(api.get).toHaveBeenCalledWith('/api/projects?page=0&size=50&sort=updatedAt,desc');
		});
	});

	describe('createProject', () => {
		it('calls api.post with correct payload', async () => {
			const payload = { name: 'New Project', description: 'A test project' };
			const created = {
				id: 'p1',
				ownerId: 'u1',
				name: 'New Project',
				description: 'A test project',
				archived: false,
				settings: null,
				systemPrompt: null,
				memberCount: 1,
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T00:00:00Z'
			};
			vi.mocked(api.post).mockResolvedValueOnce(created);

			await projectStore.createProject(payload);
			expect(api.post).toHaveBeenCalledWith('/api/projects', payload);
		});
	});

	describe('setContext', () => {
		it('stores the context and exposes it via getter', () => {
			const ctx = { type: 'project' as const, projectId: 'p1', projectName: 'Test' };
			projectStore.setContext(ctx);
			expect(projectStore.activeContext).toEqual(ctx);
		});
	});

	describe('getMembers', () => {
		it('returns empty array for unknown projectId', () => {
			expect(projectStore.getMembers('unknown-id')).toEqual([]);
		});
	});

	describe('getProjectName', () => {
		it('returns null when no projects loaded', () => {
			expect(projectStore.getProjectName('any-id')).toBeNull();
		});
	});
});
