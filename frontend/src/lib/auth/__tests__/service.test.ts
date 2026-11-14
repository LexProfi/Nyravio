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

function makeJwt(payload: Record<string, unknown>): string {
	const header = btoa(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
	const body = btoa(JSON.stringify(payload));
	return `${header}.${body}.signature`;
}

function mockLoginResponse(overrides: Record<string, unknown> = {}) {
	const exp = Math.floor(Date.now() / 1000) + 3600;
	return {
		accessToken: makeJwt({ exp, sub: 'user-1' }),
		refreshToken: 'rt-token-123',
		expiresIn: 3600,
		userId: 'user-1',
		displayName: 'Test User',
		role: 'user',
		...overrides
	};
}

let storage: Map<string, string>;

function setupMocks() {
	storage = new Map();
	vi.stubGlobal('localStorage', {
		getItem: vi.fn((key: string) => storage.get(key) ?? null),
		setItem: vi.fn((key: string, value: string) => storage.set(key, value)),
		removeItem: vi.fn((key: string) => storage.delete(key))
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
}

describe('authService', () => {
	beforeEach(() => {
		vi.resetModules();
		vi.useFakeTimers();
		setupMocks();
	});

	afterEach(() => {
		vi.useRealTimers();
		vi.unstubAllGlobals();
	});

	it('starts unauthenticated', async () => {
		const { authService } = await import('../service.svelte');
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();
	});

	it('login stores session on success', async () => {
		const loginResp = mockLoginResponse();
		vi.mocked(fetch).mockResolvedValueOnce({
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
		expect(storage.get('nyravio_rt')).toBe('rt-token-123');
	});

	it('login returns MFA challenge without setting session', async () => {
		const mfaResp = {
			mfaRequired: true,
			mfaPendingToken: 'mfa-pending',
			pendingTokenExpiresIn: 300
		};
		vi.mocked(fetch).mockResolvedValueOnce({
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
		vi.mocked(fetch).mockResolvedValueOnce({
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

	it('logout clears session', async () => {
		const loginResp = mockLoginResponse();
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			.mockResolvedValueOnce({
				ok: true,
				status: 204,
				statusText: 'No Content',
				json: () => Promise.resolve({})
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');
		expect(authService.isAuthenticated).toBe(true);

		await authService.logout();
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();
		expect(storage.has('nyravio_rt')).toBe(false);
	});

	it('logout calls API endpoint', async () => {
		const loginResp = mockLoginResponse();
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			.mockResolvedValueOnce({
				ok: true,
				status: 204,
				statusText: 'No Content',
				json: () => Promise.resolve({})
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');
		await authService.logout();

		const logoutCall = vi
			.mocked(fetch)
			.mock.calls.find((c) => typeof c[0] === 'string' && c[0].includes('/api/auth/logout'));
		expect(logoutCall).toBeDefined();
	});

	it('logout clears session even if API call fails', async () => {
		const loginResp = mockLoginResponse();
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			.mockRejectedValueOnce(new Error('network error'));

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');
		await authService.logout();

		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();
	});

	it('logout clears session before API call', async () => {
		const loginResp = mockLoginResponse();
		let wasAuthenticatedDuringLogout: boolean | undefined;
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			.mockImplementationOnce(async () => {
				const { authService: svc } = await import('../service.svelte');
				wasAuthenticatedDuringLogout = svc.isAuthenticated;
				return {
					ok: true,
					status: 204,
					statusText: 'No Content',
					json: () => Promise.resolve({})
				} as Response;
			});

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');
		expect(authService.isAuthenticated).toBe(true);

		await authService.logout();
		expect(wasAuthenticatedDuringLogout).toBe(false);
	});

	it('initialize restores session from stored refresh token', async () => {
		storage.set('nyravio_rt', 'stored-rt');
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

	it('initialize stays unauthenticated when no stored token', async () => {
		const { authService } = await import('../service.svelte');
		await authService.initialize();

		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();
	});

	it('initialize clears session when refresh fails with 401', async () => {
		storage.set('nyravio_rt', 'expired-rt');
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'Token expired' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		expect(authService.isAuthenticated).toBe(false);
		expect(storage.has('nyravio_rt')).toBe(false);
	});

	it('schedules proactive refresh after login', async () => {
		const loginResp = mockLoginResponse({
			expiresIn: 1000
		});
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(loginResp)
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');

		const refreshResp = mockLoginResponse();
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(refreshResp)
		} as Response);

		vi.advanceTimersByTime(800_000);
		await vi.runAllTimersAsync();

		const refreshCall = vi
			.mocked(fetch)
			.mock.calls.find((c) => typeof c[0] === 'string' && c[0].includes('/api/auth/refresh'));
		expect(refreshCall).toBeDefined();
	});

	it('uses expiresIn from response for session lifetime', async () => {
		const loginResp = mockLoginResponse({ expiresIn: 600 });
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(loginResp)
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');

		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-1');
	});
});
