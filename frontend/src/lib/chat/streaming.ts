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

import { api, getAuthHeaders, attemptRefresh } from '#lib/api/client.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { HttpError, RateLimitError, type ApiError } from '#lib/api/types.ts';
import type { CompletionRequest, StreamChunk, UsageCounters, MemoryEventInfo } from './types.ts';

export interface StreamCallbacks {
	onProvenance?(event: import('./types.ts').ResponseProvenance): void;
	onCitation?(event: import('./types.ts').DocumentCitation): void;
	onContent(text: string, receipt?: string): void;
	onThinking(text: string): void;
	onToolCall(
		index: number,
		id: string | undefined,
		name: string | undefined,
		args: string | undefined
	): void;
	onToolStarted?(id: string): void;
	onUsage(usage: UsageCounters, callIndex?: number): void;
	onUsageProgress?(usage: UsageCounters, index: number): void;
	onFinish(reason: string): void;
	onError(error: Error): void;
	onInterrupted?(error: Error): void;
	onApprovalRequired?(request: {
		approvalId: string;
		toolCallId?: string;
		toolName: string;
		toolDescription: string | null;
		arguments: string;
		serverName: string;
		isPersonal: boolean;
		expiresAt?: number;
		trustCeiling?: 'ASK' | 'SESSION' | 'ALWAYS';
	}): void;
	onArtifact?(event: {
		id: string;
		type?: string | null;
		title: string | undefined;
		language: string | undefined;
		contentDelta: string | undefined;
		version: number | 'complete' | undefined;
	}): void;
	onModelResolved?(modelId: string, window?: number | null): void;
	onTaskStarted?(event: { taskId: string; state: string; mode?: string }): void;
	onTaskStep?(event: {
		taskId: string;
		step: number;
		type: string;
		status: string;
		label?: string;
		durationMs?: number;
	}): void;
	onTaskStateChange?(event: {
		taskId: string;
		state: string;
		reason?: string;
		totalSteps?: number;
		totalDurationMs?: number;
	}): void;
	onToolResult?(toolCallId: string, content: string, failed?: boolean): void;
	onMemoryEvent?(event: MemoryEventInfo): void;
}

const COMPLETION_ENDPOINT = '/api/v1/chat/completions';
const DONE_SENTINEL = '[DONE]';
const DATA_PREFIX = 'data:';

export function parseSseLine(line: string): StreamChunk | null {
	if (!line.startsWith(DATA_PREFIX)) return null;

	const data = line.slice(DATA_PREFIX.length).trim();
	if (data === DONE_SENTINEL) return null;
	if (data.length === 0) return null;

	return JSON.parse(data) as StreamChunk;
}

export function dispatchChunk(chunk: StreamChunk, callbacks: StreamCallbacks): boolean {
	if (chunk.error) {
		callbacks.onError(new Error(chunk.error.message));
		return false;
	}

	if (chunk.provenance) callbacks.onProvenance?.(chunk.provenance);
	if (chunk.resolved_model_id && callbacks.onModelResolved) {
		callbacks.onModelResolved(chunk.resolved_model_id, chunk.effective_window);
	}

	if (chunk.status?.phase === 'started' && chunk.status.id) {
		callbacks.onToolStarted?.(chunk.status.id);
	}

	if (chunk.approval_required && callbacks.onApprovalRequired) {
		const ar = chunk.approval_required;
		callbacks.onApprovalRequired({
			approvalId: ar.approval_id,
			toolCallId: ar.tool_call_id,
			toolName: ar.tool_name,
			toolDescription: ar.tool_description,
			arguments: ar.arguments,
			serverName: ar.server_name,
			isPersonal: ar.is_personal,
			expiresAt: ar.expires_at,
			trustCeiling: ar.trust_ceiling
		});
		return true;
	}

	if (
		chunk.task &&
		callbacks.onTaskStarted &&
		chunk.task.state === 'running' &&
		!chunk.task.reason
	) {
		callbacks.onTaskStarted({
			taskId: chunk.task.id,
			state: chunk.task.state,
			mode: chunk.task.mode
		});
		return true;
	}

	if (
		chunk.task &&
		callbacks.onTaskStateChange &&
		(chunk.task.reason || chunk.task.state !== 'running')
	) {
		callbacks.onTaskStateChange({
			taskId: chunk.task.id,
			state: chunk.task.state,
			reason: chunk.task.reason,
			totalSteps: chunk.task.total_steps,
			totalDurationMs: chunk.task.total_duration_ms
		});
		return true;
	}

	if (chunk.task_step && callbacks.onTaskStep) {
		callbacks.onTaskStep({
			taskId: chunk.task_step.task_id,
			step: chunk.task_step.step,
			type: chunk.task_step.type,
			status: chunk.task_step.status,
			label: chunk.task_step.label,
			durationMs: chunk.task_step.duration_ms
		});
		return true;
	}

	if (chunk.artifact && callbacks.onArtifact) {
		callbacks.onArtifact({
			id: chunk.artifact.id,
			type: chunk.artifact.type,
			title: chunk.artifact.title,
			language: chunk.artifact.language,
			contentDelta: chunk.artifact.content_delta,
			version: chunk.artifact.version
		});
		return true;
	}

	if (chunk.tool_result && callbacks.onToolResult) {
		callbacks.onToolResult(
			chunk.tool_result.tool_call_id,
			chunk.tool_result.content,
			chunk.tool_result.failed
		);
		return true;
	}

	if (chunk.memory && callbacks.onMemoryEvent) {
		callbacks.onMemoryEvent({
			type: chunk.memory.type,
			count: chunk.memory.count,
			summary: chunk.memory.summary
		});
		return true;
	}

	if (chunk.usage_progress && chunk.usage_call != null) {
		const p = chunk.usage_progress;
		callbacks.onUsageProgress?.(
			{
				promptTokens: p.prompt_tokens,
				completionTokens: p.completion_tokens,
				reasoningTokens: p.reasoning_tokens,
				cacheReadTokens: p.cache_read_tokens,
				cacheWriteTokens: p.cache_write_tokens
			},
			chunk.usage_call
		);
	}
	if (chunk.usage) {
		callbacks.onUsage(
			{
				promptTokens: chunk.usage.prompt_tokens,
				completionTokens: chunk.usage.completion_tokens,
				reasoningTokens: chunk.usage.reasoning_tokens,
				cacheReadTokens: chunk.usage.cache_read_tokens,
				cacheWriteTokens: chunk.usage.cache_write_tokens
			},
			chunk.usage_call
		);
	}

	if (!chunk.choices || chunk.choices.length === 0) return true;

	const choice = chunk.choices[0];
	const delta = choice.delta;
	for (const citation of delta.citations ?? []) {
		if (citation.source_type === 'document') callbacks.onCitation?.(citation);
	}

	if (delta.content) {
		callbacks.onContent(delta.content, delta.partial_receipt);
	}

	if (delta.reasoning_content) {
		callbacks.onThinking(delta.reasoning_content);
	}

	if (delta.tool_calls) {
		for (const tc of delta.tool_calls) {
			callbacks.onToolCall(tc.index, tc.id, tc.function?.name, tc.function?.arguments);
		}
	}

	if (choice.finish_reason) {
		// The server deliberately does not persist managed responses on these
		// terminal outcomes. Treating them as success would finalize a ghost
		// assistant message in the browser that disappears after DB reload.
		if (choice.finish_reason === 'length') {
			callbacks.onError(
				new Error(
					'The model reached its output token limit. Request a shorter result or increase the output limit.'
				)
			);
			return false;
		}
		if (choice.finish_reason === 'limit_reached') {
			callbacks.onError(
				new Error(chunk.limit_detail || 'The tool execution or response limit was reached')
			);
			return false;
		}
		if (choice.finish_reason === 'content_filter') {
			callbacks.onError(new Error('The model provider blocked this response'));
			return false;
		}
		callbacks.onFinish(choice.finish_reason);
	}

	return true;
}

// A browser may stop delivering the response while its TCP connection
// remains open. Notify the server once connectivity returns, but never
// replay the prompt or cancel a different session's request.
function cancelInterruptedTurn(request: CompletionRequest, signal: AbortSignal) {
	const id = request.auxiliary_fields?.request_id;
	if (!id || request.auxiliary_fields?.managed_history !== 'true' || signal.aborted) return;
	const cancel = () => {
		// A committed response wins the race. History reconciliation remains authoritative.
		void api.post<void>(`/api/chat/turns/${encodeURIComponent(id)}/cancel`, {}).catch(() => {});
	};
	if (navigator.onLine) cancel();
	else window.addEventListener('online', cancel, { once: true, signal });
}

export async function streamCompletion(
	request: CompletionRequest,
	callbacks: StreamCallbacks,
	signal: AbortSignal,
	_isRetry = false
): Promise<void> {
	const headers = getAuthHeaders();
	headers['Accept'] = 'text/event-stream';
	const combinedSignal = AbortSignal.any([authService.getSessionSignal(), signal]);

	let response: Response;
	try {
		response = await fetch(COMPLETION_ENDPOINT, {
			method: 'POST',
			headers,
			body: JSON.stringify(request),
			signal: combinedSignal
		});
	} catch (err) {
		if (signal.aborted) return;
		(callbacks.onInterrupted ?? callbacks.onError)(
			err instanceof Error ? err : new Error('Network request failed')
		);
		return;
	}

	if (combinedSignal.aborted) return;
	if (!response.ok) {
		if (response.status === 401 && !_isRetry) {
			if (!combinedSignal.aborted) {
				const refreshed = await attemptRefresh();
				if (refreshed && !combinedSignal.aborted) {
					return streamCompletion(request, callbacks, signal, true);
				}
			}
		}

		let message = response.statusText;
		let correlationId: string | undefined;
		try {
			const body = await response.json();
			if (body.error?.message) message = body.error.message;
			else if (body.message) message = body.message;
			if (body.correlationId) correlationId = body.correlationId;
		} catch {
			// use statusText
		}
		const errorBody: ApiError = {
			status: response.status,
			message,
			correlationId
		};
		if (response.status === 429) {
			const retryHeader = response.headers.get('Retry-After');
			let retryAfterMs: number | null = null;
			if (retryHeader) {
				const seconds = Number(retryHeader);
				if (!Number.isNaN(seconds) && seconds > 0) retryAfterMs = Math.round(seconds * 1000);
			}
			callbacks.onError(new RateLimitError(errorBody, retryAfterMs));
			return;
		}
		callbacks.onError(new HttpError(response.status, errorBody));
		return;
	}

	if (!response.body) {
		(callbacks.onInterrupted ?? callbacks.onError)(new Error('Response body is not readable'));
		return;
	}

	const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
	let buffer = '';
	let terminalEventSeen = false;

	try {
		while (true) {
			const { done, value } = await reader.read();
			if (combinedSignal.aborted) return;
			if (done) break;

			buffer += value;
			const lines = buffer.split('\n');
			buffer = lines.pop() ?? '';

			for (const line of lines) {
				const trimmed = line.trim();
				if (trimmed.length === 0) continue;

				if (trimmed.startsWith(DATA_PREFIX)) {
					const data = trimmed.slice(DATA_PREFIX.length).trim();
					if (data === DONE_SENTINEL) {
						terminalEventSeen = true;
						return;
					}
					if (data.length === 0) continue;

					let chunk: StreamChunk;
					try {
						chunk = JSON.parse(data) as StreamChunk;
					} catch {
						continue;
					}

					const shouldContinue = dispatchChunk(chunk, callbacks);
					if (!shouldContinue) return;
				}
			}
		}

		if (buffer.trim().length > 0) {
			const trimmed = buffer.trim();
			if (trimmed.startsWith(DATA_PREFIX)) {
				const data = trimmed.slice(DATA_PREFIX.length).trim();
				if (data === DONE_SENTINEL) {
					terminalEventSeen = true;
				} else if (data.length > 0) {
					try {
						const chunk = JSON.parse(data) as StreamChunk;
						dispatchChunk(chunk, callbacks);
					} catch {
						// ignore malformed trailing data
					}
				}
			}
		}
		if (!combinedSignal.aborted && !terminalEventSeen) {
			if (!callbacks.onInterrupted) cancelInterruptedTurn(request, combinedSignal);
			(callbacks.onInterrupted ?? callbacks.onError)(
				new Error('Response interrupted before completion')
			);
		}
	} catch (err) {
		if (combinedSignal.aborted) return;
		if (!callbacks.onInterrupted) cancelInterruptedTurn(request, combinedSignal);
		(callbacks.onInterrupted ?? callbacks.onError)(
			err instanceof Error ? err : new Error('Stream reading failed')
		);
	} finally {
		try {
			await reader.cancel();
		} catch {
			// already closed
		}
	}
}
