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

import type { ChatMessage, ToolCallInfo } from './types.ts';

interface RawToolCall {
	id: string;
	type: string;
	function: { name: string; arguments: string };
}

function parseToolCallsJson(raw: unknown): RawToolCall[] {
	if (typeof raw !== 'string' || raw.length === 0) return [];
	try {
		const parsed: unknown = JSON.parse(raw);
		if (!Array.isArray(parsed)) return [];
		return parsed.filter(
			(item): item is RawToolCall =>
				item != null &&
				typeof item === 'object' &&
				typeof (item as RawToolCall).id === 'string' &&
				(item as RawToolCall).function != null &&
				typeof (item as RawToolCall).function.name === 'string'
		);
	} catch {
		return [];
	}
}

export function hydrateToolResults(messages: ChatMessage[]): ChatMessage[] {
	if (messages.length === 0) return messages;

	const toolResultMap = new Map<string, string>();
	for (const msg of messages) {
		if (msg.role === 'tool' && msg.toolCallId) {
			toolResultMap.set(msg.toolCallId, msg.content);
		}
	}

	const hasIntermediateAssistant = messages.some(
		(m) => m.role === 'assistant' && m.finishReason === 'tool_call'
	);

	if (toolResultMap.size === 0 && !hasIntermediateAssistant) {
		return messages.filter((m) => m.role !== 'tool');
	}

	const result: ChatMessage[] = [];
	let pendingToolCalls: ToolCallInfo[] = [];

	for (const msg of messages) {
		if (msg.role === 'tool') {
			continue;
		}

		if (msg.role === 'assistant' && msg.finishReason === 'tool_call' && msg.toolCalls != null) {
			const rawCalls = parseToolCallsJson(msg.toolCalls);
			for (let i = 0; i < rawCalls.length; i++) {
				const call = rawCalls[i];
				const hasResult = toolResultMap.has(call.id);
				pendingToolCalls.push({
					index: pendingToolCalls.length,
					id: call.id,
					name: call.function.name,
					arguments: call.function.arguments,
					status: hasResult ? 'completed' : 'failed',
					startedAt: Date.parse(msg.createdAt),
					completedAt: Date.parse(msg.createdAt),
					result: toolResultMap.get(call.id),
					error: hasResult ? undefined : 'Result not available'
				});
			}
			continue;
		}

		if (msg.role === 'assistant') {
			if (pendingToolCalls.length > 0) {
				result.push({
					...msg,
					toolCalls: [...pendingToolCalls]
				});
				pendingToolCalls = [];
			} else {
				result.push(msg);
			}
			continue;
		}

		if (pendingToolCalls.length > 0) {
			pendingToolCalls = [];
		}
		result.push(msg);
	}

	return result;
}
