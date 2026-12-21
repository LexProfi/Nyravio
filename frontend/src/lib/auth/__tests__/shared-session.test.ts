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

import { afterEach, describe, expect, it, vi } from 'vitest';
import {
	clearLogoutIntent,
	intentOwner,
	isActiveIntent,
	isStaleRevision,
	logoutSessionId,
	publishRevision,
	readLogoutIntent,
	readSharedRevision,
	retireLogoutIntent,
	setLogoutIntent
} from '../shared-session';
import { setupStore } from './service-fixtures';

describe('shared session markers', () => {
	afterEach(() => {
		vi.unstubAllGlobals();
	});

	it('accepts credentials for an observed revision exactly until application', () => {
		expect(isStaleRevision(8, 6, 8)).toBe(false);
		expect(isStaleRevision(7, 6, 8)).toBe(true);
		expect(isStaleRevision(8, 8, 8)).toBe(true);
	});

	it('publishes one revision above all local and persisted state', () => {
		const store = setupStore({ nyravio_auth_rev: '11' });
		expect(publishRevision(5, 9)).toBe(12);
		expect(store.nyravio_auth_rev).toBe('12');
		expect(localStorage.getItem).toHaveBeenCalledTimes(1);
		expect(localStorage.setItem).toHaveBeenCalledTimes(1);
	});

	it('preserves progress when storage reads and writes throw', () => {
		const denied = () => {
			throw new DOMException('Unavailable', 'SecurityError');
		};
		vi.stubGlobal('localStorage', { getItem: denied, setItem: denied, removeItem: denied });
		expect(readSharedRevision()).toBe(0);
		expect(publishRevision(4, 8)).toBe(9);
		expect(publishRevision(10, 8)).toBe(11);
		setLogoutIntent('old', 1);
		expect(readLogoutIntent()).toBeNull();
		clearLogoutIntent();
		retireLogoutIntent(1);
	});

	it('retains the blanket marker after rejection and rejects a different owner', () => {
		setupStore();
		setLogoutIntent(null, 12);
		expect(readLogoutIntent()).toBe('1@12');
		retireLogoutIntent(2);
		expect(isActiveIntent(readLogoutIntent())).toBe(true);
		retireLogoutIntent(12);
		expect(readLogoutIntent()).toBe('retired:1@12');
		expect(isActiveIntent(readLogoutIntent())).toBe(false);
		expect(logoutSessionId(readLogoutIntent())).toBe('1');
		clearLogoutIntent(12);
		expect(readLogoutIntent()).toBeNull();
	});

	it('checks the complete legacy snapshot on both retry outcomes', () => {
		const store = setupStore({ nyravio_logout_intent: 'old' });
		const owner = intentOwner('old');
		store.nyravio_logout_intent = 'new@1';
		clearLogoutIntent(owner);
		retireLogoutIntent(owner);
		expect(readLogoutIntent()).toBe('new@1');
		expect(intentOwner('new@1')).toBe(1);
	});
});
