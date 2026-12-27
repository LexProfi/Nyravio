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

import type { UsageCounters, UsageInfo } from './types.ts';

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
