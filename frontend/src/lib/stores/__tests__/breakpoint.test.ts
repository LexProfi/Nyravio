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

import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';

const THRESHOLDS = {
	regular: '(min-width: 768px)',
	expanded: '(min-width: 1024px)',
	wide: '(min-width: 1440px)'
};

type Listener = (...args: unknown[]) => void;

function createMatchMedia(matches: Record<string, boolean>) {
	const listeners = new Map<string, Listener[]>();
	const results: Record<string, { matches: boolean; media: string }> = {};

	const mock = vi.fn((query: string) => {
		const mql = {
			matches: matches[query] ?? false,
			media: query,
			addEventListener: vi.fn((_: string, fn: Listener) => {
				if (!listeners.has(query)) listeners.set(query, []);
				listeners.get(query)!.push(fn);
			}),
			removeEventListener: vi.fn()
		};
		results[query] = mql;
		return mql;
	});

	return { mock, listeners, results };
}

function stubWindow(matchMediaMock: ReturnType<typeof vi.fn>) {
	vi.stubGlobal('matchMedia', matchMediaMock);
	if (typeof globalThis.window === 'undefined') {
		vi.stubGlobal('window', { matchMedia: matchMediaMock });
	} else {
		vi.stubGlobal('window', { ...globalThis.window, matchMedia: matchMediaMock });
	}
}

describe('breakpointStore', () => {
	beforeEach(() => {
		vi.resetModules();
	});

	afterEach(() => {
		vi.unstubAllGlobals();
	});

	it('defaults to compact before initialization', async () => {
		const { breakpointStore } = await import('../breakpoint.svelte');
		expect(breakpointStore.current).toBe('compact');
	});

	it('resolves compact when all queries are false', async () => {
		const { mock } = createMatchMedia({
			[THRESHOLDS.regular]: false,
			[THRESHOLDS.expanded]: false,
			[THRESHOLDS.wide]: false
		});
		stubWindow(mock);

		const { breakpointStore } = await import('../breakpoint.svelte');
		breakpointStore.initialize();

		expect(breakpointStore.current).toBe('compact');
	});

	it('resolves regular when only regular matches', async () => {
		const { mock } = createMatchMedia({
			[THRESHOLDS.regular]: true,
			[THRESHOLDS.expanded]: false,
			[THRESHOLDS.wide]: false
		});
		stubWindow(mock);

		const { breakpointStore } = await import('../breakpoint.svelte');
		breakpointStore.initialize();

		expect(breakpointStore.current).toBe('regular');
	});

	it('resolves expanded when expanded matches', async () => {
		const { mock } = createMatchMedia({
			[THRESHOLDS.regular]: true,
			[THRESHOLDS.expanded]: true,
			[THRESHOLDS.wide]: false
		});
		stubWindow(mock);

		const { breakpointStore } = await import('../breakpoint.svelte');
		breakpointStore.initialize();

		expect(breakpointStore.current).toBe('expanded');
	});

	it('resolves wide when wide matches', async () => {
		const { mock } = createMatchMedia({
			[THRESHOLDS.regular]: true,
			[THRESHOLDS.expanded]: true,
			[THRESHOLDS.wide]: true
		});
		stubWindow(mock);

		const { breakpointStore } = await import('../breakpoint.svelte');
		breakpointStore.initialize();

		expect(breakpointStore.current).toBe('wide');
	});

	it('hasPersistentSidebar is true for expanded', async () => {
		const { mock } = createMatchMedia({
			[THRESHOLDS.regular]: true,
			[THRESHOLDS.expanded]: true,
			[THRESHOLDS.wide]: false
		});
		stubWindow(mock);

		const { breakpointStore } = await import('../breakpoint.svelte');
		breakpointStore.initialize();

		expect(breakpointStore.hasPersistentSidebar).toBe(true);
	});

	it('hasPersistentSidebar is true for wide', async () => {
		const { mock } = createMatchMedia({
			[THRESHOLDS.regular]: true,
			[THRESHOLDS.expanded]: true,
			[THRESHOLDS.wide]: true
		});
		stubWindow(mock);

		const { breakpointStore } = await import('../breakpoint.svelte');
		breakpointStore.initialize();

		expect(breakpointStore.hasPersistentSidebar).toBe(true);
	});

	it('hasPersistentSidebar is false for compact', async () => {
		const { mock } = createMatchMedia({
			[THRESHOLDS.regular]: false,
			[THRESHOLDS.expanded]: false,
			[THRESHOLDS.wide]: false
		});
		stubWindow(mock);

		const { breakpointStore } = await import('../breakpoint.svelte');
		breakpointStore.initialize();

		expect(breakpointStore.hasPersistentSidebar).toBe(false);
	});

	it('isCompact is true only for compact breakpoint', async () => {
		const { mock } = createMatchMedia({
			[THRESHOLDS.regular]: false,
			[THRESHOLDS.expanded]: false,
			[THRESHOLDS.wide]: false
		});
		stubWindow(mock);

		const { breakpointStore } = await import('../breakpoint.svelte');
		breakpointStore.initialize();

		expect(breakpointStore.isCompact).toBe(true);
		expect(breakpointStore.isRegular).toBe(false);
		expect(breakpointStore.isExpanded).toBe(false);
		expect(breakpointStore.isWide).toBe(false);
	});

	it('updates breakpoint when MediaQueryList fires change', async () => {
		const { mock, results } = createMatchMedia({
			[THRESHOLDS.regular]: false,
			[THRESHOLDS.expanded]: false,
			[THRESHOLDS.wide]: false
		});
		stubWindow(mock);

		const { breakpointStore } = await import('../breakpoint.svelte');
		breakpointStore.initialize();
		expect(breakpointStore.current).toBe('compact');

		results[THRESHOLDS.regular].matches = true;
		const listeners = mock.mock.results[0].value.addEventListener.mock.calls;
		const changeHandler = listeners.find((c: unknown[]) => c[0] === 'change')?.[1];
		if (changeHandler) changeHandler();

		expect(breakpointStore.current).toBe('regular');
	});
});
