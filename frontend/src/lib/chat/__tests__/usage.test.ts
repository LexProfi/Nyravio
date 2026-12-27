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
import { expect, it } from 'vitest';
import { accumulateUsage, snapshotModel, switchWarning } from '../usage.ts';
import type { ModelInfo } from '#lib/model/types.ts';
import type { ChatMessage } from '../types.ts';

const wide = {
	id: 'w',
	displayName: 'Wide',
	contextWindow: 256000,
	effectiveWindow: 128000,
	capabilities: 'CHAT,VISION_INPUT,FUNCTION_CALLING'
} as ModelInfo;
const small = {
	id: 's',
	displayName: 'Small',
	contextWindow: 8000,
	automaticReserve: 2000,
	capabilities: 'CHAT'
} as ModelInfo;

it('uses the dispatched capacity and preserves explicit unknown capacity', () => {
	const captured = snapshotModel([wide], 'w');
	expect(captured?.window).toBe(128000);
	expect(snapshotModel([wide], 'w', 64000)?.window).toBe(64000);
	expect(snapshotModel([wide], 'w', null)?.window).toBeNull();
	expect(snapshotModel([wide], 'unknown')?.window).toBeNull();
	expect(snapshotModel([wide])).toBeNull();
});

it('compares input to usable space without treating cumulative counters as history', () => {
	const large = snapshotModel([wide], 'w');
	const prior = accumulateUsage(null, { promptTokens: 8000, completionTokens: 1000 });
	const latest = accumulateUsage(prior, { completionTokens: 400 });
	const images = [{ attachments: [{ contentType: 'image/png' }] }] as ChatMessage[];
	expect(switchWarning(small, large, prior, images, true)).toContain('exceed capacity');
	expect(switchWarning(small, large, latest, images, true)).toContain('attached images');
	expect(switchWarning(small, large, latest, images, true)).toContain('Tools used');
	expect(switchWarning(small, large, latest, [], false)).not.toContain('exceed');
	expect(switchWarning(wide, snapshotModel([small], 's'), null, images, true)).toBe('');
	expect(switchWarning({ ...small, contextWindow: null }, large, prior, [], false)).toBe('');
	expect(switchWarning(small, large, { promptTokens: 5400 }, [], false)).toContain('90%');
});

it('compares the final call of a tool chain only when the route or capacity changes', () => {
	const prior = snapshotModel([wide], 'w');
	const first = accumulateUsage(null, { promptTokens: 10000 }, 0);
	const last = accumulateUsage(first, { promptTokens: 1000 }, 1);
	expect(switchWarning(small, prior, last, [], true)).toContain('Tools used');
	expect(switchWarning(small, prior, last, [], true)).not.toContain('exceed');
	expect(switchWarning(small, snapshotModel([small], 's'), first, [], false)).toBe('');
	expect(switchWarning(small, snapshotModel([small], 's', 128000), first, [], false)).toContain(
		'exceed capacity'
	);
});
