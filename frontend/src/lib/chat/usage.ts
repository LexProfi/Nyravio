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

import type { ModelInfo } from '#lib/model/types.ts';
import type { ChatMessage, UsageCounters, UsageInfo } from './types.ts';

const counters = [
	'promptTokens',
	'completionTokens',
	'reasoningTokens',
	'cacheReadTokens',
	'cacheWriteTokens'
] as const;

/** Input and output already include the provider's cache and reasoning contributions. */
export function accumulateUsage(
	previous: UsageInfo | null,
	current: UsageCounters,
	callIndex?: number
): UsageInfo {
	if (
		callIndex !== undefined &&
		previous?.callIndex !== undefined &&
		callIndex <= previous.callIndex
	)
		return previous;
	const totals = { ...previous?.totals };
	const partial = { ...previous?.partial };
	const gap = callIndex !== undefined && callIndex > (previous?.callIndex ?? -1) + 1;
	for (const key of counters) {
		const count = current[key];
		if (count == null || gap) partial[key] = true;
		if (count != null) totals[key] = (totals[key] ?? 0) + count;
	}
	const { promptTokens, completionTokens } = current;
	return {
		...current,
		callIndex,
		totals,
		partial,
		totalTokens:
			promptTokens == null || completionTokens == null
				? undefined
				: promptTokens + completionTokens,
		reportedTokens:
			totals.promptTokens == null && totals.completionTokens == null
				? undefined
				: (totals.promptTokens ?? 0) + (totals.completionTokens ?? 0)
	};
}

/** The last call measures window occupancy. Totals cover the entire attempt. */
export function restoreUsage(value: unknown): UsageInfo | undefined {
	if (!value || typeof value !== 'object') return;
	const raw = value as {
		last?: UsageCounters;
		totals?: UsageCounters;
		missing?: string[];
		interrupted?: boolean;
		lastInputConfirmed?: boolean;
		callIndex?: number;
		modelId?: string;
		window?: number;
	};
	if (!raw.last || !raw.totals || !Array.isArray(raw.missing)) return;
	const names = ['INPUT', 'OUTPUT', 'REASONING', 'CACHE_READ', 'CACHE_WRITE'];
	const totals: UsageCounters = {},
		last: UsageCounters = {},
		partial: UsageInfo['partial'] = {};
	for (const [i, key] of counters.entries()) {
		const sum = raw.totals[key],
			count = raw.last[key];
		if (sum != null) {
			if (!Number.isSafeInteger(sum) || sum < 0) return;
			totals[key] = sum;
		}
		if (count != null) {
			if (!Number.isSafeInteger(count) || count < 0 || sum == null || sum < count) return;
			// Older interrupted snapshots can describe an earlier tool round.
			if (!raw.interrupted || (key === 'promptTokens' && raw.lastInputConfirmed === true))
				last[key] = count;
		}
		if (raw.interrupted || count == null || raw.missing.includes(names[i])) partial[key] = true;
	}
	return {
		...last,
		totals,
		partial,
		callIndex: raw.callIndex ?? undefined,
		modelId: raw.modelId ?? undefined,
		window: raw.window ?? null,
		totalTokens:
			last.promptTokens == null || last.completionTokens == null
				? undefined
				: last.promptTokens + last.completionTokens,
		reportedTokens:
			totals.promptTokens == null && totals.completionTokens == null
				? undefined
				: (totals.promptTokens ?? 0) + (totals.completionTokens ?? 0)
	};
}

export interface UsageModel {
	id: string;
	name: string;
	window: number | null;
}

export function snapshotModel(
	models: ModelInfo[],
	id?: string,
	window?: number | null
): UsageModel | null {
	if (!id) return null;
	const model = models.find((m) => m.id === id);
	return {
		id,
		name: model?.displayName ?? id,
		window: window === undefined ? (model?.effectiveWindow ?? model?.contextWindow ?? null) : window
	};
}

/** Compare like-for-like prior input only. A future assembly can omit or compress history. */
export function switchWarning(
	target: ModelInfo,
	previous: UsageModel | null,
	usage: UsageInfo | null,
	messages: ChatMessage[],
	toolsUsed: boolean
) {
	const warnings: string[] = [];
	const capacity = target.effectiveWindow ?? target.contextWindow;
	if (previous?.id === target.id && previous.window === capacity) return '';
	if (capacity && capacity > 0) {
		const reserve = target.automaticReserve;
		const room = Math.max(0, capacity - (reserve ?? 0));
		if (previous?.window && capacity < previous.window)
			warnings.push('Smaller context window (' + capacity.toLocaleString() + ' tokens).');
		if (room === 0) warnings.push('The response reserve leaves no room for input.');
		else if (usage?.promptTokens != null && usage.promptTokens >= room * 0.9) {
			const scope =
				reserve != null
					? 'after reserving ' + reserve.toLocaleString() + ' tokens for output'
					: 'before reserving output';
			warnings.push(
				usage.promptTokens > room
					? 'The previous input would exceed capacity ' + scope + '. Some history may be excluded.'
					: 'The previous input would use at least 90% of capacity ' + scope + '.'
			);
		}
	}
	const capabilities = target.capabilities.split(',').map((c) => c.trim());
	if (
		target.capabilities &&
		!capabilities.includes('FUNCTION_CALLING') &&
		(toolsUsed || messages.some((m) => m.toolCalls?.length))
	)
		warnings.push('Tools used in this chat are unavailable.');
	if (
		target.capabilities &&
		!capabilities.includes('VISION_INPUT') &&
		messages.some((m) => m.attachments?.some((a) => a.contentType?.startsWith('image/')))
	)
		warnings.push('This model cannot process the attached images.');
	return warnings.join(' ');
}
