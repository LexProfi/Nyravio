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

import type { ToolCallInfo } from './types.ts';

/**
 * Reconcile fragments from one streaming tool-call index. Providers may send
 * id/name after their first argument fragment, so neither should be immutable.
 */
export function mergeToolCallDelta(
	calls: readonly ToolCallInfo[],
	index: number,
	id?: string,
	name?: string,
	argumentsFragment?: string,
	startedAt = Date.now()
): ToolCallInfo[] {
	if (!Number.isSafeInteger(index) || index < 0) {
		return [...calls];
	}

	const updated = [...calls];
	const at = updated.findLastIndex(
		(call) => call.index === index && call.status !== 'completed' && call.status !== 'failed'
	);
	if (at === -1) {
		updated.push({
			index,
			id: id || `tc-${index}`,
			name: name || 'unknown',
			arguments: argumentsFragment ?? '',
			status: 'running',
			startedAt
		});
		return updated;
	}

	const original = updated[at];
	updated[at] = {
		...original,
		id: id || original.id,
		name: name || original.name,
		arguments: original.arguments + (argumentsFragment ?? ''),
		status: original.status === 'pending' ? 'running' : original.status
	};
	return updated;
}
