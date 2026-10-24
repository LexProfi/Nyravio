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

describe('composerBridge', () => {
	beforeEach(() => {
		vi.resetModules();
	});

	async function loadBridge() {
		const mod = await import('../composer-bridge.svelte');
		return mod.composerBridge;
	}

	it('starts with null pendingPrefill', async () => {
		const bridge = await loadBridge();
		expect(bridge.pendingPrefill).toBeNull();
	});

	it('prefill sets pending text', async () => {
		const bridge = await loadBridge();
		bridge.prefill('Hello world');
		expect(bridge.pendingPrefill).toBe('Hello world');
	});

	it('consume returns and clears pending text', async () => {
		const bridge = await loadBridge();
		bridge.prefill('Test message');
		const result = bridge.consume();
		expect(result).toBe('Test message');
		expect(bridge.pendingPrefill).toBeNull();
	});

	it('consume returns null when nothing is pending', async () => {
		const bridge = await loadBridge();
		expect(bridge.consume()).toBeNull();
	});

	it('prefill overwrites previous pending text', async () => {
		const bridge = await loadBridge();
		bridge.prefill('First');
		bridge.prefill('Second');
		expect(bridge.pendingPrefill).toBe('Second');
		expect(bridge.consume()).toBe('Second');
	});

	it('clearOnLogout resets pending text', async () => {
		const bridge = await loadBridge();
		bridge.prefill('Some text');
		bridge.clearOnLogout();
		expect(bridge.pendingPrefill).toBeNull();
	});

	it('consume after clearOnLogout returns null', async () => {
		const bridge = await loadBridge();
		bridge.prefill('Some text');
		bridge.clearOnLogout();
		expect(bridge.consume()).toBeNull();
	});
});
