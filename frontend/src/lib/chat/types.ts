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

export interface ThreadSummary {
	unreadAnswerId?: string | null;
	readRevision?: number;
	id: string;
	projectId: string | null;
	title: string | null;
	createdAt: string;
	updatedAt: string;
	pinned: boolean;
	archived: boolean;

	systemPromptOverride?: string | null;
}

export type ToolCallStatus = 'pending' | 'running' | 'completed' | 'failed' | 'awaiting_approval';

export interface ToolCallInfo {
	index: number;
	id: string;
	name: string;
	arguments: string;
	status: ToolCallStatus;
	startedAt: number;
	completedAt?: number;
	result?: string;
	error?: string;
}

export interface UsageCounters {
	promptTokens?: number;
	completionTokens?: number;
	reasoningTokens?: number;
	cacheReadTokens?: number;
	cacheWriteTokens?: number;
}

export interface UsageInfo extends UsageCounters {
	modelId?: string;
	window?: number | null;
	/** Only a complete final provider call establishes context occupancy. */
	totalTokens?: number;
	reportedTokens?: number;
	callIndex?: number;
	totals?: UsageCounters;
	partial?: Partial<Record<keyof UsageCounters, boolean>>;
}

export type MessageRating = 'good' | 'bad' | null;

export interface AttachmentInfo {
	fileId: string;
	originalFilename: string;
	fileSize: number;
	contentType: string;
}

export type FeedbackRating = 'THUMBS_UP' | 'THUMBS_DOWN';

export interface FeedbackInfo {
	id: string;
	rating: FeedbackRating;
	comment?: string;
	userId: string;
	createdAt: string;
	updatedAt: string;
}

export interface ReactionInfo {
	id: string;
	emoji: string;
	userId: string;
	createdAt: string;
}

export interface ResponseProvenance {
	web: Omit<WebSource, 'domain'>[];
	rounds: {
		number: number;
		web: number[];
		memory: number;
		recalled: number;
		conversations: number;
		documents: number;
	}[];
	activity: {
		operation: string;
		outcome: string;
		position?: 'WITHIN' | 'AFTER' | 'UNKNOWN' | null;
		afterPrefix?: boolean;
		round: number | null;
		durationMs: number | null;
		found: number;
		returned?: number | null;
	}[];
	limited: boolean;
}

export interface DocumentCitation {
	source_type: string;
	locator: string;
	label: string;
}

export interface ChatMessage {
	metadata?: string;
	provenance?: ResponseProvenance;
	citations?: DocumentCitation[];
	siblingIds?: string[];
	optimistic?: boolean;
	id: string;
	threadId: string;
	role: 'user' | 'assistant' | 'system' | 'tool';
	content: string;
	createdAt: string;
	thinkingContent?: string;
	toolCalls?: ToolCallInfo[];
	toolCallId?: string;
	finishReason?: string | null;
	usage?: UsageInfo;
	attachments?: AttachmentInfo[];
	parentMessageId?: string;
	edited?: boolean;
	editCount?: number;
	feedback?: FeedbackInfo | null;
	reactions?: ReactionInfo[];
	modelId?: string;
}

export interface SharedChatMessage {
	canvases?: { title: string | null; content: string; version: number }[];
	role: 'user' | 'assistant';
	content: string;
	finishReason: string | null;
	createdAt: string;
	reactions: { emoji: string }[];
}

export interface WebSource {
	index: number;
	title: string;
	url: string;
	content: string;
	domain: string;
}

export interface MemoryEventInfo {
	type: 'recalled' | 'stored';
	count: number;
	summary?: string;
}

export interface CompletionRequest {
	model?: string;
	messages: Array<{ role: string; content: string }>;
	stream: true;
	model_item?: {
		connectionIndex?: number;
		providerType?: string;
		supportsStreaming?: boolean;
	};
	chat_id?: string;
	file_ids?: string[];
	auxiliary_fields?: Record<string, string>;
}

export interface TaskStepInfo {
	taskId: string;
	step: number;
	type: string;
	status: string;
	label?: string;
	durationMs?: number;
}

export interface StreamDelta {
	citations?: DocumentCitation[];
	partial_receipt?: string;
	content?: string;
	reasoning_content?: string;
	tool_calls?: Array<{
		index: number;
		id?: string;
		type?: string;
		function?: { name?: string; arguments?: string };
	}>;
}

export interface StreamChunk {
	provenance?: ResponseProvenance;
	/** Server-authorized registration. The envelope model can be the original request. */
	resolved_model_id?: string;
	effective_window?: number | null;
	id?: string;
	object?: string;
	model?: string;
	choices?: Array<{
		delta: StreamDelta;
		index: number;
		finish_reason?: string | null;
	}>;
	usage_call?: number;
	usage_progress?: StreamChunk['usage'];
	usage?: {
		prompt_tokens?: number;
		completion_tokens?: number;
		reasoning_tokens?: number;
		cache_read_tokens?: number;
		cache_write_tokens?: number;
	};
	error?: { message: string; type: string };
	limit_detail?: string;
	status?: { id: string; label: string; phase: string };
	approval_required?: {
		approval_id: string;
		tool_call_id?: string;
		tool_name: string;
		tool_description: string | null;
		arguments: string;
		server_name: string;
		is_personal: boolean;
		expires_at?: number;
		trust_ceiling?: 'ASK' | 'SESSION' | 'ALWAYS';
	};
	artifact?: {
		id: string;
		type?: string | null;
		title?: string;
		language?: string;
		content_delta?: string;
		version?: number | 'complete';
	};
	task?: {
		id: string;
		state: string;
		mode?: string;
		reason?: string;
		total_steps?: number;
		total_duration_ms?: number;
	};
	task_step?: {
		task_id: string;
		step: number;
		type: string;
		status: string;
		label?: string;
		duration_ms?: number;
	};
	tool_result?: {
		failed?: boolean;
		tool_call_id: string;
		content: string;
	};
	memory?: {
		type: 'recalled' | 'stored';
		count: number;
		summary?: string;
	};
}

export type { PageResponse } from '#lib/api/types.ts';

export function isStreamError(chunk: StreamChunk): boolean {
	return chunk.error !== undefined;
}

export function getFinishReason(chunk: StreamChunk): string | null {
	if (!chunk.choices || chunk.choices.length === 0) return null;
	return chunk.choices[0].finish_reason ?? null;
}

export function getContentDelta(chunk: StreamChunk): string | null {
	if (!chunk.choices || chunk.choices.length === 0) return null;
	return chunk.choices[0].delta.content ?? null;
}

export function getThinkingDelta(chunk: StreamChunk): string | null {
	if (!chunk.choices || chunk.choices.length === 0) return null;
	return chunk.choices[0].delta.reasoning_content ?? null;
}

export type ResponsePhase =
	| 'idle'
	| 'syncing'
	| 'sync_failed'
	| 'approval'
	| 'waiting'
	| 'slow'
	| 'text'
	| 'thinking'
	| 'tools'
	| 'artifact'
	| 'task';

export type ShareAction = 'create' | 'update' | 'renew' | 'reissue' | 'revoke';
export interface SharingPolicy {
	shareEnabled: boolean;
	operatorEnabled: boolean;
	defaultHours: number;
	revision: number;
}
export interface SnapshotReview {
	confirmation: string;
	previousTitle: string | null;
	title: string | null;
	changes: {
		status: 'Added' | 'Changed' | 'Removed' | 'Unchanged';
		before: SharedChatMessage | null;
		after: SharedChatMessage | null;
	}[];
}

export interface Publication {
	snapshot?: { capturedAt: string; includeCanvas: boolean } | null;
	tenantHint?: string | null;
	policy: SharingPolicy;
	status: 'none' | 'disabled' | 'active' | 'expired';
	shareId: string | null;
	publicationId: string | null;
	serverTime: string;
	expiresAt: string | null;
}
