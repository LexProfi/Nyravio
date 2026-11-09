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
 * Merge a streamed tool call fragment without losing an id/name that arrives
 * after its arguments. Both initial generation and regeneration use this.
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
    const existingIndex = calls.findIndex((call) => call.index === index);
    if (existingIndex < 0) {
        return [...calls, {
            index,
            id: id || `tc-${index}`,
            name: name || 'unknown',
            arguments: argumentsFragment ?? '',
            status: 'running',
            startedAt
        }];
    }
    return calls.map((call, position) => position === existingIndex
        ? {
            ...call,
            id: id || call.id,
            name: name || call.name,
            arguments: call.arguments + (argumentsFragment ?? ''),
            status: call.status === 'pending' ? 'running' : call.status
        }
        : call);
}
