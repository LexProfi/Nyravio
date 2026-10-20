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

const TIMESTAMP_KEY = 'nyravio:timestamp-format';
const SIDEBAR_KEY = 'nyravio:sidebar-default';

describe('displaySettingsStore', () => {
	let store: typeof import('../displaySettings.svelte').displaySettingsStore;

	beforeEach(async () => {
		vi.resetModules();
		localStorage.clear();
		const mod = await import('../displaySettings.svelte');
		store = mod.displaySettingsStore;
	});

	afterEach(() => {
		vi.unstubAllGlobals();
	});

	it('has default timestampFormat of "relative"', () => {
		expect(store.timestampFormat).toBe('relative');
	});

	it('has default sidebarDefault of "expanded"', () => {
		expect(store.sidebarDefault).toBe('expanded');
	});

	it('setTimestampFormat updates value and persists to localStorage', () => {
		store.initialize();
		store.setTimestampFormat('absolute');
		expect(store.timestampFormat).toBe('absolute');
		expect(localStorage.getItem(TIMESTAMP_KEY)).toBe('absolute');
	});

	it('setSidebarDefault updates value and persists to localStorage', () => {
		store.initialize();
		store.setSidebarDefault('collapsed');
		expect(store.sidebarDefault).toBe('collapsed');
		expect(localStorage.getItem(SIDEBAR_KEY)).toBe('collapsed');
	});

	it('initialize reads stored timestamp format from localStorage', async () => {
		localStorage.setItem(TIMESTAMP_KEY, 'absolute');
		vi.resetModules();
		const mod = await import('../displaySettings.svelte');
		mod.displaySettingsStore.initialize();
		expect(mod.displaySettingsStore.timestampFormat).toBe('absolute');
	});

	it('initialize reads stored sidebar default from localStorage', async () => {
		localStorage.setItem(SIDEBAR_KEY, 'collapsed');
		vi.resetModules();
		const mod = await import('../displaySettings.svelte');
		mod.displaySettingsStore.initialize();
		expect(mod.displaySettingsStore.sidebarDefault).toBe('collapsed');
	});

	it('initialize ignores invalid localStorage values', async () => {
		localStorage.setItem(TIMESTAMP_KEY, 'invalid');
		localStorage.setItem(SIDEBAR_KEY, 'bogus');
		vi.resetModules();
		const mod = await import('../displaySettings.svelte');
		mod.displaySettingsStore.initialize();
		expect(mod.displaySettingsStore.timestampFormat).toBe('relative');
		expect(mod.displaySettingsStore.sidebarDefault).toBe('expanded');
	});

	it('clearOnLogout resets to defaults and removes localStorage keys', () => {
		store.initialize();
		store.setTimestampFormat('absolute');
		store.setSidebarDefault('collapsed');
		store.clearOnLogout();
		expect(store.timestampFormat).toBe('relative');
		expect(store.sidebarDefault).toBe('expanded');
		expect(localStorage.getItem(TIMESTAMP_KEY)).toBeNull();
		expect(localStorage.getItem(SIDEBAR_KEY)).toBeNull();
	});

	it('initialize is idempotent', () => {
		localStorage.setItem(TIMESTAMP_KEY, 'absolute');
		store.initialize();
		expect(store.timestampFormat).toBe('absolute');
		store.setTimestampFormat('relative');
		store.initialize();
		expect(store.timestampFormat).toBe('relative');
	});
});
