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
import { restoreUsage, accumulateUsage, snapshotModel, switchWarning } from '../usage.ts';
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

it('restores lower bounds without adding cache or reasoning twice', () => {
	const data = {
		last: { promptTokens: 30 },
		totals: { promptTokens: 130, completionTokens: 40, cacheReadTokens: 20, reasoningTokens: 10 },
		callIndex: 1,
		missing: ['OUTPUT']
	};
	const usage = restoreUsage(data)!;
	expect(usage.reportedTokens).toBe(170);
	expect(usage.totalTokens).toBeUndefined();
	expect(usage.partial?.completionTokens).toBe(true);
	expect(accumulateUsage(usage, { completionTokens: 8 }, 1)).toBe(usage);
	expect(restoreUsage({ ...data, interrupted: true })?.promptTokens).toBeUndefined();
});
it('keeps unknown, zero, missing rounds and final occupancy separate', () => {
	for (const [last, expected] of [
		[{}, undefined],
		[{ promptTokens: 0, completionTokens: 0 }, 0],
		[{ completionTokens: 20 }, 20],
		[{ promptTokens: 40 }, 40]
	] as const) {
		expect(restoreUsage({ last, totals: last, missing: [] })?.reportedTokens).toBe(expected);
	}
	const result = restoreUsage({
		last: { promptTokens: 20, completionTokens: 10 },
		totals: { promptTokens: 100, completionTokens: 40 },
		missing: ['INPUT', 'OUTPUT']
	});
	expect(result?.totalTokens).toBe(30);
	expect(result?.reportedTokens).toBe(140);
	expect(result?.partial?.promptTokens).toBe(true);
	expect(restoreUsage(undefined)).toBeUndefined();
});

it('warns only for the confirmed last input after an interrupted turn', () => {
	const previous = snapshotModel([wide], 'w');
	const snapshot = {
		last: { promptTokens: 8000, completionTokens: 5 },
		totals: { promptTokens: 16000, completionTokens: 55 },
		missing: [],
		interrupted: true,
		lastInputConfirmed: true
	};
	const usage = restoreUsage(snapshot)!;
	expect(usage.totalTokens).toBeUndefined();
	expect(usage.completionTokens).toBeUndefined();
	expect(usage.reportedTokens).toBe(16055);
	expect(switchWarning(small, previous, usage, [], false)).toContain('exceed capacity');
	for (const other of [
		{ ...snapshot, lastInputConfirmed: false },
		{ ...snapshot, last: { promptTokens: 100 } },
		{ ...snapshot, last: {} }
	]) {
		expect(switchWarning(small, previous, restoreUsage(other)!, [], false)).not.toContain('exceed');
	}
});
