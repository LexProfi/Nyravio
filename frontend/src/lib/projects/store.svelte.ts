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

import { SvelteMap } from 'svelte/reactivity';
import { api } from '#lib/api/client.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { HttpError, type PageResponse } from '#lib/api/types.ts';
import type { ThreadSummary } from '#lib/chat/types.ts';
import type { Corpus } from '#lib/corpus/types.ts';
import { listCorpora } from '#lib/corpus/api.ts';
import type {
	ProjectSummary,
	ProjectMember,
	CreateProjectPayload,
	UpdateProjectPayload,
	WorkspaceContext,
	CorpusBinding
} from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const CONTEXT_STORAGE_KEY = 'nyravio:workspace-context';

let projects: ProjectSummary[] = $state([]);
let isLoadingProjects: boolean = $state(false);
let isCreating: boolean = $state(false);
let isLoadingMembers: boolean = $state(false);
let projectThreads: ThreadSummary[] = $state([]);
let isLoadingProjectThreads: boolean = $state(false);
let projectThreadsId: string | null = $state(null);
let activeContext: WorkspaceContext = $state(loadContextFromStorage());
let projectCorpora: Corpus[] = $state([]);
let isLoadingProjectCorpora: boolean = $state(false);
let projectCorporaTotalElements = $state(0);
let projectCorporaId: string | null = $state(null);
let boundCorpora: (CorpusBinding & { id: string })[] = $state([]);
let isLoadingBoundCorpora: boolean = $state(false);
let boundCorporaProjectId: string | null = $state(null);
const membersCache: SvelteMap<string, ProjectMember[]> = new SvelteMap();

// Plain counter (not $state) — staleness guard for in-flight operations.
let generation = 0;

function loadContextFromStorage(): WorkspaceContext {
	try {
		const stored = localStorage.getItem(CONTEXT_STORAGE_KEY);
		if (stored) {
			const parsed = JSON.parse(stored);
			if (parsed.type === 'project' && parsed.projectId && parsed.projectName) {
				return parsed as WorkspaceContext;
			}
		}
	} catch {
		// ignore malformed
	}
	return { type: 'personal' };
}

function persistContext(ctx: WorkspaceContext): void {
	try {
		localStorage.setItem(CONTEXT_STORAGE_KEY, JSON.stringify(ctx));
	} catch {
		// non-fatal
	}
}

function activeProject(): ProjectSummary | null {
	const ctx = activeContext;
	if (ctx.type !== 'project') return null;
	return projects.find((p) => p.id === ctx.projectId) ?? null;
}

function getProjectName(projectId: string): string | null {
	const project = projects.find((p) => p.id === projectId);
	return project && !project.archived ? project.name : null;
}

// The active list is paginated and excludes archived projects.
async function loadProject(id: string): Promise<ProjectSummary | null> {
	const guard = authService.createSessionGuard();
	const gen = generation;
	try {
		const project = await api.get<ProjectSummary>(`/api/projects/${encodeURIComponent(id)}`);
		if (!guard.isValid() || gen !== generation || project.id !== id) return null;
		projects = [...projects.filter((p) => p.id !== id), project];
		if (project.archived || project.managementOnly) leaveProject(id);
		return project;
	} catch (error) {
		if (
			guard.isValid() &&
			gen === generation &&
			error instanceof HttpError &&
			[403, 404].includes(error.status)
		) {
			projects = projects.filter((p) => p.id !== id);
			leaveProject(id);
		}
		return null;
	}
}

function leaveProject(id: string) {
	if (activeContext.type === 'project' && activeContext.projectId === id)
		setContext({ type: 'personal' });
}

async function loadProjects(): Promise<void> {
	if (isLoadingProjects) return;
	const guard = authService.createSessionGuard();
	const gen = generation;
	isLoadingProjects = true;
	const previous = new Set(projects);
	try {
		const response = await api.get<PageResponse<ProjectSummary>>(
			'/api/projects?page=0&size=50&sort=updatedAt,desc'
		);
		if (!guard.isValid() || gen !== generation) return;
		// Detail requests may finish before this page. Keep their authoritative
		// state even for projects absent from the first page of active projects.
		const listed = new SvelteMap(response.content.map((p) => [p.id, p]));
		for (const project of projects) {
			if (!previous.has(project) || (project.archived && !listed.has(project.id))) {
				listed.set(project.id, project);
			}
		}
		projects = [...listed.values()];
		const ctx = activeContext;
		if (ctx.type === 'project' && !activeProject()) await loadProject(ctx.projectId);
	} catch {
		// non-fatal
	} finally {
		if (guard.isValid()) {
			isLoadingProjects = false;
		}
	}
}

async function createProject(payload: CreateProjectPayload): Promise<ProjectSummary> {
	const guard = authService.createSessionGuard();
	generation++;
	isCreating = true;
	try {
		const project = await api.post<ProjectSummary>('/api/projects', payload);
		if (guard.isValid()) {
			projects = [project, ...projects];
		}
		return project;
	} finally {
		if (guard.isValid()) {
			isCreating = false;
		}
	}
}

async function updateProject(id: string, payload: UpdateProjectPayload): Promise<ProjectSummary> {
	const guard = authService.createSessionGuard();
	generation++;
	const updated = await api.patch<ProjectSummary>(`/api/projects/${id}`, payload);
	if (!guard.isValid()) return updated;
	projects = projects.map((p) => (p.id === id ? updated : p));
	if (activeContext.type === 'project' && activeContext.projectId === id && updated.name) {
		setContext({ type: 'project', projectId: id, projectName: updated.name });
	}
	return updated;
}

async function archiveProject(id: string) {
	return changeLifecycle(id, 'archive');
}

async function changeLifecycle(
	id: string,
	action: 'archive' | 'restore' | 'deletion-request'
): Promise<ProjectSummary> {
	const guard = authService.createSessionGuard();
	generation++;
	const archived = await api.post<ProjectSummary>(`/api/projects/${id}/${action}`);
	if (!guard.isValid()) return archived;
	projects = projects.map((p) => (p.id === id ? archived : p));
	if (archived.archived) leaveProject(id);
	return archived;
}

async function deleteProject(id: string): Promise<void> {
	const guard = authService.createSessionGuard();
	generation++;
	await api.delete(`/api/projects/${id}`);
	if (!guard.isValid()) return;
	projects = projects.filter((p) => p.id !== id);
	membersCache.delete(id);
	leaveProject(id);
}

async function loadProjectThreads(projectId: string): Promise<void> {
	if (isLoadingProjectThreads && projectThreadsId === projectId) return;
	const guard = authService.createSessionGuard();
	if (projectThreadsId !== projectId) {
		projectThreads = [];
	}
	projectThreadsId = projectId;
	isLoadingProjectThreads = true;
	try {
		const response = await api.get<PageResponse<ThreadSummary>>(
			`/api/threads?projectId=${encodeURIComponent(projectId)}&page=0&size=50&sort=updatedAt,desc`
		);
		if (!guard.isValid()) return;
		if (projectThreadsId === projectId) {
			projectThreads = response.content;
		}
	} catch {
		if (guard.isValid() && projectThreadsId === projectId) projectThreads = [];
	} finally {
		if (guard.isValid() && projectThreadsId === projectId) {
			isLoadingProjectThreads = false;
		}
	}
}

async function loadMembers(projectId: string): Promise<void> {
	const guard = authService.createSessionGuard();
	isLoadingMembers = true;
	try {
		const members = await api.get<ProjectMember[]>(`/api/projects/${projectId}/members`);
		if (!guard.isValid()) return;
		membersCache.set(projectId, members);
	} catch {
		// non-fatal
	} finally {
		if (guard.isValid()) {
			isLoadingMembers = false;
		}
	}
}

async function loadProjectCorpora(projectId: string, page = 0): Promise<void> {
	if (isLoadingProjectCorpora && projectCorporaId === projectId) return;
	const guard = authService.createSessionGuard();
	if (projectCorporaId !== projectId) {
		projectCorpora = [];
		projectCorporaTotalElements = 0;
	}
	projectCorporaId = projectId;
	isLoadingProjectCorpora = true;
	try {
		const result = await listCorpora({
			scope: 'PROJECT_PRIVATE',
			projectId,
			page,
			size: 20
		});
		if (!guard.isValid()) return;
		if (projectCorporaId === projectId) {
			projectCorpora = result.content;
			projectCorporaTotalElements = result.totalElements;
		}
	} catch {
		if (guard.isValid() && projectCorporaId === projectId) {
			projectCorpora = [];
			projectCorporaTotalElements = 0;
		}
	} finally {
		if (guard.isValid() && projectCorporaId === projectId) {
			isLoadingProjectCorpora = false;
		}
	}
}

async function loadBoundCorpora(projectId: string): Promise<void> {
	if (isLoadingBoundCorpora && boundCorporaProjectId === projectId) return;
	const guard = authService.createSessionGuard();
	if (boundCorporaProjectId !== projectId) {
		boundCorpora = [];
	}
	boundCorporaProjectId = projectId;
	isLoadingBoundCorpora = true;
	try {
		const bindings = await api.get<CorpusBinding[]>(
			`/api/projects/${encodeURIComponent(projectId)}/corpus-bindings`
		);
		if (!guard.isValid()) return;
		if (boundCorporaProjectId !== projectId) return;
		boundCorpora = bindings.filter((b) => b.name && b.scope).map((b) => ({ ...b, id: b.corpusId }));
	} catch {
		if (guard.isValid() && boundCorporaProjectId === projectId) {
			boundCorpora = [];
		}
	} finally {
		if (guard.isValid() && boundCorporaProjectId === projectId) {
			isLoadingBoundCorpora = false;
		}
	}
}

async function projectUse(id: string, corpusId: string, allow: boolean) {
	const guard = authService.createSessionGuard();
	const path = `/api/projects/${encodeURIComponent(id)}/corpus-bindings/${encodeURIComponent(corpusId)}/project-use`;
	if (allow) await api.post(path);
	else await api.delete(path);
	if (guard.isValid() && boundCorporaProjectId === id) await loadBoundCorpora(id);
}

async function bindCorpus(projectId: string, corpusId: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	try {
		await api.post(`/api/projects/${encodeURIComponent(projectId)}/corpus-bindings`, { corpusId });
		if (!guard.isValid()) return false;
		await Promise.all([loadBoundCorpora(projectId), loadProjectCorpora(projectId)]);
		return true;
	} catch {
		return false;
	}
}

async function unbindCorpus(projectId: string, corpusId: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	try {
		await api.delete(
			`/api/projects/${encodeURIComponent(projectId)}/corpus-bindings/${encodeURIComponent(corpusId)}`
		);
		if (!guard.isValid()) return false;
		await loadBoundCorpora(projectId);
		return true;
	} catch {
		return false;
	}
}

async function addMember(projectId: string, userId: string): Promise<ProjectMember> {
	const guard = authService.createSessionGuard();
	generation++;
	const member = await api.post<ProjectMember>(`/api/projects/${projectId}/members`, { userId });
	if (!guard.isValid()) return member;
	const existing = membersCache.get(projectId) ?? [];
	membersCache.set(projectId, [...existing, member]);
	projects = projects.map((p) =>
		p.id === projectId ? { ...p, memberCount: p.memberCount + 1 } : p
	);
	return member;
}

async function removeMember(projectId: string, userId: string): Promise<void> {
	const guard = authService.createSessionGuard();
	generation++;
	await api.delete(`/api/projects/${projectId}/members/${userId}`);
	if (!guard.isValid()) return;
	const existing = membersCache.get(projectId) ?? [];
	membersCache.set(
		projectId,
		existing.filter((m) => m.userId !== userId)
	);
	projects = projects.map((p) =>
		p.id === projectId ? { ...p, memberCount: Math.max(0, p.memberCount - 1) } : p
	);
}

function setContext(ctx: WorkspaceContext): void {
	if (
		ctx.type === 'project' &&
		projects.some((p) => p.id === ctx.projectId && (p.archived || p.managementOnly))
	)
		return;
	activeContext = ctx;
	persistContext(ctx);
}

function getMembers(projectId: string): ProjectMember[] {
	return membersCache.get(projectId) ?? [];
}

function clearOnLogout(): void {
	generation++;
	projects = [];
	membersCache.clear();
	projectThreads = [];
	isLoadingProjectThreads = false;
	projectThreadsId = null;
	projectCorpora = [];
	isLoadingProjectCorpora = false;
	projectCorporaTotalElements = 0;
	projectCorporaId = null;
	boundCorpora = [];
	isLoadingBoundCorpora = false;
	boundCorporaProjectId = null;
	activeContext = { type: 'personal' };
	isLoadingProjects = false;
	isCreating = false;
	isLoadingMembers = false;
	try {
		localStorage.removeItem(CONTEXT_STORAGE_KEY);
	} catch {
		// non-fatal
	}
}

registerSessionStore(clearOnLogout);

export const projectStore = {
	get projects() {
		return projects;
	},
	get activeContext() {
		return activeContext;
	},
	get activeProject() {
		return activeProject();
	},
	get isLoadingProjects() {
		return isLoadingProjects;
	},
	get isCreating() {
		return isCreating;
	},
	get isLoadingMembers() {
		return isLoadingMembers;
	},
	get projectThreads() {
		return projectThreads;
	},
	get isLoadingProjectThreads() {
		return isLoadingProjectThreads;
	},
	get projectCorpora() {
		return projectCorpora;
	},
	get isLoadingProjectCorpora() {
		return isLoadingProjectCorpora;
	},
	get projectCorporaTotalElements() {
		return projectCorporaTotalElements;
	},
	get boundCorpora() {
		return boundCorpora;
	},
	get isLoadingBoundCorpora() {
		return isLoadingBoundCorpora;
	},
	loadProject,
	loadProjects,
	loadProjectThreads,
	createProject,
	updateProject,
	archiveProject,
	changeLifecycle,
	projectUse,
	deleteProject,
	loadMembers,
	loadProjectCorpora,
	loadBoundCorpora,
	bindCorpus,
	unbindCorpus,
	addMember,
	removeMember,
	setContext,
	getMembers,
	getProjectName,
	clearOnLogout
};
