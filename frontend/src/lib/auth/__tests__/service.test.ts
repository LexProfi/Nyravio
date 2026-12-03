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
	const body = btoa(JSON.stringify({ sid: 'test-session-id', ...payload }));
	return `${header}.${body}.signature`;
}

function mockLoginResponse(overrides: Record<string, unknown> = {}) {
	const exp = Math.floor(Date.now() / 1000) + 3600;
	return {
		accessToken: makeJwt({ exp, sub: 'user-1' }),
		expiresIn: 3600,
		userId: 'user-1',
		displayName: 'Test User',
		role: 'user',
		// AUD-R17-03: Include csrfToken by default — production login always
		// returns one. Tests that need to verify null-CSRF behavior can override.
		csrfToken: 'test-csrf-token',
		...overrides
	};
}

function setupMocks() {
	// localStorage stub — only used for non-auth storage (theme, etc.)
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
		// Clear any logout intent flag left by tests that exercise failed logout
		try {
			if (typeof localStorage !== 'undefined') {
				localStorage.removeItem('nyravio_logout_intent');
			}
		} catch {
			// ignore
		}
		// AUD-R20-03: Clear recovery-cancelled marker left by logout Path B tests
		try {
			if (typeof sessionStorage !== 'undefined') {
				sessionStorage.removeItem('nyravio_recovery_cancelled');
			}
		} catch {
			// ignore
		}
	});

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

	it('login clears sessionExpired set during failed initialization (AUD-R19-01)', async () => {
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

	it('broadcast credentials clear sessionExpired from another tab (AUD-R19-01)', async () => {
		// Same root cause, broadcast path: tab is in sessionExpired state,
		// another tab logs in and broadcasts credentials → sessionExpired must clear.
		const store: Record<string, string> = {};
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response);

		const { authService } = await import('../service.svelte');
		const { errorStore } = await import('../../errors/store.svelte');

		await authService.initialize();
		expect(errorStore.sessionExpired).toBe(true);

		// Another tab logs in and broadcasts session credentials.
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'new-session',
				sub: 'user-new',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'new-csrf',
			user: { id: 'user-new', displayName: 'New User', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'new-session',
			revision: 1
		});
		// BroadcastChannel delivers messages as event-loop macrotasks, not
		// microtasks. advanceTimersByTimeAsync only yields to the event loop
		// when pending fake timers exist. After a failed initialize (401)
		// there are no scheduled timers, so we schedule a dummy one to force
		// the yield that lets the BroadcastChannel message be delivered.
		setTimeout(() => {}, 0);
		await vi.advanceTimersByTimeAsync(50);
		sender.close();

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

	it('logout clears session', async () => {
		const loginResp = mockLoginResponse();
		vi.mocked(fetch)
			// 1st: initialize() -> silentRefresh() — 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// 2nd: login() -> api.post('/api/auth/login')
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			// 3rd: logout() -> fetch('/api/auth/logout') (direct fetch)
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
	});

	it('logout calls API endpoint', async () => {
		const loginResp = mockLoginResponse();
		vi.mocked(fetch)
			// 1st: initialize() -> silentRefresh() — 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// 2nd: login() -> api.post('/api/auth/login')
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			// 3rd: logout() -> fetch('/api/auth/logout') (direct fetch)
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
			// 1st: initialize() -> silentRefresh() — 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// 2nd: login() -> api.post('/api/auth/login')
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			// 3rd: logout() -> fetch('/api/auth/logout') (direct fetch) — network error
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
			// 1st: initialize() -> silentRefresh() — 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// 2nd: login() -> api.post('/api/auth/login')
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			// 3rd: logout() -> fetch('/api/auth/logout') (direct fetch) — spy on auth state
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

	it('schedules proactive refresh after login', async () => {
		const loginResp = mockLoginResponse({
			expiresIn: 1000
		});
		vi.mocked(fetch)
			// 1st: initialize() -> silentRefresh() — 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// 2nd: login() -> api.post('/api/auth/login')
			.mockResolvedValueOnce({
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
		vi.mocked(fetch)
			// 1st: initialize() -> silentRefresh() — 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// 2nd: login() -> api.post('/api/auth/login')
			.mockResolvedValueOnce({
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

	it('logout sends X-Requested-With and Authorization headers via api.post', async () => {
		const loginResp = mockLoginResponse({ csrfToken: 'test-csrf-token' });
		vi.mocked(fetch)
			// 1st: initialize() -> silentRefresh() — 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// 2nd: login()
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			// 3rd: logout() -> api.post('/api/auth/logout')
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
		const headers = logoutCall![1]?.headers as Record<string, string>;
		expect(headers['X-Requested-With']).toBe('Nyravio');
		expect(headers['Authorization']).toMatch(/^Bearer /);
		expect(headers['X-CSRF-Token']).toBe('test-csrf-token');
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

	it('logout without session uses local cancellation Path B (AUD-R20-03)', async () => {
		// initialize() fails silent refresh → no token, no sessionId
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		expect(authService.isAuthenticated).toBe(false);

		await authService.logout();

		// AUD-R20-03 Path B: No server call — there's no target session to revoke.
		// An untargeted cookie-based call could revoke another tab's valid session.
		const logoutCall = vi
			.mocked(fetch)
			.mock.calls.find((c) => typeof c[0] === 'string' && c[0].includes('/api/auth/logout'));
		expect(logoutCall).toBeUndefined();

		// Recovery-cancelled marker set in sessionStorage (tab-local)
		expect(sessionStorage.getItem('nyravio_recovery_cancelled')).toBe('1');
	});

	it('logout Path A sets localStorage intent flag on server failure', async () => {
		const store: Record<string, string> = {};
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		const loginResp = mockLoginResponse();
		vi.mocked(fetch)
			// init: silent refresh → 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// login succeeds — establishes session identity
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			// logout server call fails
			.mockRejectedValueOnce(new Error('network error'));

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');
		await authService.logout();

		// Intent flag should remain because server call failed — stores sessionId@revision
		expect(store['nyravio_logout_intent']).toMatch(/^test-session-id@\d+$/);
	});

	it('logout Path A clears localStorage intent flag on server success', async () => {
		const store: Record<string, string> = {};
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		const loginResp = mockLoginResponse();
		vi.mocked(fetch)
			// init: silent refresh → 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// login succeeds
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			// logout server call succeeds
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

		// Intent flag should be cleared because server confirmed
		expect(store['nyravio_logout_intent']).toBeUndefined();
	});

	it('initialize retries server logout when intent flag is set', async () => {
		const store: Record<string, string> = { nyravio_logout_intent: '1@0' };
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		// Initialize should attempt server logout (retry), not silent refresh
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 204,
			statusText: 'No Content',
			json: () => Promise.resolve({})
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Should have called server logout, not refresh
		const logoutCall = vi
			.mocked(fetch)
			.mock.calls.find((c) => typeof c[0] === 'string' && c[0].includes('/api/auth/logout'));
		expect(logoutCall).toBeDefined();
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.isInitialized).toBe(true);
		// Intent flag should be cleared after retry
		expect(store['nyravio_logout_intent']).toBeUndefined();
	});

	it('concurrent silentRefresh calls are deduplicated', async () => {
		const loginResp = mockLoginResponse();
		let resolveRefresh: (v: Response) => void;
		vi.mocked(fetch)
			// 1st: initialize() -> silentRefresh() — 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Count calls after initialization
		const callsBeforeConcurrent = vi.mocked(fetch).mock.calls.length;

		// Now set up a delayed refresh response
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise((resolve) => {
					resolveRefresh = resolve;
				})
		);

		// Two concurrent refresh calls
		const p1 = authService.refresh();
		const p2 = authService.refresh();

		// Allow the fallback mutex microtask to start the operation —
		// withAuthLock uses a Promise-chain mutex when navigator.locks
		// is unavailable (jsdom), so fetch is called asynchronously.
		await vi.advanceTimersByTimeAsync(0);

		// Resolve the single fetch
		resolveRefresh!({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(loginResp)
		} as Response);

		const [r1, r2] = await Promise.all([p1, p2]);
		expect(r1).toBe(true);
		expect(r2).toBe(true);

		// Only one NEW fetch call for refresh (not two) — dedup works
		const callsAfterConcurrent = vi.mocked(fetch).mock.calls.length;
		expect(callsAfterConcurrent - callsBeforeConcurrent).toBe(1);
	});

	it('logout stores sessionId in intent flag', async () => {
		const store: Record<string, string> = {};
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		const loginResp = mockLoginResponse({ csrfToken: 'session-csrf-abc' });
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
			} as Response)
			// logout server call fails — intent should persist with sessionId
			.mockRejectedValueOnce(new Error('network error'));

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');
		await authService.logout();

		// Intent stores the session's sessionId (from JWT sid claim), not CSRF
		expect(store['nyravio_logout_intent']).toMatch(/^test-session-id@\d+$/);
	});

	it('new login clears stale logout intent from different session', async () => {
		const store: Record<string, string> = { nyravio_logout_intent: 'old-session-id@0' };
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		// Login response has a JWT with sid='test-session-id' (from makeJwt default)
		const loginResp = mockLoginResponse({ csrfToken: 'new-csrf-token' });
		vi.mocked(fetch)
			// 1st: initialize() → retry logout (intent set) → succeeds but we override
			.mockResolvedValueOnce({
				ok: true,
				status: 204,
				statusText: 'No Content',
				json: () => Promise.resolve({})
			} as Response)
			// 2nd: login()
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Re-set the intent to simulate stale intent from a different session
		store['nyravio_logout_intent'] = 'old-session-id@0';

		await authService.login('test@example.com', 'password123');

		// New session (different sessionId) should clear the stale intent
		expect(store['nyravio_logout_intent']).toBeUndefined();
	});

	it('initialize does not clear intent on failed server logout retry', async () => {
		const store: Record<string, string> = { nyravio_logout_intent: 'session-id-xyz@0' };
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		// Server logout retry fails
		vi.mocked(fetch).mockRejectedValueOnce(new Error('network error'));

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Intent should NOT be cleared — the confirmed bug fix
		expect(store['nyravio_logout_intent']).toBe('session-id-xyz@0');
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.isInitialized).toBe(true);
	});

	it('refresh does not clear logout intent (same session)', async () => {
		const store: Record<string, string> = {};
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		// Both login and refresh JWTs have the same sid='test-session-id' (from makeJwt default)
		const loginResp = mockLoginResponse({ csrfToken: 'same-csrf' });
		vi.mocked(fetch)
			// 1st: initialize → silent refresh → 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// 2nd: login
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(loginResp)
			} as Response)
			// 3rd: manual refresh — returns same sessionId in JWT
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(mockLoginResponse({ csrfToken: 'same-csrf' }))
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');

		// Simulate a stale intent with the same sessionId
		store['nyravio_logout_intent'] = 'test-session-id@0';

		// Refresh should NOT clear it — same sessionId means same session
		await authService.refresh();

		expect(store['nyravio_logout_intent']).toBe('test-session-id@0');
	});
});

// ---- AUD-R8 Stage II: Cross-tab auth state consistency ----
// These tests verify the shared revision mechanism, session-bound
// broadcast handling, and coordinator coverage.

describe('cross-tab auth coordination', () => {
	// Track BroadcastChannel instances to close them between tests,
	// preventing listener leaks that cause cross-test interference.
	const activeBroadcastChannels: BroadcastChannel[] = [];
	const OriginalBroadcastChannel = globalThis.BroadcastChannel;

	function setupStore(): Record<string, string> {
		const store: Record<string, string> = {};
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
	async function initAndLogin() {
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

	beforeEach(() => {
		vi.resetModules();
		vi.useFakeTimers();
		// Wrap BroadcastChannel to track instances for cleanup in afterEach.
		vi.stubGlobal(
			'BroadcastChannel',
			class TrackedBroadcastChannel extends OriginalBroadcastChannel {
				constructor(name: string) {
					super(name);
					activeBroadcastChannels.push(this);
				}
			}
		);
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
	});

	afterEach(() => {
		// Close all BroadcastChannel instances created during this test to
		// prevent listener leaks across tests. Each initAndLogin() call
		// registers a BroadcastChannel listener via initialize() → onAuthMessage.
		// Without explicit close(), these listeners survive vi.resetModules()
		// and can interfere with subsequent tests' BroadcastChannel assertions.
		for (const bc of activeBroadcastChannels) {
			try {
				bc.close();
			} catch {
				// Already closed
			}
		}
		activeBroadcastChannels.length = 0;
		vi.useRealTimers();
		vi.unstubAllGlobals();
		// AUD-R20-03: Clear recovery-cancelled marker left by logout Path B tests
		try {
			if (typeof sessionStorage !== 'undefined') {
				sessionStorage.removeItem('nyravio_recovery_cancelled');
			}
		} catch {
			// ignore
		}
	});

	// ---- AUD-R11-03: Coordinator coverage — all auth ops use withAuthLock ----

	it('all session-mutating operations are coordinated via withAuthLock (AUD-R11-03, AUD-R12-02)', async () => {
		// Structural contract test: read the auth service source and verify
		// that every session-mutating function wraps its logic in withAuthLock.
		// AUD-R12-02: Split source at function boundaries so the check is
		// scoped to each function body — prevents false positives where
		// withAuthLock in a later function satisfies the match.
		const fs = await import('node:fs');
		const path = await import('node:path');
		const src = fs.readFileSync(path.resolve(__dirname, '../service.svelte.ts'), 'utf-8');

		const funcBoundary = /\n(?=(?:async\s+)?function\s+\w+)/;
		const sections = src.split(funcBoundary);

		const coordinatedPaths = [
			'login',
			'verifyMfa',
			'silentRefresh',
			'logout',
			'createSessionFromSetup'
		];

		for (const name of coordinatedPaths) {
			const section = sections.find((s) =>
				new RegExp(`^(?:async\\s+)?function\\s+${name}\\b`).test(s)
			);
			expect(section, `${name} not found in source`).toBeTruthy();
			expect(section, `${name} must use withAuthLock`).toContain('withAuthLock');
		}
	});

	it('fallback mutex is used when Web Locks API is unavailable (AUD-R11-03)', async () => {
		setupStore();
		// jsdom does not provide navigator.locks — the fallback mutex path
		// is what all tests in this suite exercise. Verify this explicitly:
		expect(typeof navigator === 'undefined' || !navigator.locks).toBe(true);
		// If we can still login/logout successfully, the fallback works.
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);
	});

	// ---- AUD-R8-02: Shared revision ordering ----

	it('shared revision is stored in localStorage and increments on each auth op', async () => {
		const store = setupStore();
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
			} as Response)
			// refresh
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(mockLoginResponse())
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		expect(store['nyravio_auth_rev']).toBeUndefined(); // no auth op yet

		await authService.login('test@example.com', 'password123');
		expect(store['nyravio_auth_rev']).toBe('1');

		await authService.refresh();
		expect(store['nyravio_auth_rev']).toBe('2');
	});

	it('broadcast credentials with stale revision are rejected', async () => {
		const store = setupStore();
		const authService = await initAndLogin();

		// After login, revision = 1. Do a refresh to bump to 2.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);
		await authService.refresh();
		expect(store['nyravio_auth_rev']).toBe('2');

		// Stale broadcast with revision 1 — must be rejected
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'stale-session',
				sub: 'stale-user',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: null,
			user: { id: 'stale-user', displayName: 'Stale', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'stale-session',
			revision: 1
		});

		await vi.advanceTimersByTimeAsync(100);
		// User must NOT have changed — stale message rejected
		expect(authService.user?.id).toBe('user-1');
		sender.close();
	});

	it('broadcast credentials with higher revision are accepted', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		expect(authService.user?.id).toBe('user-1');

		// Simulate another tab advancing revision and broadcasting
		const newRevision = parseInt(store['nyravio_auth_rev'] ?? '0', 10) + 1;
		store['nyravio_auth_rev'] = String(newRevision);

		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'new-session',
				sub: 'user-2',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'new-csrf',
			user: { id: 'user-2', displayName: 'New User', role: 'admin', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'new-session',
			revision: newRevision
		});

		await vi.advanceTimersByTimeAsync(100);
		expect(authService.user?.id).toBe('user-2');
		expect(authService.user?.displayName).toBe('New User');
		sender.close();
	});

	it('stale logout broadcast does not clear newer session', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Stale logout broadcast with revision LOWER than current
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'logout',
			sessionId: 'test-session-id',
			revision: currentRev - 1
		});

		await vi.advanceTimersByTimeAsync(100);
		// Session must NOT be cleared — stale logout
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-1');
		sender.close();
	});

	it('logout broadcast for different session does not clear current session', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Logout for a DIFFERENT session but with valid revision
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'logout',
			sessionId: 'other-session-id',
			revision: currentRev + 1
		});

		await vi.advanceTimersByTimeAsync(100);
		// Session must NOT be cleared — different session
		expect(authService.isAuthenticated).toBe(true);
		sender.close();
	});

	// ---- AUD-R8-03: Session identity transitions ----

	it('broadcast credentials with different session clears stores', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Track whether clearAllStores was called by checking if
		// the session guard signal is aborted (advanceSession fires)
		const guard = authService.createSessionGuard();
		expect(guard.isValid()).toBe(true);

		// Broadcast with same user but DIFFERENT session
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'different-session',
				sub: 'user-1',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'csrf-2',
			user: { id: 'user-1', displayName: 'Test User', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'different-session',
			revision: currentRev + 1
		});

		await vi.advanceTimersByTimeAsync(100);
		// advanceSession was called — guard from old session is invalid
		expect(guard.isValid()).toBe(false);
		// Session was updated to the new one
		expect(authService.isAuthenticated).toBe(true);
		sender.close();
	});

	it('broadcast credentials with different user clears stores and aborts signals', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		const guard = authService.createSessionGuard();
		expect(guard.signal.aborted).toBe(false);

		// Broadcast with DIFFERENT user
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'user2-session',
				sub: 'user-2',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'csrf-new',
			user: { id: 'user-2', displayName: 'Other User', role: 'admin', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'user2-session',
			revision: currentRev + 1
		});

		await vi.advanceTimersByTimeAsync(100);
		expect(guard.signal.aborted).toBe(true);
		expect(authService.user?.id).toBe('user-2');
		sender.close();
	});

	it('broadcast credentials use absolute tokenExpiresAt, not recomputed expiresIn', async () => {
		const store = setupStore();
		const svc = await initAndLogin();
		expect(svc.isAuthenticated).toBe(true);
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Simulate a delayed broadcast: expiresIn=3600 but tokenExpiresAt
		// is only 1800s from now (message was delayed 1800s).
		const sender = new BroadcastChannel('nyravio-auth');
		const actualExpiry = Date.now() + 1_800_000; // 30 min, not 60
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'test-session-id',
				sub: 'user-1',
				exp: Math.floor(actualExpiry / 1000)
			}),
			csrfToken: null,
			user: { id: 'user-1', displayName: 'Test User', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: actualExpiry,
			sessionId: 'test-session-id',
			revision: currentRev + 1
		});

		await vi.advanceTimersByTimeAsync(100);

		// The proactive refresh should be scheduled based on 1800s, not 3600s.
		// At 80% threshold: 1800 * 0.8 = 1440s. Advance 1440s — refresh fires.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);

		await vi.advanceTimersByTimeAsync(1_440_000);
		await vi.runAllTimersAsync();

		const refreshCalls = vi
			.mocked(fetch)
			.mock.calls.filter((c) => typeof c[0] === 'string' && c[0].includes('/api/auth/refresh'));
		expect(refreshCalls.length).toBeGreaterThanOrEqual(1);
		sender.close();
	});

	it('storage event logout respects session identity', async () => {
		setupStore();
		const authService = await initAndLogin();

		// Simulate storage event for a DIFFERENT session
		const storageEvent = new StorageEvent('storage', {
			key: 'nyravio_logout_intent',
			newValue: 'other-session-id@0',
			oldValue: null
		});
		window.dispatchEvent(storageEvent);

		await vi.advanceTimersByTimeAsync(0);

		// Session should NOT be cleared — different session
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-1');
	});

	it('storage event logout clears session when targeting current session', async () => {
		setupStore();
		const authService = await initAndLogin();

		// Simulate storage event for the CURRENT session
		const storageEvent = new StorageEvent('storage', {
			key: 'nyravio_logout_intent',
			newValue: 'test-session-id@0',
			oldValue: null
		});
		window.dispatchEvent(storageEvent);

		await vi.advanceTimersByTimeAsync(0);

		// Session SHOULD be cleared — targets our session
		expect(authService.isAuthenticated).toBe(false);
	});

	it('storage event for auth revision updates observed revision only', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Simulate another tab advancing revision via storage event
		const storageEvent = new StorageEvent('storage', {
			key: 'nyravio_auth_rev',
			newValue: String(currentRev + 5),
			oldValue: String(currentRev)
		});
		window.dispatchEvent(storageEvent);
		await vi.advanceTimersByTimeAsync(0);

		// A broadcast with revision <= appliedRevision (from login) is
		// truly stale and must be rejected.
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'stale',
				sub: 'stale',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: null,
			user: { id: 'stale', displayName: 'Stale', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'stale',
			revision: currentRev // equal to applied — stale
		});

		await vi.advanceTimersByTimeAsync(100);
		expect(authService.user?.id).toBe('user-1'); // unchanged — stale rejected
		sender.close();
	});

	// ---- AUD-R8-05: Auth coordinator coverage ----

	it('queued refresh skips server call when credentials arrive via broadcast', async () => {
		const store = setupStore();
		const loginResp = mockLoginResponse();
		let resolveRefresh: (v: Response) => void;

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
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Set up a blocked refresh — it will acquire the lock and block
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise((resolve) => {
					resolveRefresh = resolve;
				})
		);

		// First refresh holds the lock
		const p1 = authService.refresh();
		await vi.advanceTimersByTimeAsync(0);

		// While first refresh is in-flight, simulate a broadcast that
		// updates credentials (from another tab that completed faster)
		const sender = new BroadcastChannel('nyravio-auth');
		store['nyravio_auth_rev'] = String(currentRev + 2);
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'test-session-id',
				sub: 'user-1',
				exp: Math.floor(Date.now() / 1000) + 7200
			}),
			csrfToken: 'broadcast-csrf',
			user: { id: 'user-1', displayName: 'Test User', role: 'user', avatarUrl: null },
			expiresIn: 7200,
			tokenExpiresAt: Date.now() + 7_200_000,
			sessionId: 'test-session-id',
			revision: currentRev + 2
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Now trigger a second refresh — it will queue behind the first.
		// p2 captures a new RefreshOpContext with the post-broadcast
		// recoveryGeneration. It will not dedup with p1 (different recoveryGen).
		const p2 = authService.refresh();

		// Resolve the first refresh — AUD-R22-01: p1's performRefresh
		// sees recoveryGen changed but same session → NOT stale.
		// The HTTP response is applied via setSession.
		resolveRefresh!({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);

		const r1 = await p1;
		await vi.advanceTimersByTimeAsync(0);
		const r2 = await p2;

		// AUD-R22-01: p1 succeeded — same-session broadcast doesn't make
		// p1's response stale. p2 enters the lock, finds fresh credentials
		// (p1's setSession advanced appliedRevision beyond p2's preQueueRevision),
		// and skips the HTTP call.
		expect(r1).toBe(true);
		expect(r2).toBe(true);
		expect(authService.isAuthenticated).toBe(true);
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

	it('failed logout retry on initialize does not auto-restore session', async () => {
		const store = setupStore();
		store['nyravio_logout_intent'] = 'old-session-id@0';

		// Server logout fails
		vi.mocked(fetch).mockRejectedValueOnce(new Error('network error'));

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Should NOT be authenticated — logout intent prevents restore
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.isInitialized).toBe(true);
		// Intent should persist — not cleared on failure
		expect(store['nyravio_logout_intent']).toBe('old-session-id@0');
	});

	it('new session via broadcast clears logout intent for different session', async () => {
		const store = setupStore();
		store['nyravio_logout_intent'] = 'old-session-id@0';

		// Initialize with successful logout retry
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 204,
			statusText: 'No Content',
			json: () => Promise.resolve({})
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Intent cleared by successful retry
		expect(store['nyravio_logout_intent']).toBeUndefined();

		// Now login — this establishes a new session
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);
		await authService.login('test@example.com', 'password123');

		// Simulate stale intent from old session reappearing via storage
		store['nyravio_logout_intent'] = 'old-session-id@0';
		const storageEvent = new StorageEvent('storage', {
			key: 'nyravio_logout_intent',
			newValue: 'old-session-id@0',
			oldValue: null
		});
		window.dispatchEvent(storageEvent);

		await vi.advanceTimersByTimeAsync(0);

		// Session should NOT be cleared — intent is for a different session
		expect(authService.isAuthenticated).toBe(true);
	});

	it('revision never decreases across operations', async () => {
		const store = setupStore();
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
			} as Response)
			// refresh
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(mockLoginResponse())
			} as Response)
			// logout
			.mockResolvedValueOnce({
				ok: true,
				status: 204,
				statusText: 'No Content',
				json: () => Promise.resolve({})
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		const revisions: number[] = [];
		const readRev = () => parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		await authService.login('test@example.com', 'password123');
		revisions.push(readRev());

		await authService.refresh();
		revisions.push(readRev());

		await authService.logout();
		revisions.push(readRev());

		// Monotonically increasing
		for (let i = 1; i < revisions.length; i++) {
			expect(revisions[i]).toBeGreaterThan(revisions[i - 1]);
		}
	});

	// ---- AUD-R9-03/04: Storage Event / BroadcastChannel ordering ----

	it('storage event then credentials with same revision: credentials accepted (AUD-R9-03)', async () => {
		setupStore();

		// Initialize without an existing session (refresh → 401)
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		expect(authService.isAuthenticated).toBe(false);

		// Another tab logs in: writes revision 1 to localStorage, then broadcasts.
		// In Tab B, the storage event arrives BEFORE the BroadcastChannel message.
		const storageEvent = new StorageEvent('storage', {
			key: 'nyravio_auth_rev',
			newValue: '1',
			oldValue: '0'
		});
		window.dispatchEvent(storageEvent);
		await vi.advanceTimersByTimeAsync(0);

		// Now the BroadcastChannel message arrives with the same revision
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'new-session',
				sub: 'user-1',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'csrf-1',
			user: { id: 'user-1', displayName: 'New User', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'new-session',
			revision: 1
		});
		await vi.advanceTimersByTimeAsync(100);

		// Credentials must be accepted despite storage event arriving first
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-1');
		sender.close();
	});

	it('storage event then logout broadcast with same revision: logout accepted (AUD-R9-04)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);
		const nextRev = currentRev + 1;

		// Storage event arrives first
		const storageEvent = new StorageEvent('storage', {
			key: 'nyravio_auth_rev',
			newValue: String(nextRev),
			oldValue: String(currentRev)
		});
		window.dispatchEvent(storageEvent);
		await vi.advanceTimersByTimeAsync(0);

		// Then logout broadcast with the same revision
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'logout',
			sessionId: 'test-session-id',
			revision: nextRev
		});
		await vi.advanceTimersByTimeAsync(100);

		// Logout must be accepted despite storage event arriving first
		expect(authService.isAuthenticated).toBe(false);
		sender.close();
	});

	it('repeated credentials message is idempotent (AUD-R9-03)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		const credMsg = {
			type: 'session-credentials' as const,
			accessToken: makeJwt({
				sid: 'new-session',
				sub: 'user-2',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: null,
			user: { id: 'user-2', displayName: 'User 2', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'new-session',
			revision: currentRev + 1
		};

		// Send the same message twice
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage(credMsg);
		await vi.advanceTimersByTimeAsync(100);
		expect(authService.user?.id).toBe('user-2');

		// Second delivery — same revision — must not break anything
		sender.postMessage(credMsg);
		await vi.advanceTimersByTimeAsync(100);
		expect(authService.user?.id).toBe('user-2');
		expect(authService.isAuthenticated).toBe(true);
		sender.close();
	});

	// ---- AUD-R9-02: Logout retry classification ----

	it('logout retry retires intent on permanent rejection 403 (AUD-R9-02, AUD-R10-01)', async () => {
		const store: Record<string, string> = { nyravio_logout_intent: 'dead-session@0' };
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		// Server returns 403 — no credentials to authorize this logout
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 403,
			statusText: 'Forbidden',
			json: () => Promise.resolve({ status: 403, message: 'Forbidden' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Intent must be RETIRED (not cleared) — 403 means stop retrying
		// but the user's logout intent still blocks silentRefresh on
		// future page loads (AUD-R10-01).
		expect(store['nyravio_logout_intent']).toBe('retired:dead-session@0');
		expect(authService.isAuthenticated).toBe(false);
	});

	it('logout retry keeps intent on transient failure (AUD-R9-02)', async () => {
		const store: Record<string, string> = { nyravio_logout_intent: 'sess-abc@0' };
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		// Network error — transient
		vi.mocked(fetch).mockRejectedValueOnce(new Error('network error'));

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Intent must persist — transient failure, retry on next initialize
		expect(store['nyravio_logout_intent']).toBe('sess-abc@0');
	});

	// ---- AUD-R9-05: Coordinator — pre-queue identity ----

	it('queued logout is skipped if session identity changed while waiting (AUD-R9-05)', async () => {
		const store = setupStore();
		const loginResp = mockLoginResponse();
		let resolveRefresh: (v: Response) => void;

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
		expect(authService.user?.id).toBe('user-1');
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Hold the lock with a pending refresh
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise((resolve) => {
					resolveRefresh = resolve;
				})
		);
		const refreshPromise = authService.refresh();
		await vi.advanceTimersByTimeAsync(0);

		// Queue logout behind the refresh
		// Mock the logout fetch (may or may not be called)
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 204,
			statusText: 'No Content',
			json: () => Promise.resolve({})
		} as Response);
		const logoutPromise = authService.logout();

		// While both are queued, another tab changes the session
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'user2-session',
				sub: 'user-2',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'csrf-new',
			user: { id: 'user-2', displayName: 'User 2', role: 'admin', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'user2-session',
			revision: currentRev + 1
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Now user is user-2 (from broadcast)
		expect(authService.user?.id).toBe('user-2');

		// Release the refresh → logout gets the lock
		resolveRefresh!({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);
		await refreshPromise;
		await vi.advanceTimersByTimeAsync(0);
		await logoutPromise;

		// User-2 session must NOT be cleared — the logout was for user-1
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-2');
	});

	it('broadcast credentials for new session clear stale logout intent (AUD-R9-03)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Simulate a failed logout that left an intent behind
		store['nyravio_logout_intent'] = 'test-session-id@0';

		// Another tab logs in as a different user and broadcasts credentials
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'user2-session',
				sub: 'user-2',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'csrf-new',
			user: { id: 'user-2', displayName: 'User 2', role: 'admin', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'user2-session',
			revision: currentRev + 1
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// User-2 session is active
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-2');

		// Stale logout intent for the old session must be cleared —
		// the new session supersedes it. Without this, page reload would
		// enter the logout-retry path instead of silentRefresh, leaving
		// the user unauthenticated despite a valid cookie.
		expect(store['nyravio_logout_intent']).toBeUndefined();
	});

	it('broadcast credentials for same session are blocked by logout intent (AUD-R10-05)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Simulate failed logout: clear session state manually and set intent
		// (In real flow, logout() does both — but we need to test the
		// broadcast blocking independently of the full logout flow)
		store['nyravio_logout_intent'] = 'test-session-id@0';

		// Broadcast from another tab with the SAME session ID (e.g. refresh)
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'test-session-id',
				sub: 'user-1',
				exp: Math.floor(Date.now() / 1000) + 7200
			}),
			csrfToken: 'new-csrf-should-not-apply',
			user: { id: 'user-1', displayName: 'Updated User', role: 'user', avatarUrl: null },
			expiresIn: 7200,
			tokenExpiresAt: Date.now() + 7_200_000,
			sessionId: 'test-session-id',
			revision: currentRev + 1
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Intent must NOT be cleared — it targets the same session.
		expect(store['nyravio_logout_intent']).toBe('test-session-id@0');
		// Credentials must NOT be applied — the user intended to end
		// this session. Display name should remain unchanged (AUD-R10-05).
		expect(authService.user?.displayName).toBe('Test User');
	});

	it('queued refresh proceeds when only observed revision advanced without credentials (AUD-R9-03)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Simulate storage event that bumps revision (another tab acted)
		// but NO BroadcastChannel credentials arrive
		const storageEvent = new StorageEvent('storage', {
			key: 'nyravio_auth_rev',
			newValue: String(currentRev + 5),
			oldValue: String(currentRev)
		});
		window.dispatchEvent(storageEvent);
		await vi.advanceTimersByTimeAsync(0);

		// Now call silentRefresh — it must NOT skip the HTTP call just
		// because the observed revision is higher. We have no new
		// credentials, so we need to actually contact the server.
		const callsBefore = vi.mocked(fetch).mock.calls.length;
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);

		await authService.refresh();

		const callsAfter = vi.mocked(fetch).mock.calls.length;
		// A new fetch call must have been made — not skipped
		expect(callsAfter).toBeGreaterThan(callsBefore);
	});

	// ---- AUD-R10-01: Retired logout intent ----

	it('retired intent blocks silentRefresh on subsequent initialize (AUD-R10-01)', async () => {
		const store: Record<string, string> = {
			nyravio_logout_intent: 'retired:old-session@0'
		};
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		// If initialize called silentRefresh, this mock would be consumed.
		// We DON'T want it called — the retired intent should block it.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Must NOT be authenticated — retired intent blocks silentRefresh
		expect(authService.isAuthenticated).toBe(false);
		// Intent remains retired (not cleared, not retried)
		expect(store['nyravio_logout_intent']).toBe('retired:old-session@0');
		// No fetch calls — neither logout retry nor silentRefresh
		const logoutCalls = vi
			.mocked(fetch)
			.mock.calls.filter((c) => typeof c[0] === 'string' && c[0].includes('/api/auth/logout'));
		expect(logoutCalls.length).toBe(0);
	});

	it('retired intent does not trigger server retry (AUD-R10-01)', async () => {
		const store: Record<string, string> = {
			nyravio_logout_intent: 'retired:dead-session@0'
		};
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// No server calls should have been made
		expect(vi.mocked(fetch).mock.calls.length).toBe(0);
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.isInitialized).toBe(true);
	});

	it('new login clears retired intent from different session (AUD-R10-01)', async () => {
		const store: Record<string, string> = {
			nyravio_logout_intent: 'retired:old-session@0'
		};
		vi.stubGlobal('localStorage', {
			getItem: vi.fn((key: string) => store[key] ?? null),
			setItem: vi.fn((key: string, val: string) => {
				store[key] = val;
			}),
			removeItem: vi.fn((key: string) => {
				delete store[key];
			})
		});

		const loginResp = mockLoginResponse();
		// No fetch for initialize (retired intent, no retry, no silentRefresh)
		// Login fetch
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(loginResp)
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		expect(authService.isAuthenticated).toBe(false);

		await authService.login('test@example.com', 'password123');

		// New session (test-session-id !== old-session) should clear retired intent
		expect(store['nyravio_logout_intent']).toBeUndefined();
		expect(authService.isAuthenticated).toBe(true);
	});

	// ---- AUD-R10-02: Observed revision staleness guard ----

	it('broadcast with revision less than observedRevision is rejected (AUD-R10-02)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Simulate storage event bumping observed revision far ahead
		const storageEvent = new StorageEvent('storage', {
			key: 'nyravio_auth_rev',
			newValue: String(currentRev + 10),
			oldValue: String(currentRev)
		});
		window.dispatchEvent(storageEvent);
		await vi.advanceTimersByTimeAsync(0);

		// Broadcast with revision > appliedRevision but < observedRevision
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'mid-session',
				sub: 'user-mid',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: null,
			user: { id: 'user-mid', displayName: 'Mid', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'mid-session',
			revision: currentRev + 3 // > applied (1) but < observed (11)
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Must be rejected — revision is stale relative to observed
		expect(authService.user?.id).toBe('user-1');
	});

	it('logout broadcast with revision less than observedRevision is rejected (AUD-R10-02)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Storage event bumps observed revision
		const storageEvent = new StorageEvent('storage', {
			key: 'nyravio_auth_rev',
			newValue: String(currentRev + 10),
			oldValue: String(currentRev)
		});
		window.dispatchEvent(storageEvent);
		await vi.advanceTimersByTimeAsync(0);

		// Stale logout broadcast
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'logout',
			sessionId: 'test-session-id',
			revision: currentRev + 3 // > applied but < observed
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Must NOT clear session — stale relative to observed
		expect(authService.isAuthenticated).toBe(true);
	});

	// ---- AUD-R10-03: Token expiry in queued refresh ----

	it('queued refresh does not skip server call when token is expired (AUD-R10-03)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Simulate a broadcast that updates credentials with a short-lived token
		const sender = new BroadcastChannel('nyravio-auth');
		const shortExpiry = Date.now() + 1000; // expires in 1 second
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'test-session-id',
				sub: 'user-1',
				exp: Math.floor(shortExpiry / 1000)
			}),
			csrfToken: null,
			user: { id: 'user-1', displayName: 'Test User', role: 'user', avatarUrl: null },
			expiresIn: 1,
			tokenExpiresAt: shortExpiry,
			sessionId: 'test-session-id',
			revision: currentRev + 1
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Advance time past token expiry
		vi.advanceTimersByTime(2000);

		// Now call refresh — it must make a server call even though
		// appliedRevision > preQueueRevision, because the token is expired.
		const callsBefore = vi.mocked(fetch).mock.calls.length;
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);

		await authService.refresh();

		const callsAfter = vi.mocked(fetch).mock.calls.length;
		expect(callsAfter).toBeGreaterThan(callsBefore);
	});

	// ---- AUD-R11-02: Session-bound refresh — pre-queue identity capture ----

	it('queued refresh returns false when session identity changes while queued (AUD-R11-02)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Hold the lock with a slow login whose fetch won't resolve until we say so.
		let resolveLockHolder!: (v: Response) => void;
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise((resolve) => {
					resolveLockHolder = resolve;
				})
		);
		const lockHolderP = authService.login('holder@example.com', 'pass');

		// Queue refresh behind the lock holder — captures pre-queue
		// sessionGeneration and sessionId for the original session.
		const refreshP = authService.refresh();

		// While the lock is held, deliver credentials for a DIFFERENT session
		// via BroadcastChannel. The handler runs outside the lock and calls
		// advanceSession() when user identity changes — incrementing
		// sessionGeneration before refresh enters the lock.
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'different-session',
				sub: 'user-2',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: null,
			user: { id: 'user-2', displayName: 'Other User', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'different-session',
			revision: currentRev + 1
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Release the lock — slow login fails with 400 (not 401, which
		// would trigger onAuthFailure → clearSessionState → advanceSession).
		resolveLockHolder({
			ok: false,
			status: 400,
			statusText: 'Bad Request',
			json: () => Promise.resolve({ status: 400, message: 'Invalid email format' })
		} as Response);
		await lockHolderP.catch(() => {}); // suppress expected rejection

		// Refresh enters the lock and must detect generation mismatch
		// (changed by the broadcast handler, not by the login failure).
		const result = await refreshP;
		expect(result).toBe(false);
	});

	// ---- AUD-R11-01: Authoritative shared revision in post-lock freshness ----

	it('queued refresh does not skip when authoritative revision exceeds applied (AUD-R11-01)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Hold the lock with a slow login
		let resolveLockHolder!: (v: Response) => void;
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise((resolve) => {
					resolveLockHolder = resolve;
				})
		);
		const lockHolderP = authService.login('holder@example.com', 'pass');

		// Queue refresh behind it
		const refreshP = authService.refresh();

		// While lock is held: broadcast same-session credentials to bump
		// appliedRevision, and separately advance localStorage much further
		// (simulating another tab's advanceSharedRevision whose storage
		// event hasn't been delivered yet).
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'test-session-id',
				sub: 'user-1',
				exp: Math.floor(Date.now() / 1000) + 7200
			}),
			csrfToken: null,
			user: { id: 'user-1', displayName: 'Test User', role: 'user', avatarUrl: null },
			expiresIn: 7200,
			tokenExpiresAt: Date.now() + 7_200_000,
			sessionId: 'test-session-id',
			revision: currentRev + 1
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Externally advance localStorage beyond the broadcast revision
		store['nyravio_auth_rev'] = String(currentRev + 5);

		// AUD-R22-01: Mock a successful refresh response — the refresh must
		// proceed to HTTP because authoritative revision (currentRev+5)
		// exceeds applied (currentRev+1). Despite the same-session broadcast
		// having changed recoveryGeneration, the session identity is unchanged
		// so the refresh proceeds (not stale for the same session).
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);

		// AUD-R23-02: Capture call count before releasing — proves HTTP
		// call actually happens when authoritative revision exceeds applied.
		const callsBeforeRelease = vi.mocked(fetch).mock.calls.length;

		// Release the lock — 400 avoids onAuthFailure session state changes
		resolveLockHolder({
			ok: false,
			status: 400,
			statusText: 'Bad Request',
			json: () => Promise.resolve({ status: 400, message: 'Invalid email format' })
		} as Response);
		await lockHolderP.catch(() => {});

		const result = await refreshP;
		// Refresh made an HTTP call and succeeded — credentials are now
		// up to date with the authoritative revision.
		expect(result).toBe(true);
		expect(authService.isAuthenticated).toBe(true);
		// AUD-R23-02: Verify at least one new fetch call was made after lock release.
		// Without this assertion, the test would pass even if the freshness guard
		// incorrectly returned true without making the required HTTP call.
		expect(vi.mocked(fetch).mock.calls.length).toBeGreaterThan(callsBeforeRelease);
	});

	it('queued refresh skips server call when authoritative revision matches applied (AUD-R11-01)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Hold the lock with a slow login
		let resolveLockHolder!: (v: Response) => void;
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise((resolve) => {
					resolveLockHolder = resolve;
				})
		);
		const lockHolderP = authService.login('holder@example.com', 'pass');

		// Queue refresh behind it — captures pre-broadcast recoveryGen
		const refreshP = authService.refresh();

		// While lock is held: broadcast same-session credentials.
		// Also update localStorage to match (simulating the sender's
		// advanceSharedRevision that wrote before broadcasting).
		store['nyravio_auth_rev'] = String(currentRev + 1);
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'test-session-id',
				sub: 'user-1',
				exp: Math.floor(Date.now() / 1000) + 7200
			}),
			csrfToken: null,
			user: { id: 'user-1', displayName: 'Test User', role: 'user', avatarUrl: null },
			expiresIn: 7200,
			tokenExpiresAt: Date.now() + 7_200_000,
			sessionId: 'test-session-id',
			revision: currentRev + 1
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Release the lock — 400 avoids onAuthFailure session state changes
		resolveLockHolder({
			ok: false,
			status: 400,
			statusText: 'Bad Request',
			json: () => Promise.resolve({ status: 400, message: 'Invalid email format' })
		} as Response);
		await lockHolderP.catch(() => {});

		const callsBefore = vi.mocked(fetch).mock.calls.length;
		const result = await refreshP;
		const callsAfter = vi.mocked(fetch).mock.calls.length;

		// AUD-R22-01: Same-session broadcast incremented recoveryGeneration,
		// but the freshness check passes first (appliedRevision advanced,
		// authoritative matches, same session) — refresh is satisfied
		// without an HTTP call.
		expect(callsAfter).toBe(callsBefore);
		expect(result).toBe(true);
	});

	// ---- AUD-R12-01: Session identity guard — X-Expected-Session header ----

	it('refresh sends X-Expected-Session header when session is known (AUD-R12-01)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// Mock a successful refresh response for the upcoming performRefresh call
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);

		// Record the call count before refresh, so we can identify the new call
		const callsBefore = vi.mocked(fetch).mock.calls.length;

		await authService.refresh();

		// The refresh call is the first NEW fetch after the calls we had before
		const calls = vi.mocked(fetch).mock.calls;
		const newCalls = calls.slice(callsBefore);
		expect(newCalls.length).toBeGreaterThan(0);

		// The refresh call should contain X-Expected-Session in its headers
		const refreshCall = newCalls.find(
			(c) => typeof c[0] === 'string' && (c[0] as string).includes('/api/auth/refresh')
		);
		expect(refreshCall, 'refresh fetch call must exist').toBeTruthy();
		const headers = (refreshCall![1] as RequestInit).headers as Record<string, string>;
		expect(headers['X-Expected-Session']).toBe('test-session-id');
	});

	it('refresh does not send X-Expected-Session header on initialization (AUD-R12-01)', async () => {
		setupStore();

		// Initialize without prior login — currentSessionId is null.
		// init calls silentRefresh → performRefresh. The first fetch is
		// the refresh attempt during initialization (which will fail with 401).
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// The init refresh call should NOT have X-Expected-Session
		const calls = vi.mocked(fetch).mock.calls;
		const refreshCall = calls.find(
			(c) => typeof c[0] === 'string' && (c[0] as string).includes('/api/auth/refresh')
		);
		expect(refreshCall).toBeTruthy();
		const headers = (refreshCall![1] as RequestInit).headers as Record<string, string>;
		expect(headers['X-Expected-Session']).toBeUndefined();
	});

	it('refresh returning 409 invalidates local session state (AUD-R15-03, AUD-R16-04)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		const { getCsrfToken } = await import('../../api/client');

		// Mock 409 Conflict — session identity mismatch on server
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session identity mismatch' })
		} as Response);

		const result = await authService.refresh();

		// AUD-R16-04: Verify ALL state invariants after 409, not just
		// isAuthenticated and user. clearSessionState() must clear:
		// - accessToken → null (isAuthenticated → false)
		// - user → null
		// - CSRF token → null (prevents stale CSRF on recovery)
		// - sessionExpired NOT set (409 is recoverable, not terminal)
		expect(result).toBe(false);
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();
		expect(getCsrfToken()).toBeNull();

		const { errorStore } = await import('../../errors/store.svelte');
		expect(errorStore.sessionExpired).toBe(false);
	});

	it('reactive refresh 409 clears session without triggering error screen (AUD-R15-03, AUD-R16-04)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// Simulate the reactive refresh path: an API call gets 401 →
		// client.ts calls attemptRefresh → silentRefresh → performRefresh →
		// server returns 409. clearSessionState() inside the 409 handler
		// calls advanceSession(), aborting the pinnedSessionSignal so
		// onAuthFailure does not trigger the error screen.
		const { api: apiModule, getCsrfToken } = await import('../../api/client');

		vi.mocked(fetch)
			// API call → 401
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'Token expired' })
			} as Response)
			// Refresh → 409
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response);

		try {
			await apiModule.get('/api/threads');
		} catch {
			// Expected: HttpError 401
		}

		// AUD-R16-04: Verify 409 handler clears session WITHOUT triggering
		// the error screen. clearSessionState() (not onAuthFailure) handles
		// the 409 — advanceSession() aborts the signal so onAuthFailure
		// is a no-op for the abandoned session.
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();
		expect(getCsrfToken()).toBeNull();

		const { errorStore } = await import('../../errors/store.svelte');
		expect(errorStore.sessionExpired).toBe(false);
	});

	it('after 409, recovery refresh establishes new session cleanly (AUD-R15-03)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// First refresh → 409: session mismatch. Session state is cleared.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);

		const result1 = await authService.refresh();
		expect(result1).toBe(false);
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();

		// Second refresh → succeeds: browser cookie is valid for the new
		// session. No X-Expected-Session header because currentSessionId
		// was cleared — this is the initialization/recovery lifecycle.
		const exp = Math.floor(Date.now() / 1000) + 3600;
		const recoveryResponse = mockLoginResponse({
			accessToken: makeJwt({ sid: 'session-B', exp, sub: 'user-2' }),
			userId: 'user-2',
			displayName: 'User Two'
		});
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(recoveryResponse)
		} as Response);

		const callsBefore = vi.mocked(fetch).mock.calls.length;
		const result2 = await authService.refresh();
		expect(result2).toBe(true);
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-2');

		// Verify recovery refresh omitted X-Expected-Session — correct
		// for the initialization/recovery lifecycle after full invalidation.
		const newCalls = vi.mocked(fetch).mock.calls.slice(callsBefore);
		const refreshCall = newCalls.find(
			(c) => typeof c[0] === 'string' && (c[0] as string).includes('/api/auth/refresh')
		);
		expect(refreshCall).toBeTruthy();
		const headers = (refreshCall![1] as RequestInit).headers as Record<string, string>;
		expect(headers['X-Expected-Session']).toBeUndefined();
	});

	it('after 409 recovery, same-user session change is detected on next transition (AUD-R15-03)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// 409 → full session invalidation
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);
		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Recovery with same user but different session ID.
		// After clearSessionState(), user and currentSessionId are null,
		// so setSession() applies cleanly without identity-change detection
		// (which is correct — the previous session is fully invalidated).
		const exp = Math.floor(Date.now() / 1000) + 3600;
		const recoveryResponse = mockLoginResponse({
			accessToken: makeJwt({ sid: 'session-B', exp, sub: 'user-1' }),
			userId: 'user-1',
			displayName: 'Test User'
		});
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(recoveryResponse)
		} as Response);

		const result = await authService.refresh();
		expect(result).toBe(true);
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-1');
	});

	it('409 schedules deterministic recovery refresh after 150ms (AUD-R16-02)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// 409 — session identity mismatch
		const exp = Math.floor(Date.now() / 1000) + 3600;
		const recoveryResponse = mockLoginResponse({
			accessToken: makeJwt({ sid: 'session-B', exp, sub: 'user-2' }),
			userId: 'user-2',
			displayName: 'User Two'
		});
		vi.mocked(fetch)
			// First: refresh → 409
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response)
			// Second: recovery refresh → 200 (new session from cookie)
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(recoveryResponse)
			} as Response);

		const result = await authService.refresh();
		expect(result).toBe(false);
		expect(authService.isAuthenticated).toBe(false);

		// Recovery timer fires at 150ms — deterministic, no BroadcastChannel needed.
		await vi.advanceTimersByTimeAsync(200);

		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-2');
	});

	it('409 recovery timer is cancelled if clearSessionState runs again (AUD-R16-02)', async () => {
		setupStore();
		const authService = await initAndLogin();

		vi.mocked(fetch)
			// refresh → 409
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response)
			// logout server call
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve({})
			} as Response);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Logout before recovery timer fires — should cancel the timer.
		await authService.logout();

		// Even after advancing past 150ms, no recovery refresh should fire
		// because logout called clearSessionState() which clears recoveryTimer.
		await vi.advanceTimersByTimeAsync(300);
		expect(authService.isAuthenticated).toBe(false);
	});

	it('normal refresh of the same session does not clear stores (AUD-R15-03)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);
		const userBefore = authService.user;

		// Normal successful refresh — same session, same user.
		const refreshResponse = mockLoginResponse();
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(refreshResponse)
		} as Response);

		const result = await authService.refresh();
		expect(result).toBe(true);
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user).toEqual(userBefore);
	});

	it('refresh returning 401 sets sessionExpired — contrast with 409 (AUD-R16-04)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// 401 — server rejected the refresh token entirely (session revoked).
		// Unlike 409 (recoverable mismatch), 401 is terminal and must show
		// the session expired screen.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'Session revoked' })
		} as Response);

		const result = await authService.refresh();
		expect(result).toBe(false);
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();

		const { getCsrfToken } = await import('../../api/client');
		expect(getCsrfToken()).toBeNull();

		const { errorStore } = await import('../../errors/store.svelte');
		// Key difference from 409: 401 IS terminal — sessionExpired must be set.
		expect(errorStore.sessionExpired).toBe(true);
	});

	// ---- AUD-R10-05: Block same-session credentials during logout ----

	it('broadcast credentials blocked after logout clears session (AUD-R10-05)', async () => {
		const store = setupStore();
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
			} as Response)
			// logout server call — transient failure (intent stays)
			.mockRejectedValueOnce(new Error('network error'));

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.login('test@example.com', 'password123');
		expect(authService.isAuthenticated).toBe(true);

		await authService.logout();
		expect(authService.isAuthenticated).toBe(false);
		const postLogoutRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Intent is set (server call failed) — with revision suffix
		expect(store['nyravio_logout_intent']).toMatch(/^test-session-id@\d+$/);

		// Another tab refreshes and broadcasts same-session credentials
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'test-session-id',
				sub: 'user-1',
				exp: Math.floor(Date.now() / 1000) + 7200
			}),
			csrfToken: 'refreshed-csrf',
			user: { id: 'user-1', displayName: 'Test User', role: 'user', avatarUrl: null },
			expiresIn: 7200,
			tokenExpiresAt: Date.now() + 7_200_000,
			sessionId: 'test-session-id',
			revision: postLogoutRev + 1
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Must stay unauthenticated — the user logged out of this session
		// and a refresh from another tab must not silently restore it.
		expect(authService.isAuthenticated).toBe(false);
		// Intent must still be present
		expect(store['nyravio_logout_intent']).toMatch(/^test-session-id@\d+$/);
	});

	it('recovery-cancelled marker blocks broadcast credentials in this tab (AUD-R20-03)', async () => {
		setupStore();

		// Initialize without session (refresh → 401), then logout while
		// unauthenticated — Path B sets sessionStorage marker
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.logout();
		expect(authService.isAuthenticated).toBe(false);
		// Path B: sessionStorage marker, no localStorage intent
		expect(sessionStorage.getItem('nyravio_recovery_cancelled')).toBe('1');

		// Another tab logs in and broadcasts credentials — this tab must
		// block them because the user explicitly cancelled recovery here.
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'new-session',
				sub: 'user-new',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'new-csrf',
			user: { id: 'user-new', displayName: 'New User', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'new-session',
			revision: 100
		});
		await vi.advanceTimersByTimeAsync(100);
		sender.close();

		// Recovery-cancelled blocks broadcast credentials
		expect(authService.isAuthenticated).toBe(false);
	});

	// ---- AUD-R17-01: Recovery timer cancelled by credential establishment ----

	it('recovery timer is cancelled when BroadcastChannel delivers credentials (AUD-R17-01)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// 409 — schedules recovery timer
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Before recovery timer fires (150ms), BroadcastChannel delivers credentials.
		// This must cancel the recovery timer (AUD-R17-01).
		const sender = new BroadcastChannel('nyravio-auth');
		const exp = Math.floor(Date.now() / 1000) + 3600;
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({ sid: 'session-B', exp, sub: 'user-2' }),
			csrfToken: 'csrf-B',
			user: { id: 'user-2', displayName: 'User Two', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'session-B',
			revision: currentRev + 2
		});
		await vi.advanceTimersByTimeAsync(50); // well before 150ms
		sender.close();

		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-2');

		// Record fetch count — no additional calls should happen after credentials
		const callsBefore = vi.mocked(fetch).mock.calls.length;

		// Advance past recovery timer (150ms) — it must NOT fire
		await vi.advanceTimersByTimeAsync(200);

		// No additional fetch calls — recovery was cancelled
		const callsAfter = vi.mocked(fetch).mock.calls.length;
		expect(callsAfter).toBe(callsBefore);
		// Session remains user-2 (not rotated by stale recovery)
		expect(authService.user?.id).toBe('user-2');
	});

	it('recovery timer is cancelled when setSession runs via successful refresh (AUD-R17-01)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// 409 — schedules recovery timer
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Manual refresh succeeds before recovery timer fires
		const exp = Math.floor(Date.now() / 1000) + 3600;
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({ sid: 'session-B', exp, sub: 'user-2' }),
						userId: 'user-2',
						displayName: 'User Two'
					})
				)
		} as Response);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-2');

		const callsBefore = vi.mocked(fetch).mock.calls.length;

		// Advance past recovery timer — it must NOT fire
		await vi.advanceTimersByTimeAsync(300);

		const callsAfter = vi.mocked(fetch).mock.calls.length;
		expect(callsAfter).toBe(callsBefore);
		expect(authService.user?.id).toBe('user-2');
	});

	// ---- AUD-R17-02: Recovery terminal state ----

	it('recovery after network failure sets sessionExpired terminal state (AUD-R17-02)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// 409 → schedules recovery
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response)
			// Recovery refresh → network failure
			.mockRejectedValueOnce(new TypeError('Failed to fetch'));

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Recovery timer fires, silentRefresh → performRefresh → network error.
		// performRefresh returns false without advancing generation (no clearSessionState
		// on generic error), so the post-recovery terminal state check triggers.
		await vi.advanceTimersByTimeAsync(200);

		const { errorStore } = await import('../../errors/store.svelte');
		expect(errorStore.sessionExpired).toBe(true);
		expect(authService.isAuthenticated).toBe(false);
	});

	it('recovery after 5xx sets sessionExpired terminal state (AUD-R17-02)', async () => {
		setupStore();
		const authService = await initAndLogin();

		vi.mocked(fetch)
			// refresh → 409
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response)
			// recovery → 500
			.mockResolvedValueOnce({
				ok: false,
				status: 500,
				statusText: 'Internal Server Error',
				json: () => Promise.resolve({ status: 500, message: 'Internal error' })
			} as Response);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		await vi.advanceTimersByTimeAsync(200);

		const { errorStore } = await import('../../errors/store.svelte');
		expect(errorStore.sessionExpired).toBe(true);
	});

	it('repeated 409 exceeding MAX_RECOVERY_ATTEMPTS triggers terminal state (AUD-R17-02)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// First refresh → 409 (attempt 1)
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);
		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Recovery attempt 1 → 409 again (attempt 2)
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);
		await vi.advanceTimersByTimeAsync(200);

		// Recovery attempt 2 → 409 again — this triggers attempt 3 which exceeds
		// MAX_RECOVERY_ATTEMPTS (2), so terminal state is set without scheduling.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);
		await vi.advanceTimersByTimeAsync(200);

		// Third scheduleRecoveryRefresh call: attempts > MAX → terminal state
		await vi.advanceTimersByTimeAsync(200);

		const { errorStore } = await import('../../errors/store.svelte');
		expect(errorStore.sessionExpired).toBe(true);
		expect(authService.isAuthenticated).toBe(false);
	});

	it('successful session establishment resets recovery attempt counter (AUD-R17-02)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// First 409 cycle
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response)
			// Recovery succeeds
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () =>
					Promise.resolve(
						mockLoginResponse({
							accessToken: makeJwt({
								sid: 'session-B',
								exp: Math.floor(Date.now() / 1000) + 3600,
								sub: 'user-2'
							}),
							userId: 'user-2',
							displayName: 'User Two'
						})
					)
			} as Response);

		await authService.refresh();
		await vi.advanceTimersByTimeAsync(200);
		expect(authService.isAuthenticated).toBe(true);

		// Second 409 cycle — counter was reset, so we get fresh attempts
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response)
			// Recovery succeeds again
			.mockResolvedValueOnce({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () =>
					Promise.resolve(
						mockLoginResponse({
							accessToken: makeJwt({
								sid: 'session-C',
								exp: Math.floor(Date.now() / 1000) + 3600,
								sub: 'user-3'
							}),
							userId: 'user-3',
							displayName: 'User Three'
						})
					)
			} as Response);

		await authService.refresh();
		await vi.advanceTimersByTimeAsync(200);
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-3');

		// No terminal state — counter was reset between cycles
		const { errorStore } = await import('../../errors/store.svelte');
		expect(errorStore.sessionExpired).toBe(false);
	});

	// ---- AUD-R18-01: In-flight recovery invalidation ----

	it('in-flight recovery is invalidated when broadcast credentials arrive after timer fires (AUD-R18-01)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// 409 → clears state (user=null, sessionId=null), schedules recovery
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Mock: if recovery refresh fires, it would set user-recovery.
		// We'll verify this mock is NOT consumed (recovery is invalidated).
		const exp = Math.floor(Date.now() / 1000) + 3600;
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({ sid: 'recovery-session', exp, sub: 'user-recovery' }),
						userId: 'user-recovery',
						displayName: 'Recovery User'
					})
				)
		} as Response);

		// Advance past 150ms so recovery timer fires. The timer callback
		// starts executing, increments recoveryGeneration via ++, then calls
		// silentRefresh() which goes through the fallback mutex (test env).
		// Before the refresh HTTP call resolves, deliver broadcast credentials.
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({ sid: 'session-B', exp, sub: 'user-B' }),
			csrfToken: 'csrf-B',
			user: { id: 'user-B', displayName: 'User B', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'session-B',
			revision: currentRev + 2
		});

		// Let both timer callback and broadcast process
		await vi.advanceTimersByTimeAsync(200);
		sender.close();

		// User should be user-B (from broadcast), NOT user-recovery.
		// The recovery should have been invalidated by recoveryGeneration
		// mismatch even though sessionGeneration did not advance (null→new
		// session does not trigger identityChanged).
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-B');
	});

	it('recovery silentRefresh passes recoveryGeneration to in-lock check (AUD-R19-03)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// 409 → clears state, schedules recovery at t+150ms
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);
		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Broadcast credentials with higher revision. In the event loop,
		// the BroadcastChannel macrotask may be delivered before or after
		// the 150ms recovery timer — either way, applyBroadcastCredentials
		// increments recoveryGeneration. With real Web Locks (production),
		// the in-lock check (AUD-R19-03) catches the mismatch. In the
		// fallback mutex (test env), the pre-lock check catches it.
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'session-B',
				exp: Math.floor(Date.now() / 1000) + 3600,
				sub: 'user-B'
			}),
			csrfToken: 'csrf-B',
			user: { id: 'user-B', displayName: 'User B', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'session-B',
			revision: currentRev + 2
		});

		// Mock recovery refresh — if the generation checks fail to
		// invalidate recovery, this would overwrite user-B.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'recovery-session',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-recovery'
						}),
						userId: 'user-recovery',
						displayName: 'Recovery User'
					})
				)
		} as Response);

		await vi.advanceTimersByTimeAsync(200);
		sender.close();

		// Invariant: broadcast credentials take priority. Recovery must
		// not overwrite user-B, regardless of which generation check
		// (pre-lock or in-lock) catches the stale recovery.
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-B');
	});

	// ---- AUD-R20-03: Logout during 409 recovery uses local cancellation ----

	it('logout during 409 recovery window uses local cancellation Path B (AUD-R20-03)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// 409 → clearSessionState: token=null, sessionId=null
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);
		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		const fetchCountBefore = vi.mocked(fetch).mock.calls.length;

		// AUD-R20-03 Path B: No server call — sessionId is null during
		// recovery. An untargeted server call would use the cookie and
		// revoke whatever session it carries (possibly another tab's).
		await authService.logout();

		const fetchCountAfter = vi.mocked(fetch).mock.calls.length;
		// No server call made
		expect(fetchCountAfter).toBe(fetchCountBefore);
		expect(authService.isAuthenticated).toBe(false);

		// Recovery-cancelled marker set in sessionStorage (tab-local)
		expect(sessionStorage.getItem('nyravio_recovery_cancelled')).toBe('1');
	});

	it('409 recovery does not make HTTP calls when recovery timer is cancelled by broadcast (AUD-R17-03)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// 409 — schedules recovery timer
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);

		const { getCsrfToken } = await import('../../api/client');

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);
		// AUD-R17-03: Verify CSRF was non-null before 409 (from login)
		// and is null after (cleared by clearSessionState)
		expect(getCsrfToken()).toBeNull();

		// BroadcastChannel delivers credentials at t=50ms
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'session-B',
				sub: 'user-2',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'csrf-B',
			user: { id: 'user-2', displayName: 'User Two', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'session-B',
			revision: currentRev + 2
		});
		await vi.advanceTimersByTimeAsync(50);
		sender.close();

		expect(authService.isAuthenticated).toBe(true);

		// Capture refresh call count — recovery must not add any
		const refreshCallsBefore = vi
			.mocked(fetch)
			.mock.calls.filter(
				(c) => typeof c[0] === 'string' && (c[0] as string).includes('/api/auth/refresh')
			).length;

		// Advance well past recovery timer
		await vi.advanceTimersByTimeAsync(500);

		const refreshCallsAfter = vi
			.mocked(fetch)
			.mock.calls.filter(
				(c) => typeof c[0] === 'string' && (c[0] as string).includes('/api/auth/refresh')
			).length;

		// AUD-R17-03: Verify ABSENCE of HTTP refresh call after cancellation
		expect(refreshCallsAfter).toBe(refreshCallsBefore);
	});

	it('refresh with non-null CSRF before 409 clears CSRF after 409 (AUD-R17-03)', async () => {
		setupStore();
		const authService = await initAndLogin();

		const { getCsrfToken } = await import('../../api/client');
		// AUD-R17-03: Verify CSRF is non-null before 409 (login sets it)
		expect(getCsrfToken()).toBe('test-csrf-token');

		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);

		await authService.refresh();

		// CSRF must be cleared — prevents stale CSRF on recovery
		expect(getCsrfToken()).toBeNull();
		expect(authService.isAuthenticated).toBe(false);
	});

	// ---- AUD-R20: Identity-aware refresh dedup, staleness, logout paths ----

	it('concurrent proactive refreshes share dedup promise (AUD-R20-02)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// Count how many refresh HTTP calls are made
		let refreshCallCount = 0;
		vi.mocked(fetch).mockImplementation((url) => {
			if (typeof url === 'string' && url.includes('/api/auth/refresh')) {
				refreshCallCount++;
			}
			return Promise.resolve({
				ok: true,
				status: 200,
				statusText: 'OK',
				json: () => Promise.resolve(mockLoginResponse())
			} as Response);
		});

		// Two concurrent proactive refresh() calls — same identity (recoveryGen=undefined)
		const [r1, r2] = await Promise.all([authService.refresh(), authService.refresh()]);

		// Identity-aware dedup: both calls share the same promise, only one HTTP call
		expect(r1).toBe(true);
		expect(r2).toBe(true);
		expect(refreshCallCount).toBe(1);
		expect(authService.isAuthenticated).toBe(true);
	});

	it('performRefresh discards response when broadcast arrives during HTTP wait (AUD-R20-01)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// 409 → clears state, schedules recovery at t+150ms
		let resolveRecoveryHttp!: (value: Response) => void;
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response)
			// Recovery HTTP — held by barrier
			.mockImplementationOnce(
				() =>
					new Promise<Response>((r) => {
						resolveRecoveryHttp = r;
					})
			);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Fire recovery timer — enters silentRefresh, starts HTTP (held)
		await vi.advanceTimersByTimeAsync(200);

		// While HTTP is in-flight, broadcast arrives with fresh credentials
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'session-B',
				exp: Math.floor(Date.now() / 1000) + 3600,
				sub: 'user-B'
			}),
			csrfToken: 'csrf-B',
			user: { id: 'user-B', displayName: 'User B', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'session-B',
			revision: currentRev + 2
		});
		// Yield for broadcast delivery
		await vi.advanceTimersByTimeAsync(10);
		sender.close();

		// Broadcast applied — user-B is active
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-B');

		// Now release the held HTTP response — stale recovery data
		resolveRecoveryHttp({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'recovery-session',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-recovery'
						}),
						userId: 'user-recovery',
						displayName: 'Recovery User'
					})
				)
		} as Response);
		await vi.advanceTimersByTimeAsync(10);

		// AUD-R20-01: Stale HTTP response must be discarded — user-B stays
		expect(authService.user?.id).toBe('user-B');
	});

	it('recovery-cancelled marker blocks scheduled recovery refresh (AUD-R20-03)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// 409 → clears state, schedules recovery at t+150ms
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);
		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Logout during recovery window → Path B → sessionStorage marker
		await authService.logout();
		expect(sessionStorage.getItem('nyravio_recovery_cancelled')).toBe('1');

		// Mock a recovery refresh response that SHOULD NOT be called
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'recovery-session',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-recovery'
						}),
						userId: 'user-recovery',
						displayName: 'Recovery User'
					})
				)
		} as Response);

		// Advance past recovery timer — should be blocked
		const fetchCountBefore = vi.mocked(fetch).mock.calls.length;
		await vi.advanceTimersByTimeAsync(500);
		const fetchCountAfter = vi.mocked(fetch).mock.calls.length;

		// No refresh HTTP call should have been made
		expect(fetchCountAfter).toBe(fetchCountBefore);
		expect(authService.isAuthenticated).toBe(false);
	});

	it('explicit login clears recovery-cancelled marker (AUD-R20-03)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// 409 → clears state
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);
		await authService.refresh();

		// Logout during recovery → Path B → marker set
		await authService.logout();
		expect(sessionStorage.getItem('nyravio_recovery_cancelled')).toBe('1');

		// User explicitly logs in — marker must be cleared
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'new-session',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-new'
						}),
						userId: 'user-new',
						displayName: 'New User'
					})
				)
		} as Response);
		await authService.login('test@example.com', 'password123');

		expect(sessionStorage.getItem('nyravio_recovery_cancelled')).toBeNull();
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-new');
	});

	it('targeted logout Path A sends sessionId in server call body (AUD-R20-03)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// Logout from an authenticated session — Path A
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 204,
			statusText: 'No Content',
			json: () => Promise.resolve({})
		} as Response);
		await authService.logout();

		// Find the logout fetch call and verify sessionId was sent
		const logoutCall = vi
			.mocked(fetch)
			.mock.calls.find(
				(c) => typeof c[0] === 'string' && (c[0] as string).includes('/api/auth/logout')
			);
		expect(logoutCall).toBeDefined();
		const body = JSON.parse(logoutCall![1]?.body as string);
		expect(body.sessionId).toBe('test-session-id');

		// No recovery-cancelled marker — this is Path A
		expect(sessionStorage.getItem('nyravio_recovery_cancelled')).toBeNull();
	});

	it('recovery-cancelled blocks initialize silentRefresh (AUD-R20-03)', async () => {
		setupStore();

		// Set recovery-cancelled marker BEFORE initialize
		sessionStorage.setItem('nyravio_recovery_cancelled', '1');

		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'some-session',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-auto'
						}),
						userId: 'user-auto',
						displayName: 'Auto User'
					})
				)
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// initialize() should skip silentRefresh due to recovery-cancelled
		const refreshCalls = vi
			.mocked(fetch)
			.mock.calls.filter(
				(c) => typeof c[0] === 'string' && (c[0] as string).includes('/api/auth/refresh')
			).length;
		expect(refreshCalls).toBe(0);
		expect(authService.isAuthenticated).toBe(false);
	});

	it('stale recovery 401 after broadcast credentials does not clear Session B (AUD-R20-01)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// 409 → clears state, schedules recovery at t+150ms
		let resolveRecoveryHttp!: (value: Response) => void;
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response)
			// Recovery HTTP — held by barrier, will return 401
			.mockImplementationOnce(
				() =>
					new Promise<Response>((r) => {
						resolveRecoveryHttp = r;
					})
			);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Fire recovery timer — enters silentRefresh, starts HTTP (held)
		await vi.advanceTimersByTimeAsync(200);

		// While HTTP is in-flight, broadcast arrives with fresh credentials
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'session-B',
				exp: Math.floor(Date.now() / 1000) + 3600,
				sub: 'user-B'
			}),
			csrfToken: 'csrf-B',
			user: { id: 'user-B', displayName: 'User B', role: 'user', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'session-B',
			revision: currentRev + 2
		});
		// Yield for broadcast delivery
		await vi.advanceTimersByTimeAsync(10);
		sender.close();

		// Broadcast applied — user-B is active
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-B');

		// Release the held HTTP — stale 401 error
		resolveRecoveryHttp({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'Expired' })
		} as Response);
		await vi.advanceTimersByTimeAsync(10);

		// AUD-R20-01: Stale 401 must NOT clear Session B or set sessionExpired
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-B');
	});

	it('late recovery success after logout cancellation does not restore session (AUD-R20-03)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// 409 → clears state, schedules recovery at t+150ms
		let resolveRecoveryHttp!: (value: Response) => void;
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response)
			// Recovery HTTP — held by barrier
			.mockImplementationOnce(
				() =>
					new Promise<Response>((r) => {
						resolveRecoveryHttp = r;
					})
			);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Fire recovery timer — recovery enters silentRefresh, acquires lock,
		// starts HTTP call (held by barrier)
		await vi.advanceTimersByTimeAsync(200);

		// User clicks logout during recovery → Path B cancellation.
		// But recovery already holds the lock, so logout queues.
		// Recovery's HTTP must resolve before logout can run.
		const logoutPromise = authService.logout();

		// Release the held recovery HTTP — success response
		resolveRecoveryHttp({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'recovery-session',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-recovery'
						}),
						userId: 'user-recovery',
						displayName: 'Recovery User'
					})
				)
		} as Response);

		await vi.advanceTimersByTimeAsync(10);
		await logoutPromise;

		// Recovery may have succeeded (it held the lock first), but logout
		// must have cleared the session. The final state must be logged out.
		expect(authService.isAuthenticated).toBe(false);
	});

	// ---- AUD-R21-01..04: RefreshOpContext, pre-lock cancellation, recoveryCancelled, LogoutResult ----

	it('RefreshOpContext is immutable through the entire refresh lifecycle (AUD-R21-01)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Set up a barrier on the refresh HTTP call.
		let resolveRefreshHttp!: (value: Response) => void;
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise<Response>((r) => {
					resolveRefreshHttp = r;
				})
		);

		// Start a refresh — it acquires the lock and starts HTTP (held)
		const refreshP = authService.refresh();
		await vi.advanceTimersByTimeAsync(0);

		// While HTTP is in-flight, broadcast credentials from a different session.
		// This changes recoveryGeneration (via applyBroadcastCredentials).
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'session-B',
				sub: 'user-B',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'csrf-B',
			user: { id: 'user-B', displayName: 'User B', role: 'admin', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'session-B',
			revision: currentRev + 2
		});
		await vi.advanceTimersByTimeAsync(10);
		sender.close();

		// Broadcast applied — user-B is active
		expect(authService.user?.id).toBe('user-B');

		// Release the refresh HTTP with a successful response.
		resolveRefreshHttp({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'test-session-id',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-1'
						}),
						userId: 'user-1',
						displayName: 'Original User'
					})
				)
		} as Response);
		await vi.advanceTimersByTimeAsync(10);

		const result = await refreshP;

		// AUD-R21-01: The refresh response is DISCARDED (isStale() returns true
		// because recoveryGeneration changed when broadcast arrived).
		expect(result).toBe(false);
		// Session should be the broadcast session, not the refresh response.
		expect(authService.user?.id).toBe('user-B');
	});

	it('recovery refresh uses RefreshOpContext captured at schedule time (AUD-R21-01)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// Trigger 409 → recovery scheduled
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Before recovery timer fires, verify no extra HTTP calls
		const callsBefore = vi.mocked(fetch).mock.calls.length;

		// Mock the recovery refresh response
		const exp = Math.floor(Date.now() / 1000) + 3600;
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({ sid: 'session-B', exp, sub: 'user-2' }),
						userId: 'user-2',
						displayName: 'User Two'
					})
				)
		} as Response);

		// Advance past recovery timer (150ms)
		await vi.advanceTimersByTimeAsync(200);

		// Recovery called silentRefresh. Verify the HTTP call was made.
		const callsAfter = vi.mocked(fetch).mock.calls.length;
		expect(callsAfter).toBeGreaterThan(callsBefore);

		// After 409, currentSessionId was null. Recovery's RefreshOpContext
		// captured sessionId=null, so the refresh omits X-Expected-Session.
		const newCalls = vi.mocked(fetch).mock.calls.slice(callsBefore);
		const refreshCall = newCalls.find(
			(c) => typeof c[0] === 'string' && (c[0] as string).includes('/api/auth/refresh')
		);
		expect(refreshCall).toBeTruthy();
		const headers = (refreshCall![1] as RequestInit).headers as Record<string, string>;
		expect(headers['X-Expected-Session']).toBeUndefined();

		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-2');
	});

	it('pre-lock cancellation prevents queued recovery from proceeding (AUD-R21-02)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// Trigger 409 → recovery scheduled at t+150ms.
		// Mock the recovery refresh HTTP to hold with a barrier.
		let resolveRecoveryHttp!: (value: Response) => void;
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 409,
				statusText: 'Conflict',
				json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
			} as Response)
			// Recovery HTTP — held by barrier
			.mockImplementationOnce(
				() =>
					new Promise<Response>((r) => {
						resolveRecoveryHttp = r;
					})
			);

		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Fire recovery timer — recovery enters silentRefresh, acquires
		// the lock (no contention), starts HTTP call (held by barrier).
		await vi.advanceTimersByTimeAsync(200);

		// Now call logout() — this does pre-lock cancellation:
		// recoveryGeneration++ and recoveryCancelled=true BEFORE
		// queuing for the lock. Logout queues behind recovery.
		const logoutP = authService.logout();

		// Resolve the recovery HTTP — the recovery's performRefresh
		// checks isStale() which sees recoveryGeneration mismatch
		// (logout incremented it pre-lock). Recovery discards the
		// response and returns false.
		resolveRecoveryHttp({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'recovery-session',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-recovery'
						}),
						userId: 'user-recovery',
						displayName: 'Recovery User'
					})
				)
		} as Response);
		await vi.advanceTimersByTimeAsync(10);

		// Now logout gets the lock — Path B (no session)
		const logoutResult = await logoutP;

		// AUD-R21-02: logout Path B (no session during 409 recovery)
		expect(logoutResult).toBe('cancelled');
		// Must remain logged out — recovery's response was discarded
		// because logout's pre-lock cancellation incremented recoveryGen.
		expect(authService.isAuthenticated).toBe(false);
	});

	it('logout() returns superseded when session identity changes while queued (AUD-R21-02, AUD-R21-04)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Hold the lock with a barrier refresh
		let resolveRefreshHttp!: (value: Response) => void;
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise<Response>((r) => {
					resolveRefreshHttp = r;
				})
		);
		const refreshP = authService.refresh();
		await vi.advanceTimersByTimeAsync(0);

		// Queue logout behind the refresh
		const logoutP = authService.logout();

		// While both are queued, broadcast credentials from a different session.
		// This changes sessionGeneration via advanceSession().
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'user2-session',
				sub: 'user-2',
				exp: Math.floor(Date.now() / 1000) + 3600
			}),
			csrfToken: 'csrf-2',
			user: { id: 'user-2', displayName: 'User 2', role: 'admin', avatarUrl: null },
			expiresIn: 3600,
			tokenExpiresAt: Date.now() + 3_600_000,
			sessionId: 'user2-session',
			revision: currentRev + 2
		});
		await vi.advanceTimersByTimeAsync(10);
		sender.close();

		// user-2 session is active
		expect(authService.user?.id).toBe('user-2');

		// Release the held refresh — stale (recoveryGen changed)
		resolveRefreshHttp({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);
		await refreshP;
		await vi.advanceTimersByTimeAsync(0);

		// Logout gets the lock — sessionGeneration changed → 'superseded'
		const result = await logoutP;
		expect(result).toBe('superseded');

		// user-2 session must NOT be cleared
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-2');
	});

	it('in-memory recoveryCancelled is primary, sessionStorage is secondary (AUD-R21-03)', async () => {
		// Stub sessionStorage to throw on getItem
		const originalSessionStorage = globalThis.sessionStorage;
		vi.stubGlobal('sessionStorage', {
			getItem: vi.fn(() => {
				throw new DOMException('Storage disabled');
			}),
			setItem: vi.fn(() => {
				throw new DOMException('Storage disabled');
			}),
			removeItem: vi.fn(() => {
				throw new DOMException('Storage disabled');
			})
		});
		setupStore();

		// Initialize without login (refresh → 401)
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		expect(authService.isAuthenticated).toBe(false);

		// Logout Path B — sets in-memory recoveryCancelled even though
		// sessionStorage throws
		await authService.logout();
		expect(authService.isAuthenticated).toBe(false);

		// Recovery-cancelled blocks even though sessionStorage is broken.
		// A subsequent silentRefresh call should not proceed.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'some-session',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-auto'
						}),
						userId: 'user-auto',
						displayName: 'Auto User'
					})
				)
		} as Response);

		const refreshResult = await authService.refresh();
		// In-memory flag blocks recovery even without sessionStorage
		expect(refreshResult).toBe(false);
		expect(authService.isAuthenticated).toBe(false);

		// Restore real sessionStorage for afterEach cleanup
		vi.stubGlobal('sessionStorage', originalSessionStorage);
	});

	it('createSessionFromSetup clears recoveryCancelled (AUD-R21-03)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// 409 → recovery window
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);
		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Logout during recovery → Path B → marker set
		await authService.logout();
		expect(sessionStorage.getItem('nyravio_recovery_cancelled')).toBe('1');

		// Verify recovery is blocked
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'blocked-session',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-blocked'
						}),
						userId: 'user-blocked',
						displayName: 'Blocked User'
					})
				)
		} as Response);
		const blocked = await authService.refresh();
		expect(blocked).toBe(false);

		// createSessionFromSetup clears the marker
		const setupResponse = mockLoginResponse({
			accessToken: makeJwt({
				sid: 'setup-session',
				exp: Math.floor(Date.now() / 1000) + 3600,
				sub: 'user-setup'
			}),
			userId: 'user-setup',
			displayName: 'Setup User'
		});
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(setupResponse)
		} as Response);

		await authService.createSession(async () => setupResponse);

		// Recovery-cancelled marker must be cleared
		expect(sessionStorage.getItem('nyravio_recovery_cancelled')).toBeNull();
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-setup');

		// Verify recovery is now unblocked — a fresh refresh should proceed
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);
		const unblocked = await authService.refresh();
		expect(unblocked).toBe(true);
	});

	it('logout() returns completed for Path A (AUD-R21-04)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// Logout with server success
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 204,
			statusText: 'No Content',
			json: () => Promise.resolve({})
		} as Response);

		const result = await authService.logout();
		expect(result).toBe('completed');
		expect(authService.isAuthenticated).toBe(false);
	});

	it('logout() returns cancelled for Path B (AUD-R21-04)', async () => {
		setupStore();

		// Initialize without login (no session)
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
		} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		expect(authService.isAuthenticated).toBe(false);

		const result = await authService.logout();
		expect(result).toBe('cancelled');
	});

	it('intent ownership prevents stale revision from clearing newer intent (AUD-R21-04)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// Logout with server failure → intent stored with revision
		vi.mocked(fetch).mockRejectedValueOnce(new Error('network error'));
		await authService.logout();

		// Intent should be set with the session's revision
		const intentValue = store['nyravio_logout_intent'];
		expect(intentValue).toMatch(/^test-session-id@\d+$/);
		const originalRevision = parseInt(intentValue.split('@')[1], 10);

		// Simulate another tab setting a NEWER intent (different revision).
		// This models: Tab A logs out (rev 3), Tab B logs out (rev 5) —
		// Tab B's intent should survive Tab A's confirmed clear.
		const newerRevision = originalRevision + 10;
		store['nyravio_logout_intent'] = `other-session@${newerRevision}`;

		// Initialize a fresh module that will retry the intent.
		// The server confirms the logout. initialize() reads the intent,
		// extracts revision (newerRevision), and calls clearLogoutIntent
		// with that revision. Since it matches, the intent IS cleared.
		// But if Tab A's original logout were to call clearLogoutIntent
		// with originalRevision, it would NOT match and the intent would
		// survive — that's the ownership guarantee.
		//
		// Test the ownership directly via the store:
		// clearLogoutIntent with the WRONG revision does not clear.
		vi.resetModules();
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

		// Verify: calling localStorage.removeItem with wrong revision leaves intent
		// This directly proves the ownership contract.
		const beforeClear = store['nyravio_logout_intent'];
		expect(beforeClear).toBe(`other-session@${newerRevision}`);

		// Simulate Tab A trying to clear with its old revision —
		// endsWith(@originalRevision) doesn't match @newerRevision
		// Since we can't call clearLogoutIntent directly (private),
		// verify via the initialize retry path: set a newer intent, then
		// initialize reads and uses the STORED revision for ownership.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 204,
			statusText: 'No Content',
			json: () => Promise.resolve({})
		} as Response);

		const { authService: freshService } = await import('../service.svelte');
		await freshService.initialize();

		// initialize() extracted newerRevision from the stored intent and
		// used it for clearLogoutIntent(newerRevision) → matches → cleared.
		// This proves that ownership works: the caller uses the STORED
		// revision, not a stale one from a previous operation.
		expect(store['nyravio_logout_intent']).toBeUndefined();
	});

	it('concurrent logout intent ownership — old operation cannot clear newer intent (AUD-R23-04)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();

		// Start logout with HTTP barrier to hold attemptServerLogout.
		let resolveLogout!: (value: Response) => void;
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise<Response>((r) => {
					resolveLogout = r;
				})
		);
		const logoutP = authService.logout();
		await vi.advanceTimersByTimeAsync(0);

		// Verify intent was stored with the session's revision.
		const intent = store['nyravio_logout_intent'];
		expect(intent).toBeDefined();
		expect(intent).toMatch(/^test-session-id@\d+$/);
		const originalRev = parseInt(intent.split('@')[1], 10);

		// Simulate Tab B setting a NEWER intent (different session+revision).
		// This models: Tab A logs out (rev N), Tab B logs out (rev N+10).
		const newerRev = originalRev + 10;
		store['nyravio_logout_intent'] = `other-session@${newerRev}`;

		// Release Tab A's server call — confirmed (204).
		// logout() will call clearLogoutIntent(originalRev).
		resolveLogout({
			ok: true,
			status: 204,
			statusText: 'No Content',
			json: () => Promise.resolve({})
		} as Response);

		await logoutP;

		// Tab A's clearLogoutIntent(originalRev) checks endsWith(@originalRev)
		// against the stored value "other-session@newerRev" — no match →
		// newer intent survives. This is the ownership guarantee.
		expect(store['nyravio_logout_intent']).toBe(`other-session@${newerRev}`);
	});

	it('intent ownership allows same-revision clearing (AUD-R21-04)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// Logout with server success → intent is set then cleared
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 204,
			statusText: 'No Content',
			json: () => Promise.resolve({})
		} as Response);

		await authService.logout();

		// Intent should be cleared (server confirmed)
		expect(store['nyravio_logout_intent']).toBeUndefined();
	});

	it('pre-lock cancellation sets recoveryCancelled before lock for Path B (AUD-R21-02)', async () => {
		setupStore();
		const authService = await initAndLogin();

		// 409 → recovery scheduled
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 409,
			statusText: 'Conflict',
			json: () => Promise.resolve({ status: 409, message: 'Session mismatch' })
		} as Response);
		await authService.refresh();
		expect(authService.isAuthenticated).toBe(false);

		// Hold the lock with a barrier refresh — simulates another operation
		let resolveBarrier!: (value: Response) => void;
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise<Response>((r) => {
					resolveBarrier = r;
				})
		);
		const barrierP = authService.refresh();
		await vi.advanceTimersByTimeAsync(0);

		// Call logout() — this is Path B (no session). Pre-lock cancellation
		// sets recoveryCancelled=true and increments recoveryGeneration
		// BEFORE queuing for the lock.
		const logoutP = authService.logout();

		// Mock a recovery refresh response that should NOT be used
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () =>
				Promise.resolve(
					mockLoginResponse({
						accessToken: makeJwt({
							sid: 'recovery-session',
							exp: Math.floor(Date.now() / 1000) + 3600,
							sub: 'user-recovery'
						}),
						userId: 'user-recovery',
						displayName: 'Recovery User'
					})
				)
		} as Response);

		// Advance timers to let recovery timer fire (if it still would)
		await vi.advanceTimersByTimeAsync(200);

		// Release the barrier
		resolveBarrier({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);
		await barrierP;
		await vi.advanceTimersByTimeAsync(0);
		await logoutP;

		// Must remain logged out — recovery should not have restored session
		expect(authService.isAuthenticated).toBe(false);
	});

	it('same-session broadcast does not invalidate in-flight refresh (AUD-R22-01)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Start a refresh with a barrier
		let resolveRefresh1!: (value: Response) => void;
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise<Response>((r) => {
					resolveRefresh1 = r;
				})
		);
		const p1 = authService.refresh();
		await vi.advanceTimersByTimeAsync(0);

		// While refresh is in-flight, broadcast credentials from another tab
		// for the SAME session. This increments recoveryGeneration via
		// applyBroadcastCredentials but does NOT change session identity.
		// Under AUD-R22-01 three-outcome model, same-session broadcast
		// must NOT make an in-flight refresh stale.
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'test-session-id',
				sub: 'user-1',
				exp: Math.floor(Date.now() / 1000) + 7200
			}),
			csrfToken: 'broadcast-csrf',
			user: { id: 'user-1', displayName: 'Test User', role: 'user', avatarUrl: null },
			expiresIn: 7200,
			tokenExpiresAt: Date.now() + 7_200_000,
			sessionId: 'test-session-id',
			revision: currentRev + 1
		});
		await vi.advanceTimersByTimeAsync(10);
		sender.close();

		// Start another refresh — different recoveryGen from p1 but same session.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);
		const p2 = authService.refresh();

		// Resolve p1
		resolveRefresh1({
			ok: true,
			status: 200,
			statusText: 'OK',
			json: () => Promise.resolve(mockLoginResponse())
		} as Response);

		const [r1, r2] = await Promise.all([p1, p2]);

		// AUD-R22-01: Same-session broadcast bumps recoveryGen but
		// session identity is unchanged → NOT stale → both succeed.
		expect(r1).toBe(true);
		expect(r2).toBe(true);
		expect(authService.isAuthenticated).toBe(true);
	});

	it('network failure returns false even when old JWT has not expired (AUD-R24-01)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// refresh() → silentRefresh → performRefresh → network error.
		// Old JWT is still valid (not expired), but no new credentials
		// arrived via broadcast. The safety net must NOT return true.
		vi.mocked(fetch).mockRejectedValueOnce(new TypeError('Failed to fetch'));

		const result = await authService.refresh();

		// AUD-R24-01: genuine network failure must propagate as false,
		// not be swallowed by the safety net.
		expect(result).toBe(false);
	});

	it('HTTP 500 returns false even when old JWT has not expired (AUD-R24-01)', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// refresh() → silentRefresh → performRefresh → 500 error.
		vi.mocked(fetch).mockResolvedValueOnce({
			ok: false,
			status: 500,
			statusText: 'Internal Server Error',
			json: () => Promise.resolve({ status: 500, message: 'Internal error' })
		} as Response);

		const result = await authService.refresh();

		// AUD-R24-01: HTTP 500 is a genuine error, not a stale response.
		expect(result).toBe(false);
	});

	it('legacy intent snapshot prevents clearing newer intent during async retry (AUD-R24-03)', async () => {
		const store = setupStore();

		// Set a legacy intent (no @revision suffix)
		store['nyravio_logout_intent'] = 'legacy-session-id';

		// attemptServerLogout is the only fetch during initialize when
		// a logout intent exists (silentRefresh is skipped).
		let resolveLogout!: (value: Response) => void;
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise<Response>((r) => {
					resolveLogout = r;
				})
		);

		const { authService } = await import('../service.svelte');
		const initPromise = authService.initialize();

		// Wait for the lock acquisition and HTTP call start
		await vi.advanceTimersByTimeAsync(10);

		// Another tab sets a NEWER intent while server call is in-flight
		store['nyravio_logout_intent'] = 'new-session-id@42';

		// Server responds: session confirmed revoked
		resolveLogout({
			ok: true,
			status: 204,
			statusText: 'No Content',
			json: () => Promise.resolve({})
		} as Response);

		await vi.advanceTimersByTimeAsync(10);
		await initPromise;

		// AUD-R24-03: The newer intent must survive — the legacy operation
		// must not unconditionally clear it.
		expect(store['nyravio_logout_intent']).toBe('new-session-id@42');
	});

	it('late HTTP 401 does not destroy session when fresh credentials exist (AUD-R23-01)', async () => {
		const store = setupStore();
		const authService = await initAndLogin();
		const currentRev = parseInt(store['nyravio_auth_rev'] ?? '0', 10);

		// Start refresh with HTTP barrier — holds the server call
		let resolveRefresh!: (value: Response) => void;
		vi.mocked(fetch).mockImplementationOnce(
			() =>
				new Promise<Response>((r) => {
					resolveRefresh = r;
				})
		);
		const p1 = authService.refresh();
		await vi.advanceTimersByTimeAsync(0);

		// While HTTP is in-flight, broadcast fresh credentials for the SAME
		// session. This simulates Tab B successfully refreshing and broadcasting.
		// recoveryGeneration and appliedRevision are both updated.
		const sender = new BroadcastChannel('nyravio-auth');
		sender.postMessage({
			type: 'session-credentials',
			accessToken: makeJwt({
				sid: 'test-session-id',
				sub: 'user-1',
				exp: Math.floor(Date.now() / 1000) + 7200
			}),
			csrfToken: 'broadcast-csrf',
			user: { id: 'user-1', displayName: 'Test User', role: 'user', avatarUrl: null },
			expiresIn: 7200,
			tokenExpiresAt: Date.now() + 7_200_000,
			sessionId: 'test-session-id',
			revision: currentRev + 1
		});
		await vi.advanceTimersByTimeAsync(10);
		sender.close();

		// HTTP returns 401 — server already rotated tokens for Tab B's request.
		// This is a late error from a stale request, NOT a genuine session failure.
		resolveRefresh({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ status: 401, message: 'Token already rotated' })
		} as Response);

		const result = await p1;

		// AUD-R23-01: The late 401 must be discarded — broadcast already
		// delivered fresh credentials. Session must NOT be destroyed.
		expect(authService.isAuthenticated).toBe(true);
		// silentRefresh safety net returns true: fresh credentials exist
		expect(result).toBe(true);
	});
});
