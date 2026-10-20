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

const STORAGE_KEY = 'nyravio:font-scale';

describe('fontScaleStore', () => {
	let store: typeof import('../fontScale.svelte').fontScaleStore;

	beforeEach(async () => {
		vi.resetModules();
		localStorage.clear();
		document.documentElement.style.removeProperty('font-size');
		const mod = await import('../fontScale.svelte');
		store = mod.fontScaleStore;
	});

	afterEach(() => {
		document.documentElement.style.removeProperty('font-size');
		vi.unstubAllGlobals();
	});

	it('has default scale of "medium"', () => {
		expect(store.scale).toBe('medium');
	});

	it('has default factor of 1.0', () => {
		expect(store.factor).toBe(1.0);
	});

	it('setScale changes scale and persists to localStorage', () => {
		store.initialize();
		store.setScale('large');
		expect(store.scale).toBe('large');
		expect(localStorage.getItem(STORAGE_KEY)).toBe('large');
	});

	it('setScale to "medium" removes inline font-size', () => {
		store.initialize();
		store.setScale('large');
		expect(document.documentElement.style.fontSize).toBe('125%');
		store.setScale('medium');
		expect(document.documentElement.style.fontSize).toBe('');
	});

	it('setScale to "small" applies 87.5%', () => {
		store.initialize();
		store.setScale('small');
		expect(document.documentElement.style.fontSize).toBe('87.5%');
	});

	it('setScale to "large" applies 125%', () => {
		store.initialize();
		store.setScale('large');
		expect(document.documentElement.style.fontSize).toBe('125%');
	});

	it('setScale to "extra-large" applies 150%', () => {
		store.initialize();
		store.setScale('extra-large');
		expect(document.documentElement.style.fontSize).toBe('150%');
	});

	it('initialize reads stored scale from localStorage', async () => {
		localStorage.setItem(STORAGE_KEY, 'large');
		vi.resetModules();
		const mod = await import('../fontScale.svelte');
		mod.fontScaleStore.initialize();
		expect(mod.fontScaleStore.scale).toBe('large');
		expect(document.documentElement.style.fontSize).toBe('125%');
	});

	it('initialize ignores invalid localStorage values', async () => {
		localStorage.setItem(STORAGE_KEY, 'giant');
		vi.resetModules();
		const mod = await import('../fontScale.svelte');
		mod.fontScaleStore.initialize();
		expect(mod.fontScaleStore.scale).toBe('medium');
	});

	it('factor returns correct value for each scale', () => {
		store.initialize();
		store.setScale('small');
		expect(store.factor).toBe(0.875);
		store.setScale('medium');
		expect(store.factor).toBe(1.0);
		store.setScale('large');
		expect(store.factor).toBe(1.25);
		store.setScale('extra-large');
		expect(store.factor).toBe(1.5);
	});

	it('clearOnLogout resets scale and removes localStorage key', () => {
		store.initialize();
		store.setScale('large');
		store.clearOnLogout();
		expect(store.scale).toBe('medium');
		expect(localStorage.getItem(STORAGE_KEY)).toBeNull();
		expect(document.documentElement.style.fontSize).toBe('');
	});

	it('initialize is idempotent', () => {
		localStorage.setItem(STORAGE_KEY, 'large');
		store.initialize();
		expect(store.scale).toBe('large');
		store.setScale('small');
		store.initialize();
		expect(store.scale).toBe('small');
	});
});
