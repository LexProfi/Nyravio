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

function createMockClassList() {
	const classes = new Set<string>();
	return {
		add(...tokens: string[]) {
			tokens.forEach((t) => classes.add(t));
		},
		remove(...tokens: string[]) {
			tokens.forEach((t) => classes.delete(t));
		},
		contains(token: string) {
			return classes.has(token);
		},
		_classes: classes
	};
}

function createMockLocalStorage() {
	const store = new Map<string, string>();
	return {
		getItem(key: string) {
			return store.get(key) ?? null;
		},
		setItem(key: string, value: string) {
			store.set(key, value);
		},
		removeItem(key: string) {
			store.delete(key);
		},
		clear() {
			store.clear();
		},
		_store: store
	};
}

function createMockMatchMedia(matches: boolean) {
	const listeners: Array<(e: { matches: boolean }) => void> = [];
	return {
		mql: {
			matches,
			addEventListener(_event: string, cb: (e: { matches: boolean }) => void) {
				listeners.push(cb);
			}
		},
		listeners,
		fn() {
			return {
				matches,
				addEventListener(_event: string, cb: (e: { matches: boolean }) => void) {
					listeners.push(cb);
				}
			};
		}
	};
}

describe('themeStore', () => {
	let mockClassList: ReturnType<typeof createMockClassList>;
	let mockStorage: ReturnType<typeof createMockLocalStorage>;

	beforeEach(() => {
		vi.resetModules();
		vi.useFakeTimers();

		mockClassList = createMockClassList();
		mockStorage = createMockLocalStorage();

		vi.stubGlobal('localStorage', mockStorage);
		vi.stubGlobal('document', {
			documentElement: { classList: mockClassList },
			querySelector: () => null
		});

		const media = createMockMatchMedia(false);
		vi.stubGlobal('window', {
			matchMedia: media.fn
		});
	});

	afterEach(() => {
		vi.useRealTimers();
		vi.unstubAllGlobals();
	});

	it('default preference is system', async () => {
		const { themeStore } = await import('../store.svelte');
		expect(themeStore.preference).toBe('system');
	});

	it('default resolved theme is light when system is light', async () => {
		const media = createMockMatchMedia(false);
		vi.stubGlobal('window', { matchMedia: media.fn });

		const { themeStore } = await import('../store.svelte');
		expect(themeStore.resolved).toBe('light');
	});

	it('setTheme dark changes resolved to dark', async () => {
		const { themeStore } = await import('../store.svelte');
		themeStore.setTheme('dark');
		expect(themeStore.resolved).toBe('dark');
	});

	it('setTheme light changes resolved to light', async () => {
		const { themeStore } = await import('../store.svelte');
		themeStore.setTheme('dark');
		expect(themeStore.resolved).toBe('dark');

		themeStore.setTheme('light');
		expect(themeStore.resolved).toBe('light');
	});

	it('setTheme system uses system preference', async () => {
		const media = createMockMatchMedia(true);
		vi.stubGlobal('window', { matchMedia: media.fn });

		const { themeStore } = await import('../store.svelte');
		themeStore.initialize();
		themeStore.setTheme('system');
		expect(themeStore.preference).toBe('system');
		expect(themeStore.resolved).toBe('dark');
	});

	it('setTheme persists to localStorage', async () => {
		const { themeStore } = await import('../store.svelte');

		themeStore.setTheme('dark');
		expect(mockStorage.getItem('theme')).toBe('dark');

		themeStore.setTheme('light');
		expect(mockStorage.getItem('theme')).toBe('light');
	});

	it('setTheme system removes from localStorage', async () => {
		const { themeStore } = await import('../store.svelte');

		themeStore.setTheme('dark');
		expect(mockStorage.getItem('theme')).toBe('dark');

		themeStore.setTheme('system');
		expect(mockStorage.getItem('theme')).toBeNull();
	});

	it('initialize reads stored preference from localStorage', async () => {
		mockStorage.setItem('theme', 'dark');

		const { themeStore } = await import('../store.svelte');
		themeStore.initialize();

		expect(themeStore.preference).toBe('dark');
		expect(themeStore.resolved).toBe('dark');
	});
});
