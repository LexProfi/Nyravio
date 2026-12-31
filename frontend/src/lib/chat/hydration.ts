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

import { restoreUsage } from './usage.ts';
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

	for (const [position, raw] of messages.entries()) {
		let msg = raw;
		if (raw.role === 'assistant' && raw.metadata && !raw.edited) {
			try {
				const meta = JSON.parse(raw.metadata);
				const trace = meta?.provenance;
				const usage = restoreUsage(meta?.usage);
				if (usage) msg = { ...msg, usage };
				if (
					Array.isArray(trace?.web) &&
					Array.isArray(trace.rounds) &&
					Array.isArray(trace.activity)
				)
					msg = { ...msg, provenance: trace };
			} catch {
				/* Older messages may have unrelated metadata. */
			}
		}
		if (msg.role === 'tool') {
			continue;
		}

		if (msg.role === 'assistant' && msg.finishReason === 'tool_call' && msg.toolCalls != null) {
			// Providers may reuse call IDs in later turns. Results belong only
			// to the contiguous tool messages following this assistant call.
			const toolResultMap = new Map<string, ChatMessage>();
			for (let next = position + 1; messages[next]?.role === 'tool'; next++) {
				const tool = messages[next];
				if (tool.toolCallId) toolResultMap.set(tool.toolCallId, tool);
			}
			const rawCalls = parseToolCallsJson(msg.toolCalls);
			for (let i = 0; i < rawCalls.length; i++) {
				const call = rawCalls[i];
				const tool = toolResultMap.get(call.id);
				pendingToolCalls.push({
					index: pendingToolCalls.length,
					id: call.id,
					name: call.function.name,
					arguments: call.function.arguments,
					status:
						tool &&
						tool.finishReason !== 'error' &&
						!memoryOutcome({ name: call.function.name, result: tool?.content })?.failure
							? 'completed'
							: 'failed',
					startedAt: Date.parse(msg.createdAt),
					// Legacy timestamps describe persistence, not elapsed execution.
					result: tool?.content,
					error: tool ? undefined : 'Result not available'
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
