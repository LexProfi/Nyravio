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

vi.mock('#lib/corpus/api.ts', () => ({
	listCorpora: vi.fn(),
	getCorpus: vi.fn()
}));

const { api } = await import('#lib/api/client.ts');
const { listCorpora, getCorpus } = await import('#lib/corpus/api.ts');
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
		it('keeps an archived detail when the active list finishes last', async () => {
			const list = Promise.withResolvers<{ content: never[] }>();
			const project = { id: 'bay', name: 'Bay', archived: true };
			vi.mocked(api.get).mockReturnValueOnce(list.promise).mockResolvedValueOnce(project);
			const loading = projectStore.loadProjects();
			await projectStore.loadProject('bay');
			list.resolve({ content: [] });
			await loading;
			expect(projectStore.projects).toEqual([project]);
			projectStore.setContext({ type: 'project', projectId: 'bay', projectName: 'Bay' });
			expect(projectStore.activeContext.type).toBe('personal');
		});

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

	describe('loadProjectThreads', () => {
		it('calls GET /api/threads with projectId query param', async () => {
			vi.mocked(api.get).mockResolvedValueOnce({ content: [] });
			await projectStore.loadProjectThreads('proj-42');
			expect(api.get).toHaveBeenCalledWith(
				'/api/threads?projectId=proj-42&page=0&size=50&sort=updatedAt,desc'
			);
		});

		it('encodes special characters in projectId', async () => {
			vi.mocked(api.get).mockResolvedValueOnce({ content: [] });
			await projectStore.loadProjectThreads('proj/special&id');
			expect(api.get).toHaveBeenCalledWith(
				`/api/threads?projectId=${encodeURIComponent('proj/special&id')}&page=0&size=50&sort=updatedAt,desc`
			);
		});

		it('populates projectThreads with response content', async () => {
			const threads = [
				{
					id: 't1',
					projectId: 'proj-1',
					title: 'First thread',
					createdAt: '2026-10-01T00:00:00Z',
					updatedAt: '2026-10-01T00:00:00Z',
					pinned: false,
					archived: false
				}
			];
			vi.mocked(api.get).mockResolvedValueOnce({ content: threads });
			await projectStore.loadProjectThreads('proj-1');
			expect(projectStore.projectThreads).toEqual(threads);
		});

		it('resets projectThreads on clearOnLogout', async () => {
			const threads = [
				{
					id: 't1',
					projectId: 'proj-1',
					title: 'Thread',
					createdAt: '2026-10-01T00:00:00Z',
					updatedAt: '2026-10-01T00:00:00Z',
					pinned: false,
					archived: false
				}
			];
			vi.mocked(api.get).mockResolvedValueOnce({ content: threads });
			await projectStore.loadProjectThreads('proj-1');
			expect(projectStore.projectThreads).toHaveLength(1);

			projectStore.clearOnLogout();
			expect(projectStore.projectThreads).toEqual([]);
			expect(projectStore.isLoadingProjectThreads).toBe(false);
		});
	});

	describe('loadProjectCorpora', () => {
		it('loads project collections via listCorpora', async () => {
			const corpora = [
				{
					id: 'c1',
					ownerId: 'u1',
					projectId: 'proj-1',
					name: 'KB One',
					description: '',
					scope: 'PROJECT_PRIVATE' as const,
					enabled: true,
					createdAt: '2026-10-01T00:00:00Z',
					updatedAt: '2026-10-01T00:00:00Z',
					fileCount: 3,
					totalSizeBytes: 1024,
					chunkCount: 10
				},
				{
					id: 'c2',
					ownerId: 'u1',
					projectId: 'proj-1',
					name: 'KB Two',
					description: '',
					scope: 'PROJECT_PRIVATE' as const,
					enabled: true,
					createdAt: '2026-10-02T00:00:00Z',
					updatedAt: '2026-10-02T00:00:00Z',
					fileCount: 0,
					totalSizeBytes: 0,
					chunkCount: 0
				}
			];
			vi.mocked(listCorpora).mockResolvedValueOnce({
				content: corpora,
				totalElements: 2,
				totalPages: 1,
				number: 0,
				size: 20
			});

			await projectStore.loadProjectCorpora('proj-1');

			expect(listCorpora).toHaveBeenCalledWith({
				scope: 'PROJECT_PRIVATE',
				projectId: 'proj-1',
				page: 0,
				size: 20
			});
			expect(projectStore.projectCorpora).toHaveLength(2);
			expect(projectStore.projectCorporaTotalElements).toBe(2);
			expect(projectStore.isLoadingProjectCorpora).toBe(false);
		});

		it('handles error gracefully', async () => {
			vi.mocked(listCorpora).mockRejectedValueOnce(new Error('Network error'));

			await projectStore.loadProjectCorpora('proj-1');

			expect(projectStore.projectCorpora).toEqual([]);
			expect(projectStore.projectCorporaTotalElements).toBe(0);
			expect(projectStore.isLoadingProjectCorpora).toBe(false);
		});

		it('resets on clearOnLogout', async () => {
			vi.mocked(listCorpora).mockResolvedValueOnce({
				content: [
					{
						id: 'c1',
						ownerId: 'u1',
						projectId: 'proj-1',
						name: 'KB',
						description: '',
						scope: 'PROJECT_PRIVATE' as const,
						enabled: true,
						createdAt: '2026-10-01T00:00:00Z',
						updatedAt: '2026-10-01T00:00:00Z',
						fileCount: 0,
						totalSizeBytes: 0,
						chunkCount: 0
					}
				],
				totalElements: 1,
				totalPages: 1,
				number: 0,
				size: 20
			});
			await projectStore.loadProjectCorpora('proj-1');
			expect(projectStore.projectCorpora).toHaveLength(1);

			projectStore.clearOnLogout();
			expect(projectStore.projectCorpora).toEqual([]);
			expect(projectStore.projectCorporaTotalElements).toBe(0);
		});
	});

	describe('loadBoundCorpora', () => {
		it('loads authorized binding summaries without per-source requests', async () => {
			vi.mocked(api.get).mockResolvedValueOnce([
				{ corpusId: 'c1', name: 'One', scope: 'USER_PRIVATE', owned: false, projectUse: true },
				{ corpusId: 'c2', name: 'Two', scope: 'TENANT_SHARED' }
			]);
			await projectStore.loadBoundCorpora('proj-1');

			expect(api.get).toHaveBeenCalledWith('/api/projects/proj-1/corpus-bindings');
			expect(getCorpus).not.toHaveBeenCalled();
			expect(projectStore.boundCorpora.map((c) => c.id)).toEqual(['c1', 'c2']);
			expect(projectStore.boundCorpora).toHaveLength(2);
			expect(projectStore.isLoadingBoundCorpora).toBe(false);
		});

		it('handles inaccessible corpus gracefully', async () => {
			vi.mocked(api.get).mockRejectedValueOnce(new Error('Forbidden'));
			await projectStore.loadBoundCorpora('proj-1');

			expect(projectStore.boundCorpora).toEqual([]);
			expect(projectStore.isLoadingBoundCorpora).toBe(false);
		});
	});

	describe('unbindCorpus', () => {
		it('calls DELETE and refreshes bound corpora', async () => {
			vi.mocked(api.delete).mockResolvedValueOnce(undefined);
			vi.mocked(api.get).mockResolvedValueOnce([]);

			const result = await projectStore.unbindCorpus('proj-1', 'c1');

			expect(api.delete).toHaveBeenCalledWith('/api/projects/proj-1/corpus-bindings/c1');
			expect(result).toBe(true);
		});
	});

	describe('boundCorpora clearOnLogout', () => {
		it('resets bound corpora state', async () => {
			vi.mocked(api.get).mockResolvedValueOnce([
				{ corpusId: 'c1', name: 'One', scope: 'USER_PRIVATE' }
			]);
			await projectStore.loadBoundCorpora('proj-1');
			expect(projectStore.boundCorpora).toHaveLength(1);

			projectStore.clearOnLogout();
			expect(projectStore.boundCorpora).toEqual([]);
			expect(projectStore.isLoadingBoundCorpora).toBe(false);
		});
	});
});
