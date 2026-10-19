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

import { describe, it, expect, beforeEach, vi } from 'vitest';

beforeEach(() => {
	vi.resetModules();
});

describe('scrollPositionStore', () => {
	it('returns null for unknown thread', async () => {
		const { scrollPositionStore } = await import('../scrollPosition.svelte');
		expect(scrollPositionStore.restore('nonexistent')).toBeNull();
	});

	it('saves and restores scroll position', async () => {
		const { scrollPositionStore } = await import('../scrollPosition.svelte');
		scrollPositionStore.save('t1', 150, false);
		const result = scrollPositionStore.restore('t1');
		expect(result).toEqual({ scrollTop: 150, wasAtBottom: false });
	});

	it('overwrites previous position on save', async () => {
		const { scrollPositionStore } = await import('../scrollPosition.svelte');
		scrollPositionStore.save('t1', 100, true);
		scrollPositionStore.save('t1', 300, false);
		const result = scrollPositionStore.restore('t1');
		expect(result).toEqual({ scrollTop: 300, wasAtBottom: false });
	});

	it('stores positions for multiple threads independently', async () => {
		const { scrollPositionStore } = await import('../scrollPosition.svelte');
		scrollPositionStore.save('t1', 100, true);
		scrollPositionStore.save('t2', 500, false);
		expect(scrollPositionStore.restore('t1')).toEqual({ scrollTop: 100, wasAtBottom: true });
		expect(scrollPositionStore.restore('t2')).toEqual({ scrollTop: 500, wasAtBottom: false });
	});

	it('clears a single thread position', async () => {
		const { scrollPositionStore } = await import('../scrollPosition.svelte');
		scrollPositionStore.save('t1', 100, true);
		scrollPositionStore.save('t2', 200, false);
		scrollPositionStore.clear('t1');
		expect(scrollPositionStore.restore('t1')).toBeNull();
		expect(scrollPositionStore.restore('t2')).not.toBeNull();
	});

	it('clearAll removes all positions', async () => {
		const { scrollPositionStore } = await import('../scrollPosition.svelte');
		scrollPositionStore.save('t1', 100, true);
		scrollPositionStore.save('t2', 200, false);
		scrollPositionStore.clearAll();
		expect(scrollPositionStore.restore('t1')).toBeNull();
		expect(scrollPositionStore.restore('t2')).toBeNull();
	});

	it('saves wasAtBottom=true correctly', async () => {
		const { scrollPositionStore } = await import('../scrollPosition.svelte');
		scrollPositionStore.save('t1', 0, true);
		expect(scrollPositionStore.restore('t1')?.wasAtBottom).toBe(true);
	});

	it('clear on nonexistent thread does not throw', async () => {
		const { scrollPositionStore } = await import('../scrollPosition.svelte');
		expect(() => scrollPositionStore.clear('nonexistent')).not.toThrow();
	});
});
