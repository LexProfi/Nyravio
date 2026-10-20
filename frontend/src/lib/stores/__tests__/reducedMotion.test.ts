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

import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';

const STORAGE_KEY = 'nyravio:reduced-motion';
const DATA_ATTR = 'data-reduced-motion';

type Listener = (e: { matches: boolean }) => void;

function createMotionMql(matches: boolean) {
	let handler: Listener | null = null;
	const mql = {
		matches,
		addEventListener: vi.fn((_event: string, fn: Listener) => {
			handler = fn;
		}),
		removeEventListener: vi.fn()
	};
	return {
		mql,
		fire(newMatches: boolean) {
			mql.matches = newMatches;
			handler?.({ matches: newMatches });
		}
	};
}

function stubMatchMedia(matches: boolean) {
	const ctx = createMotionMql(matches);
	const mock = vi.fn().mockReturnValue(ctx.mql);
	vi.stubGlobal('matchMedia', mock);
	if (typeof globalThis.window === 'undefined') {
		vi.stubGlobal('window', { matchMedia: mock });
	}
	return ctx;
}

describe('reducedMotionStore', () => {
	beforeEach(() => {
		vi.resetModules();
		localStorage.clear();
		document.documentElement.removeAttribute(DATA_ATTR);
	});

	afterEach(() => {
		document.documentElement.removeAttribute(DATA_ATTR);
		vi.unstubAllGlobals();
	});

	it('defaults to preference "auto" and active false when OS does not prefer', async () => {
		stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		expect(reducedMotionStore.preference).toBe('auto');
		expect(reducedMotionStore.active).toBe(false);
	});

	it('defaults to active true when OS prefers reduced motion and preference is auto', async () => {
		stubMatchMedia(true);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		expect(reducedMotionStore.active).toBe(true);
		expect(reducedMotionStore.osPrefers).toBe(true);
	});

	it('setPreference to "reduce" forces active true regardless of OS', async () => {
		stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		reducedMotionStore.setPreference('reduce');
		expect(reducedMotionStore.active).toBe(true);
		expect(reducedMotionStore.preference).toBe('reduce');
	});

	it('setPreference to "no-preference" forces active false regardless of OS', async () => {
		stubMatchMedia(true);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		reducedMotionStore.setPreference('no-preference');
		expect(reducedMotionStore.active).toBe(false);
	});

	it('persists user preference to localStorage', async () => {
		stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		reducedMotionStore.setPreference('reduce');
		expect(localStorage.getItem(STORAGE_KEY)).toBe('reduce');
	});

	it('setPreference to "auto" removes localStorage key', async () => {
		stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		reducedMotionStore.setPreference('reduce');
		reducedMotionStore.setPreference('auto');
		expect(localStorage.getItem(STORAGE_KEY)).toBeNull();
	});

	it('initialize reads stored preference from localStorage', async () => {
		localStorage.setItem(STORAGE_KEY, 'reduce');
		stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		expect(reducedMotionStore.preference).toBe('reduce');
		expect(reducedMotionStore.active).toBe(true);
	});

	it('initialize ignores invalid localStorage values', async () => {
		localStorage.setItem(STORAGE_KEY, 'invalid');
		stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		expect(reducedMotionStore.preference).toBe('auto');
	});

	it('sets data-reduced-motion attribute when preference is "reduce"', async () => {
		stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		reducedMotionStore.setPreference('reduce');
		expect(document.documentElement.getAttribute(DATA_ATTR)).toBe('true');
	});

	it('removes data-reduced-motion attribute when preference is "auto"', async () => {
		stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		reducedMotionStore.setPreference('reduce');
		expect(document.documentElement.getAttribute(DATA_ATTR)).toBe('true');
		reducedMotionStore.setPreference('auto');
		expect(document.documentElement.hasAttribute(DATA_ATTR)).toBe(false);
	});

	it('sets data-reduced-motion="false" when preference is "no-preference"', async () => {
		stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		reducedMotionStore.setPreference('no-preference');
		expect(document.documentElement.getAttribute(DATA_ATTR)).toBe('false');
	});

	it('does not set data-attribute when OS prefers reduced motion but user is on auto', async () => {
		stubMatchMedia(true);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		expect(reducedMotionStore.active).toBe(true);
		expect(document.documentElement.hasAttribute(DATA_ATTR)).toBe(false);
	});

	it('responds to OS preference changes when in auto mode', async () => {
		const ctx = stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		expect(reducedMotionStore.active).toBe(false);
		expect(reducedMotionStore.osPrefers).toBe(false);
		ctx.fire(true);
		expect(reducedMotionStore.osPrefers).toBe(true);
		expect(reducedMotionStore.active).toBe(true);
	});

	it('OS preference change does not override explicit user preference', async () => {
		const ctx = stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		reducedMotionStore.setPreference('no-preference');
		ctx.fire(true);
		expect(reducedMotionStore.osPrefers).toBe(true);
		expect(reducedMotionStore.active).toBe(false);
	});

	it('clearOnLogout resets to defaults', async () => {
		stubMatchMedia(false);
		const { reducedMotionStore } = await import('../reducedMotion.svelte');
		reducedMotionStore.initialize();
		reducedMotionStore.setPreference('reduce');
		reducedMotionStore.clearOnLogout();
		expect(reducedMotionStore.preference).toBe('auto');
		expect(localStorage.getItem(STORAGE_KEY)).toBeNull();
		expect(document.documentElement.hasAttribute(DATA_ATTR)).toBe(false);
	});
});
