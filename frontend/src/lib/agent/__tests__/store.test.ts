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

import { describe, it, expect, vi, beforeEach } from 'vitest';

vi.mock('../api.ts', () => ({
	listAgentTasks: vi.fn(),
	getAgentTask: vi.fn(),
	getAgentTaskSteps: vi.fn(),
	cancelAgentTask: vi.fn()
}));

vi.mock('#lib/events/store.svelte.ts', () => ({
	eventStore: {
		subscribe: vi.fn(() => vi.fn())
	}
}));

import * as agentApi from '../api.ts';
import { agentTaskStore } from '../store.svelte.ts';

const mockListTasks = agentApi.listAgentTasks as ReturnType<typeof vi.fn>;
const mockGetTask = agentApi.getAgentTask as ReturnType<typeof vi.fn>;
const mockGetSteps = agentApi.getAgentTaskSteps as ReturnType<typeof vi.fn>;
const mockCancelTask = agentApi.cancelAgentTask as ReturnType<typeof vi.fn>;

beforeEach(() => {
	vi.clearAllMocks();
	agentTaskStore.clearOnLogout();
});

describe('agentTaskStore', () => {
	it('loadTasks populates tasks and pagination', async () => {
		const page = {
			content: [{ id: 'task-1', state: 'COMPLETED' }],
			totalElements: 1,
			totalPages: 1,
			number: 0,
			size: 20
		};
		mockListTasks.mockResolvedValue(page);

		await agentTaskStore.loadTasks();

		expect(mockListTasks).toHaveBeenCalledWith({
			page: 0,
			size: 20,
			state: undefined
		});
		expect(agentTaskStore.tasks).toEqual(page.content);
		expect(agentTaskStore.totalElements).toBe(1);
		expect(agentTaskStore.totalPages).toBe(1);
		expect(agentTaskStore.currentPage).toBe(0);
	});

	it('loadTasks passes state filter', async () => {
		const page = {
			content: [],
			totalElements: 0,
			totalPages: 0,
			number: 0,
			size: 20
		};
		mockListTasks.mockResolvedValue(page);
		agentTaskStore.setStateFilter('FAILED');

		await agentTaskStore.loadTasks();

		expect(mockListTasks).toHaveBeenCalledWith({
			page: 0,
			size: 20,
			state: 'FAILED'
		});
	});

	it('loadTask populates selectedTask', async () => {
		const task = { id: 'task-1', state: 'RUNNING' };
		mockGetTask.mockResolvedValue(task);

		await agentTaskStore.loadTask('task-1');

		expect(agentTaskStore.selectedTask).toEqual(task);
	});

	it('loadTaskSteps populates selectedTaskSteps', async () => {
		const steps = [{ id: 'step-1', stepNumber: 1 }];
		mockGetSteps.mockResolvedValue(steps);

		await agentTaskStore.loadTaskSteps('task-1');

		expect(agentTaskStore.selectedTaskSteps).toEqual(steps);
	});

	it('cancelTask updates selectedTask state when cancelled', async () => {
		const task = { id: 'task-1', state: 'RUNNING' };
		mockGetTask.mockResolvedValue(task);
		await agentTaskStore.loadTask('task-1');

		mockCancelTask.mockResolvedValue({ cancelled: true });
		const result = await agentTaskStore.cancelTask('task-1');

		expect(result).toBe(true);
		expect(agentTaskStore.selectedTask?.state).toBe('CANCELLED');
	});

	it('cancelTask does not update state when already terminal', async () => {
		const task = { id: 'task-1', state: 'COMPLETED' };
		mockGetTask.mockResolvedValue(task);
		await agentTaskStore.loadTask('task-1');

		mockCancelTask.mockResolvedValue({ cancelled: false });
		const result = await agentTaskStore.cancelTask('task-1');

		expect(result).toBe(false);
		expect(agentTaskStore.selectedTask?.state).toBe('COMPLETED');
	});

	it('cancelTask returns false on error', async () => {
		const task = { id: 'task-1', state: 'RUNNING' };
		mockGetTask.mockResolvedValue(task);
		await agentTaskStore.loadTask('task-1');

		mockCancelTask.mockRejectedValue(new Error('fail'));
		const result = await agentTaskStore.cancelTask('task-1');

		expect(result).toBe(false);
	});

	it('setStateFilter updates stateFilter', () => {
		agentTaskStore.setStateFilter('COMPLETED');
		expect(agentTaskStore.stateFilter).toBe('COMPLETED');
	});

	it('clearOnLogout resets all state', async () => {
		const page = {
			content: [{ id: 'task-1' }],
			totalElements: 1,
			totalPages: 1,
			number: 0,
			size: 20
		};
		mockListTasks.mockResolvedValue(page);
		await agentTaskStore.loadTasks();

		agentTaskStore.clearOnLogout();

		expect(agentTaskStore.tasks).toEqual([]);
		expect(agentTaskStore.selectedTask).toBeNull();
		expect(agentTaskStore.selectedTaskSteps).toEqual([]);
		expect(agentTaskStore.totalElements).toBe(0);
		expect(agentTaskStore.totalPages).toBe(0);
		expect(agentTaskStore.currentPage).toBe(0);
		expect(agentTaskStore.stateFilter).toBe('');
		expect(agentTaskStore.isLoading).toBe(false);
		expect(agentTaskStore.error).toBeNull();
	});

	it('loadTasks sets error on failure', async () => {
		mockListTasks.mockRejectedValue(new Error('network'));

		await agentTaskStore.loadTasks();

		expect(agentTaskStore.error).toBe('Failed to load tasks.');
		expect(agentTaskStore.isLoading).toBe(false);
	});
});
