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

import { api } from '#lib/api/client.ts';
import type { AgentTaskInfo, AgentTaskStepInfo } from './types.ts';

export async function getAgentTask(taskId: string): Promise<AgentTaskInfo> {
	return api.get<AgentTaskInfo>(`/api/agent-tasks/${taskId}`);
}

export async function getAgentTaskSteps(taskId: string): Promise<AgentTaskStepInfo[]> {
	return api.get<AgentTaskStepInfo[]>(`/api/agent-tasks/${taskId}/steps`);
}

export async function cancelAgentTask(taskId: string): Promise<void> {
	await api.post<void>(`/api/agent-tasks/${taskId}/cancel`);
}

export async function getActiveTasks(): Promise<AgentTaskInfo[]> {
	return api.get<AgentTaskInfo[]>('/api/agent-tasks/active');
}
