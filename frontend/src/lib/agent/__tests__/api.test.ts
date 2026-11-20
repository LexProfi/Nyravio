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

vi.mock('#lib/api/client.ts', () => ({
	api: {
		get: vi.fn(),
		post: vi.fn()
	}
}));

import { api } from '#lib/api/client.ts';
import {
	listAgentTasks,
	getAgentTask,
	getAgentTaskSteps,
	cancelAgentTask,
	getActiveTasks
} from '../api.ts';

const mockGet = api.get as ReturnType<typeof vi.fn>;
const mockPost = api.post as ReturnType<typeof vi.fn>;

beforeEach(() => {
	vi.clearAllMocks();
});

describe('agent api', () => {
	it('listAgentTasks calls correct endpoint with no params', async () => {
		const page = { content: [], totalElements: 0, totalPages: 0, number: 0, size: 20 };
		mockGet.mockResolvedValue(page);

		const result = await listAgentTasks({});

		expect(mockGet).toHaveBeenCalledWith('/api/agent-tasks');
		expect(result).toBe(page);
	});

	it('listAgentTasks builds query string from params', async () => {
		const page = { content: [], totalElements: 0, totalPages: 0, number: 0, size: 20 };
		mockGet.mockResolvedValue(page);

		await listAgentTasks({ page: 1, size: 10, state: 'COMPLETED' });

		expect(mockGet).toHaveBeenCalledWith('/api/agent-tasks?page=1&size=10&state=COMPLETED');
	});

	it('getAgentTask calls correct endpoint', async () => {
		const task = { id: 'task-1', state: 'RUNNING' };
		mockGet.mockResolvedValue(task);

		const result = await getAgentTask('task-1');

		expect(mockGet).toHaveBeenCalledWith('/api/agent-tasks/task-1');
		expect(result).toBe(task);
	});

	it('getAgentTaskSteps calls correct endpoint', async () => {
		const steps = [{ id: 'step-1', stepNumber: 1 }];
		mockGet.mockResolvedValue(steps);

		const result = await getAgentTaskSteps('task-1');

		expect(mockGet).toHaveBeenCalledWith('/api/agent-tasks/task-1/steps');
		expect(result).toBe(steps);
	});

	it('cancelAgentTask calls correct endpoint and returns result', async () => {
		mockPost.mockResolvedValue({ cancelled: true });

		const result = await cancelAgentTask('task-1');

		expect(mockPost).toHaveBeenCalledWith('/api/agent-tasks/task-1/cancel');
		expect(result).toEqual({ cancelled: true });
	});

	it('getActiveTasks calls correct endpoint with no params', async () => {
		const page = {
			content: [{ id: 'task-1' }],
			totalElements: 1,
			totalPages: 1,
			number: 0,
			size: 50
		};
		mockGet.mockResolvedValue(page);

		const result = await getActiveTasks();

		expect(mockGet).toHaveBeenCalledWith('/api/agent-tasks/active');
		expect(result).toBe(page);
	});

	it('getActiveTasks builds query string from params', async () => {
		const page = { content: [], totalElements: 0, totalPages: 0, number: 0, size: 50 };
		mockGet.mockResolvedValue(page);

		await getActiveTasks({ page: 0, size: 10 });

		expect(mockGet).toHaveBeenCalledWith('/api/agent-tasks/active?page=0&size=10');
	});
});
