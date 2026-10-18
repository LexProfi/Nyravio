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
	id: string;
	title: string | null;
	createdAt: string;
	updatedAt: string;
	archived: boolean;
}

export interface ChatMessage {
	id: string;
	threadId: string;
	role: 'user' | 'assistant' | 'system' | 'tool';
	content: string;
	createdAt: string;
	thinkingContent?: string;
}

export interface CompletionRequest {
	model?: string;
	messages: Array<{ role: string; content: string }>;
	stream: true;
	chat_id?: string;
}

export interface StreamDelta {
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
	id?: string;
	object?: string;
	model?: string;
	choices?: Array<{
		delta: StreamDelta;
		index: number;
		finish_reason?: string | null;
	}>;
	usage?: {
		prompt_tokens: number;
		completion_tokens: number;
		reasoning_tokens?: number;
	};
	error?: { message: string; type: string };
	status?: { id: string; label: string; phase: string };
}

export interface PageResponse<T> {
	content: T[];
	totalElements: number;
	totalPages: number;
	number: number;
	size: number;
}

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
