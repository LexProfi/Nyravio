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

	it('logout always calls server even without access token', async () => {
		// initialize() fails silent refresh → no token stored
		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// logout should still call the server (cookie-based path)
			.mockResolvedValueOnce({
				ok: true,
				status: 204,
				statusText: 'No Content',
				json: () => Promise.resolve({})
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		expect(authService.isAuthenticated).toBe(false);

		await authService.logout();

		const logoutCall = vi
			.mocked(fetch)
			.mock.calls.find((c) => typeof c[0] === 'string' && c[0].includes('/api/auth/logout'));
		expect(logoutCall).toBeDefined();
		// No Authorization header since there was no token
		const headers = logoutCall![1]?.headers as Record<string, string>;
		expect(headers['Authorization']).toBeUndefined();
	});

	it('logout sets localStorage intent flag on server failure', async () => {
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

		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			// logout server call fails
			.mockRejectedValueOnce(new Error('network error'));

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.logout();

		// Intent flag should remain because server call failed
		expect(store['nyravio_logout_intent']).toBe('1');
	});

	it('logout clears localStorage intent flag on server success', async () => {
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

		vi.mocked(fetch)
			.mockResolvedValueOnce({
				ok: false,
				status: 401,
				statusText: 'Unauthorized',
				json: () => Promise.resolve({ status: 401, message: 'No refresh token' })
			} as Response)
			.mockResolvedValueOnce({
				ok: true,
				status: 204,
				statusText: 'No Content',
				json: () => Promise.resolve({})
			} as Response);

		const { authService } = await import('../service.svelte');
		await authService.initialize();
		await authService.logout();

		// Intent flag should be cleared because server confirmed
		expect(store['nyravio_logout_intent']).toBeUndefined();
	});

	it('initialize retries server logout when intent flag is set', async () => {
		const store: Record<string, string> = { nyravio_logout_intent: '1' };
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
		expect(store['nyravio_logout_intent']).toBe('test-session-id');
	});

	it('new login clears stale logout intent from different session', async () => {
		const store: Record<string, string> = { nyravio_logout_intent: 'old-session-id' };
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
		store['nyravio_logout_intent'] = 'old-session-id';

		await authService.login('test@example.com', 'password123');

		// New session (different sessionId) should clear the stale intent
		expect(store['nyravio_logout_intent']).toBeUndefined();
	});

	it('initialize does not clear intent on failed server logout retry', async () => {
		const store: Record<string, string> = { nyravio_logout_intent: 'session-id-xyz' };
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
		expect(store['nyravio_logout_intent']).toBe('session-id-xyz');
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
		store['nyravio_logout_intent'] = 'test-session-id';

		// Refresh should NOT clear it — same sessionId means same session
		await authService.refresh();

		expect(store['nyravio_logout_intent']).toBe('test-session-id');
	});
});
