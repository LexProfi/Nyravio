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

import { beforeEach, vi } from 'vitest';

export function makeJwt(payload: Record<string, unknown>): string {
	const header = btoa(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
	const body = btoa(JSON.stringify({ sid: 'test-session-id', ...payload }));
	return `${header}.${body}.signature`;
}

export function mockLoginResponse(overrides: Record<string, unknown> = {}) {
	const exp = Math.floor(Date.now() / 1000) + 3600;
	return {
		accessToken: makeJwt({ exp, sub: 'user-1' }),
		expiresIn: 3600,
		userId: 'user-1',
		displayName: 'Test User',
		role: 'user',
		// Include csrfToken by default — production login always
		// returns one. Tests that need to verify null-CSRF behavior can override.
		csrfToken: 'test-csrf-token',
		...overrides
	};
}

export function setupStore(store: Record<string, string> = {}): Record<string, string> {
	vi.stubGlobal('localStorage', {
		getItem: vi.fn((key: string) => store[key] ?? null),
		setItem: vi.fn((key: string, val: string) => {
			store[key] = val;
		}),
		removeItem: vi.fn((key: string) => {
			delete store[key];
		})
	});
	return store;
}

/** Shortcut: initialize + login, return authService. */
export async function initAndLogin() {
	const loginResp = mockLoginResponse();
	vi.mocked(fetch)
		// init: silent refresh → 401
		.mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response)
		// login
		.mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(loginResp)
		} as Response);

	const { authService } = await import('../service.svelte');
	await authService.initialize();
	await authService.login('test@example.com', 'password123');
	return authService;
}

// A fresh module instance also needs a fresh browser environment. Closing channels
// alone leaves storage callbacks pointing at older copies of the session service.
export function useAuthBrowser() {
	beforeEach(() => {
		vi.resetModules();
		vi.useFakeTimers();
		const listeners = vi.spyOn(window, 'addEventListener');
		const channels: BroadcastChannel[] = [];
		const Original = globalThis.BroadcastChannel;
		if (Original) {
			vi.stubGlobal(
				'BroadcastChannel',
				class extends Original {
					constructor(name: string) {
						super(name);
						channels.push(this);
					}
				}
			);
		}
		// Tests that observe writes install a stateful store with setupStore().
		vi.stubGlobal('localStorage', {
			getItem: vi.fn(() => null),
			setItem: vi.fn(),
			removeItem: vi.fn()
		});
		vi.stubGlobal(
			'fetch',
			vi.fn(() =>
				Promise.resolve({
					ok: true,
					status: 200,
					statusText: 'OK',
					json: () => Promise.resolve({})
				})
			)
		);

		return () => {
			for (const [type, handler, options] of listeners.mock.calls) {
				if (type === 'storage') window.removeEventListener(type, handler, options);
			}
			listeners.mockRestore();
			for (const channel of channels) channel.close();
			vi.clearAllTimers();
			vi.useRealTimers();
			vi.unstubAllGlobals();
			sessionStorage.removeItem('nyravio_recovery_cancelled');
		};
	});
}
