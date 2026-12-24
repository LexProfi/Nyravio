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

import { memoryOutcome } from '#lib/memory/outcome.ts';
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

	const result: ChatMessage[] = [];
	let pendingToolCalls: ToolCallInfo[] = [];

	for (const [position, msg] of messages.entries()) {
		if (msg.role === 'tool') {
			continue;
		}

		if (msg.role === 'assistant' && msg.finishReason === 'tool_call' && msg.toolCalls != null) {
			// Providers may reuse call IDs in later turns. Results belong only
			// to the contiguous tool messages following this assistant call.
			const toolResultMap = new Map<string, string>();
			for (let next = position + 1; messages[next]?.role === 'tool'; next++) {
				const tool = messages[next];
				if (tool.toolCallId) toolResultMap.set(tool.toolCallId, tool.content);
			}
			const rawCalls = parseToolCallsJson(msg.toolCalls);
			for (let i = 0; i < rawCalls.length; i++) {
				const call = rawCalls[i];
				const hasResult = toolResultMap.has(call.id);
				pendingToolCalls.push({
					index: pendingToolCalls.length,
					id: call.id,
					name: call.function.name,
					arguments: call.function.arguments,
					status:
						hasResult &&
						!memoryOutcome({ name: call.function.name, result: toolResultMap.get(call.id) })
							?.failure
							? 'completed'
							: 'failed',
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
