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

import type { AgentTaskInfo, AgentTaskStepInfo, TaskState } from './types.ts';
import { isTerminalState } from './types.ts';
import * as agentApi from './api.ts';
import { eventStore } from '#lib/events/store.svelte.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

let tasks: AgentTaskInfo[] = $state([]);
let selectedTask: AgentTaskInfo | null = $state(null);
let selectedTaskSteps: AgentTaskStepInfo[] = $state([]);
let isLoading = $state(false);
let isLoadingSteps = $state(false);
let error: string | null = $state(null);
let totalElements = $state(0);
let totalPages = $state(0);
let currentPage = $state(0);
let stateFilter = $state('');
const pageSize = 20;

async function loadTasks(page = 0) {
	const guard = authService.createSessionGuard();
	isLoading = true;
	error = null;
	try {
		const result = await agentApi.listAgentTasks({
			page,
			size: pageSize,
			state: stateFilter || undefined
		});
		if (!guard.isValid()) return;
		tasks = result.content;
		totalElements = result.totalElements;
		totalPages = result.totalPages;
		currentPage = result.number;
	} catch {
		if (!guard.isValid()) return;
		error = 'Failed to load tasks.';
	} finally {
		if (guard.isValid()) {
			isLoading = false;
		}
	}
}

async function loadTask(taskId: string) {
	const guard = authService.createSessionGuard();
	isLoading = true;
	error = null;
	try {
		const result = await agentApi.getAgentTask(taskId);
		if (!guard.isValid()) return;
		selectedTask = result;
	} catch {
		if (!guard.isValid()) return;
		error = 'Failed to load task.';
	} finally {
		if (guard.isValid()) {
			isLoading = false;
		}
	}
}

async function loadTaskSteps(taskId: string) {
	const guard = authService.createSessionGuard();
	isLoadingSteps = true;
	try {
		const result = await agentApi.getAgentTaskSteps(taskId);
		if (!guard.isValid()) return;
		selectedTaskSteps = result;
	} catch {
		if (!guard.isValid()) return;
		error = 'Failed to load task steps.';
	} finally {
		if (guard.isValid()) {
			isLoadingSteps = false;
		}
	}
}

async function cancelTask(taskId: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	try {
		const result = await agentApi.cancelAgentTask(taskId);
		if (!guard.isValid()) return false;
		if (result.cancelled && selectedTask && selectedTask.id === taskId) {
			selectedTask = { ...selectedTask, state: 'CANCELLED' as TaskState };
		}
		return result.cancelled;
	} catch {
		if (!guard.isValid()) return false;
		error = 'Failed to cancel task.';
		return false;
	}
}

function setStateFilter(state: string) {
	stateFilter = state;
}

function subscribeToTaskEvents(taskId: string): () => void {
	const unsubState = eventStore.subscribe('agent.task.state_changed', (event) => {
		const p = event.payload as { taskId: string; state: string };
		if (p.taskId !== taskId) return;
		const normalizedState = p.state.toUpperCase() as TaskState;
		if (selectedTask && selectedTask.id === taskId) {
			selectedTask = { ...selectedTask, state: normalizedState };
		}
		const idx = tasks.findIndex((t) => t.id === taskId);
		if (idx !== -1) {
			tasks[idx] = { ...tasks[idx], state: normalizedState };
		}
		if (isTerminalState(normalizedState)) {
			loadTaskSteps(taskId);
		}
	});

	const unsubStep = eventStore.subscribe('agent.task.step', (event) => {
		const p = event.payload as {
			taskId: string;
			step: number;
			type: string;
			status: string;
			label?: string;
			durationMs?: number;
		};
		if (p.taskId !== taskId) return;

		const existing = selectedTaskSteps.find((s) => s.stepNumber === p.step);
		if (existing) {
			const updatedStep = {
				...existing,
				status: p.status.toUpperCase() as AgentTaskStepInfo['status'],
				durationMs: p.durationMs ?? existing.durationMs
			};
			selectedTaskSteps = selectedTaskSteps.map((s) => (s.stepNumber === p.step ? updatedStep : s));
		} else {
			const newStep: AgentTaskStepInfo = {
				id: `realtime-${p.taskId}-${p.step}`,
				taskId: p.taskId,
				stepNumber: p.step,
				stepType: p.type.toUpperCase() as AgentTaskStepInfo['stepType'],
				status: p.status.toUpperCase() as AgentTaskStepInfo['status'],
				toolName: p.label ?? null,
				argumentsSummary: null,
				resultSummary: null,
				content: null,
				errorDetail: null,
				durationMs: p.durationMs ?? null,
				inputTokens: null,
				outputTokens: null,
				startedAt: new Date().toISOString(),
				completedAt: null,
				createdAt: new Date().toISOString()
			};
			selectedTaskSteps = [...selectedTaskSteps, newStep];
		}
	});

	return () => {
		unsubState();
		unsubStep();
	};
}

function clearOnLogout() {
	tasks = [];
	selectedTask = null;
	selectedTaskSteps = [];
	isLoading = false;
	isLoadingSteps = false;
	error = null;
	totalElements = 0;
	totalPages = 0;
	currentPage = 0;
	stateFilter = '';
}

registerSessionStore(clearOnLogout);

export const agentTaskStore = {
	get tasks() {
		return tasks;
	},
	get selectedTask() {
		return selectedTask;
	},
	get selectedTaskSteps() {
		return selectedTaskSteps;
	},
	get isLoading() {
		return isLoading;
	},
	get isLoadingSteps() {
		return isLoadingSteps;
	},
	get error() {
		return error;
	},
	get totalElements() {
		return totalElements;
	},
	get totalPages() {
		return totalPages;
	},
	get currentPage() {
		return currentPage;
	},
	get pageSize() {
		return pageSize;
	},
	get stateFilter() {
		return stateFilter;
	},
	loadTasks,
	loadTask,
	loadTaskSteps,
	cancelTask,
	setStateFilter,
	subscribeToTaskEvents,
	clearOnLogout
};
