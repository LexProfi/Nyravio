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
import type { PageResponse } from '#lib/api/types.ts';
import type { AgentTaskInfo, AgentTaskStepInfo } from './types.ts';

export async function listAgentTasks(params: {
	page?: number;
	size?: number;
	state?: string;
}): Promise<PageResponse<AgentTaskInfo>> {
	const query = new URLSearchParams();
	if (params.page != null) query.set('page', String(params.page));
	if (params.size != null) query.set('size', String(params.size));
	if (params.state) query.set('state', params.state);
	const qs = query.toString();
	return api.get<PageResponse<AgentTaskInfo>>(`/api/agent-tasks${qs ? `?${qs}` : ''}`);
}

export async function getAgentTask(taskId: string): Promise<AgentTaskInfo> {
	return api.get<AgentTaskInfo>(`/api/agent-tasks/${taskId}`);
}

export async function getAgentTaskSteps(taskId: string): Promise<AgentTaskStepInfo[]> {
	return api.get<AgentTaskStepInfo[]>(`/api/agent-tasks/${taskId}/steps`);
}

export async function cancelAgentTask(taskId: string): Promise<{ cancelled: boolean }> {
	return api.post<{ cancelled: boolean }>(`/api/agent-tasks/${taskId}/cancel`);
}

export async function getActiveTasks(params?: {
	page?: number;
	size?: number;
}): Promise<PageResponse<AgentTaskInfo>> {
	const query = new URLSearchParams();
	if (params?.page != null) query.set('page', String(params.page));
	if (params?.size != null) query.set('size', String(params.size));
	const qs = query.toString();
	return api.get<PageResponse<AgentTaskInfo>>(`/api/agent-tasks/active${qs ? `?${qs}` : ''}`);
}
