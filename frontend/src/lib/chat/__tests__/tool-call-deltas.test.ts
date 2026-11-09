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

import { describe, expect, it } from 'vitest';
import { mergeToolCallDelta } from '../tool-call-deltas.ts';

describe('mergeToolCallDelta', () => {
    it('resolves late tool IDs and names while preserving early arguments', () => {
        const early = mergeToolCallDelta([], 0, undefined, undefined, '{"q":', 100);
        expect(early[0]).toMatchObject({ id: 'tc-0', name: 'unknown', arguments: '{"q":' });

        const complete = mergeToolCallDelta(early, 0, 'call_42', 'search', '"hello"}', 200);
        expect(complete).toHaveLength(1);
        expect(complete[0]).toMatchObject({
            index: 0, id: 'call_42', name: 'search',
            arguments: '{"q":"hello"}', startedAt: 100
        });
        expect(early[0].id).toBe('tc-0'); // input remains immutable
    });

    it('does not conflate parallel tools with different indices', () => {
        const first = mergeToolCallDelta([], 0, 'first', 'search', '{"q":', 100);
        const second = mergeToolCallDelta(first, 1, 'second', 'calculate', '2+', 101);
        const final = mergeToolCallDelta(second, 0, undefined, undefined, '"x"}', 102);
        expect(final).toHaveLength(2);
        expect(final[0].arguments).toBe('{"q":"x"}');
        expect(final[1].arguments).toBe('2+');
    });

    it('preserves terminal statuses when a late metadata fragment arrives', () => {
        const prior = mergeToolCallDelta([], 0, 'call', 'tool', '{}', 100);
        const completed = [{ ...prior[0], status: 'completed' as const, result: 'ok' }];
        const updated = mergeToolCallDelta(completed, 0, 'call', 'tool', undefined, 200);
        expect(updated[0].status).toBe('completed');
        expect(updated[0].result).toBe('ok');
    });

    it('ignores negative or fractional indices', () => {
        expect(mergeToolCallDelta([], -1, 'bad', 'tool')).toEqual([]);
        expect(mergeToolCallDelta([], 1.5, 'bad', 'tool')).toEqual([]);
    });
});
