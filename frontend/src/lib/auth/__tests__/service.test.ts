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

import { describe, expect, it, vi } from 'vitest';
import { useAuthBrowser, mockLoginResponse, setupStore, initAndLogin } from './service-fixtures';

describe('authService — authentication and initialization', () => {
	useAuthBrowser();

	it('starts unauthenticated', async () => {
		const { authService } = await import('../service.svelte');
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();
	});

	it('login stores session on success', async () => {
		const loginResp = mockLoginResponse();
		// First fetch: initialize() -> silentRefresh() -> api.post('/api/auth/refresh') — no cookie, so 401
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// Second fetch: login() -> api.post('/api/auth/login')
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		const result = await authService.login('test@example.com', 'password123');

		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user).toEqual({
			id: 'user-1',
			displayName: 'Test User',
			role: 'user',
			avatarUrl: null
		});
		expect(result).toEqual(loginResp);
		// Refresh token is now an HttpOnly cookie — no localStorage usage
	});

	it('login clears sessionExpired set during failed initialization', async () => {
		// Reproduces the production logout test failure root cause:
		// Fresh browser context → initialize() → silentRefresh() → 401 → setSessionExpired(true)
		// → user logs in → setSession() must clear sessionExpired.
		// Without the fix, the SessionExpiredModal blocks the entire UI.
		const loginResp = mockLoginResponse();
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response);

		const { authService } = await import('../service.svelte');
		const { errorStore } = await import('../../errors/store.svelte');

		await authService.initialize();
		// After failed initialization, sessionExpired must be true.
		expect(authService.isAuthenticated).toBe(false);
		expect(errorStore.sessionExpired).toBe(true);

		await authService.login('test@example.com', 'password123');
		// After successful login, sessionExpired must be cleared.
		expect(authService.isAuthenticated).toBe(true);
		expect(errorStore.sessionExpired).toBe(false);
	});

	it('login returns MFA challenge without setting session', async () => {
		const mfaResp = {
			mfaRequired: true,
			mfaPendingToken: 'mfa-pending',
			pendingTokenExpiresIn: 300
		};
		// First fetch: initialize() -> silentRefresh() — 401 (no cookie)
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// Second fetch: login() -> api.post('/api/auth/login') — MFA challenge
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(mfaResp)
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		const result = await authService.login('test@example.com', 'password123');

		expect(authService.isAuthenticated).toBe(false);
		expect(result).toEqual(mfaResp);
	});

	it('login sends correct request', async () => {
		const loginResp = mockLoginResponse();
		// First fetch: initialize() -> silentRefresh() — 401
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// Second fetch: login() -> api.post('/api/auth/login')
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');

		expect(fetch).toHaveBeenCalledWith(
			'/api/auth/login',
			expect.objectContaining({
				method: 'POST',
				body: JSON.stringify({ email: 'test@example.com', password: 'password123' })
			})
		);
	});

	it('initialize attempts silent refresh via cookie', async () => {
		// With HttpOnly cookies, initialize always attempts refresh.
		// If the cookie exists, the server responds with a new session.
		const loginResp = mockLoginResponse();
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(loginResp)
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.displayName).toBe('Test User');
	});

	it('initialize stays unauthenticated when refresh fails', async () => {
		// No cookie / expired cookie → server returns 401
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();
	});

	it('initialize removes legacy localStorage tokens', async () => {
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		expect(localStorage.removeItem).toHaveBeenCalledWith('nyravio_rt');
		expect(localStorage.removeItem).toHaveBeenCalledWith('nyravio_tdt');
	});

	it('initialize survives localStorage errors during legacy cleanup', async () => {
		vi.stubGlobal('localStorage', {
			getItem: vi.fn(() => null),
			setItem: vi.fn(),
			removeItem: vi.fn(() => {
				throw new DOMException('Storage disabled');
			})
		});
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Should complete without throwing
		expect(authService.isInitialized).toBe(true);
	});

	it('no credentials stored in persistent storage after login', async () => {
		const store = setupStore();
		await initAndLogin();

		// Only nyravio_auth_rev should be in localStorage — no tokens
		const storedKeys = Object.keys(store);
		for (const key of storedKeys) {
			expect(key).not.toMatch(/token|access|refresh|csrf|tdt/i);
		}
		// Specifically verify auth_rev is non-secret integer
		if (store['nyravio_auth_rev']) {
			expect(parseInt(store['nyravio_auth_rev'], 10)).toBeGreaterThan(0);
		}
	});
});
