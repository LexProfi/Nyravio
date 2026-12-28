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

export type TaskState =
	'QUEUED' | 'RUNNING' | 'WAITING_FOR_APPROVAL' | 'COMPLETED' | 'FAILED' | 'CANCELLED';

export type TaskStepType =
	| 'THINKING'
	| 'TOOL_CALL'
	| 'TOOL_RESULT'
	| 'CONTENT'
	| 'APPROVAL_REQUEST'
	| 'APPROVAL_RESPONSE'
	| 'ERROR'
	| 'LIMIT_REACHED';

export type TaskStepStatus = 'STARTED' | 'IN_PROGRESS' | 'COMPLETED' | 'FAILED' | 'SKIPPED';

export type TaskExecutionMode = 'INLINE' | 'BACKGROUND';

export interface AgentTaskInfo {
	id: string;
	tenantId: string;
	ownerId: string;
	threadId: string;
	parentMessageId: string | null;
	modelId: string | null;
	state: TaskState;
	executionMode: TaskExecutionMode;
	iterationCount: number;
	totalToolCalls: number;
	totalInputTokens: number;
	totalOutputTokens: number;
	inputUsage?: 'COMPLETE' | 'PARTIAL' | 'UNAVAILABLE';
	outputUsage?: 'COMPLETE' | 'PARTIAL' | 'UNAVAILABLE';
	maxIterations: number;
	maxWallClockSeconds: number;
	maxToolCalls: number;
	cancellationReason: string | null;
	errorDetail: string | null;
	startedAt: string | null;
	completedAt: string | null;
	createdAt: string;
	updatedAt: string;
}

export interface AgentTaskStepInfo {
	id: string;
	taskId: string;
	stepNumber: number;
	stepType: TaskStepType;
	status: TaskStepStatus;
	toolName: string | null;
	argumentsSummary: string | null;
	resultSummary: string | null;
	content: string | null;
	errorDetail: string | null;
	durationMs: number | null;
	inputTokens: number | null;
	outputTokens: number | null;
	startedAt: string | null;
	completedAt: string | null;
	createdAt: string;
}

export function isTerminalState(state: TaskState): boolean {
	return state === 'COMPLETED' || state === 'FAILED' || state === 'CANCELLED';
}

export function isActiveState(state: TaskState): boolean {
	return state === 'QUEUED' || state === 'RUNNING' || state === 'WAITING_FOR_APPROVAL';
}

export function taskStateLabel(state: TaskState): string {
	switch (state) {
		case 'QUEUED':
			return 'Queued';
		case 'RUNNING':
			return 'Running';
		case 'WAITING_FOR_APPROVAL':
			return 'Awaiting approval';
		case 'COMPLETED':
			return 'Completed';
		case 'FAILED':
			return 'Failed';
		case 'CANCELLED':
			return 'Cancelled';
	}
}

export function stepTypeLabel(type: TaskStepType): string {
	switch (type) {
		case 'THINKING':
			return 'Thinking';
		case 'TOOL_CALL':
			return 'Tool call';
		case 'TOOL_RESULT':
			return 'Tool result';
		case 'CONTENT':
			return 'Content';
		case 'APPROVAL_REQUEST':
			return 'Approval request';
		case 'APPROVAL_RESPONSE':
			return 'Approval response';
		case 'ERROR':
			return 'Error';
		case 'LIMIT_REACHED':
			return 'Limit reached';
		default:
			return type;
	}
}

export function stepStatusLabel(status: TaskStepStatus): string {
	switch (status) {
		case 'STARTED':
			return 'Running';
		case 'IN_PROGRESS':
			return 'In progress';
		case 'COMPLETED':
			return 'Done';
		case 'FAILED':
			return 'Failed';
		case 'SKIPPED':
			return 'Skipped';
		default:
			return status;
	}
}

export function stepTypeIcon(type: TaskStepType): string {
	switch (type) {
		case 'THINKING':
			return 'brain';
		case 'TOOL_CALL':
			return 'wrench';
		case 'TOOL_RESULT':
			return 'check';
		case 'CONTENT':
			return 'text';
		case 'APPROVAL_REQUEST':
			return 'shield';
		case 'APPROVAL_RESPONSE':
			return 'shield';
		case 'ERROR':
			return 'alert';
		case 'LIMIT_REACHED':
			return 'alert';
		default:
			return 'circle';
	}
}

export function formatTokenCount(tokens: number): string {
	if (tokens >= 1_000_000) {
		return `${(tokens / 1_000_000).toFixed(1)}M`;
	}
	if (tokens >= 1_000) {
		return `${(tokens / 1_000).toFixed(1)}K`;
	}
	return String(tokens);
}
