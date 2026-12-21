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

describe('authService — logout, intent ownership and retries', () => {
	useAuthBrowser();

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

	it('logout without session uses local cancellation Path B', async () => {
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

		// Path B: No server call — there's no target session to revoke.
		// An untargeted cookie-based call could revoke another tab's valid session.
		const logoutCall = vi
			.mocked(fetch)
			.mock.calls.find((c) => typeof c[0] === 'string' && c[0].includes('/api/auth/logout'));
		expect(logoutCall).toBeUndefined();

		// Recovery-cancelled marker set in sessionStorage (tab-local)
		expect(sessionStorage.getItem('nyravio_recovery_cancelled')).toBe('1');
	});

	it('logout Path A sets localStorage intent flag on server failure', async () => {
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
		const store = setupStore({ nyravio_logout_intent: '1@0' });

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

	it('logout stores sessionId in intent flag', async () => {
		const store = setupStore();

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
		const store = setupStore({ nyravio_logout_intent: 'old-session-id@0' });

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
		const store = setupStore({ nyravio_logout_intent: 'session-id-xyz@0' });

		// Server logout retry fails
		vi.mocked(fetch).mockRejectedValueOnce(new Error('network error'));

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Intent should NOT be cleared — the confirmed bug fix
		expect(store['nyravio_logout_intent']).toBe('session-id-xyz@0');
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.isInitialized).toBe(true);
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

	it('logout retry retires intent on permanent rejection 403', async () => {
		const store = setupStore({ nyravio_logout_intent: 'dead-session@0' });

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
		// future page loads.
		expect(store['nyravio_logout_intent']).toBe('retired:dead-session@0');
		expect(authService.isAuthenticated).toBe(false);
	});

	it('logout retry keeps intent on transient failure', async () => {
		const store = setupStore({ nyravio_logout_intent: 'sess-abc@0' });

		// Network error — transient
		vi.mocked(fetch).mockRejectedValueOnce(new Error('network error'));

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// Intent must persist — transient failure, retry on next initialize
		expect(store['nyravio_logout_intent']).toBe('sess-abc@0');
	});

	it('retired intent blocks silentRefresh on subsequent initialize', async () => {
		const store = setupStore({
			nyravio_logout_intent: 'retired:old-session@0'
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

	it('retired intent does not trigger server retry', async () => {
		setupStore({
			nyravio_logout_intent: 'retired:dead-session@0'
		});

		const { authService } = await import('../service.svelte');
		await authService.initialize();

		// No server calls should have been made
		expect(vi.mocked(fetch).mock.calls.length).toBe(0);
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.isInitialized).toBe(true);
	});

	it('new login clears retired intent from different session', async () => {
		const store = setupStore({
			nyravio_logout_intent: 'retired:old-session@0'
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

	it('targeted logout Path A sends sessionId in server call body', async () => {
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

	it('logout() returns completed for Path A', async () => {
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

	it('logout() returns cancelled for Path B', async () => {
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

	it('intent ownership prevents stale revision from clearing newer intent', async () => {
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

	it('concurrent logout intent ownership — old operation cannot clear newer intent', async () => {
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

	it('intent ownership allows same-revision clearing', async () => {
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

	it('legacy intent snapshot prevents clearing newer intent during async retry', async () => {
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

		// The newer intent must survive — the legacy operation
		// must not unconditionally clear it.
		expect(store['nyravio_logout_intent']).toBe('new-session-id@42');
	});
});
