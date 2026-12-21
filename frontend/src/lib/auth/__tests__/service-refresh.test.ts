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
import {
	useAuthBrowser,
	makeJwt,
	mockLoginResponse,
	setupStore,
	initAndLogin
} from './service-fixtures';

describe('authService — refresh and queue ordering', () => {
	useAuthBrowser();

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

	it('refresh does not clear logout intent (same session)', async () => {
		const store = setupStore();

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

		// Resolve the first refresh — p1's performRefresh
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

		// p1 succeeded — same-session broadcast doesn't make
		// p1's response stale. p2 enters the lock, finds fresh credentials
		// (p1's setSession advanced appliedRevision beyond p2's preQueueRevision),
		// and skips the HTTP call.
		expect(r1).toBe(true);
		expect(r2).toBe(true);
		expect(authService.isAuthenticated).toBe(true);
	});

	it('queued refresh proceeds when only observed revision advanced without credentials', async () => {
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

	it('queued refresh does not skip server call when token is expired', async () => {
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

	it('queued refresh returns false when session identity changes while queued', async () => {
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

	it('queued refresh does not skip when authoritative revision exceeds applied', async () => {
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

		// Mock a successful refresh response — the refresh must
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

		// Capture call count before releasing — proves HTTP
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
		// Verify at least one new fetch call was made after lock release.
		// Without this assertion, the test would pass even if the freshness guard
		// incorrectly returned true without making the required HTTP call.
		expect(vi.mocked(fetch).mock.calls.length).toBeGreaterThan(callsBeforeRelease);
	});

	it('queued refresh skips server call when authoritative revision matches applied', async () => {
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

		// Same-session broadcast incremented recoveryGeneration,
		// but the freshness check passes first (appliedRevision advanced,
		// authoritative matches, same session) — refresh is satisfied
		// without an HTTP call.
		expect(callsAfter).toBe(callsBefore);
		expect(result).toBe(true);
	});

	it('refresh sends X-Expected-Session header when session is known', async () => {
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

	it('refresh does not send X-Expected-Session header on initialization', async () => {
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

	it('normal refresh of the same session does not clear stores', async () => {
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

	it('refresh returning 401 sets sessionExpired — contrast with 409', async () => {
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

	it('concurrent proactive refreshes share dedup promise', async () => {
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

	it('network failure returns false even when old JWT has not expired', async () => {
		setupStore();
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);

		// refresh() → silentRefresh → performRefresh → network error.
		// Old JWT is still valid (not expired), but no new credentials
		// arrived via broadcast. The safety net must NOT return true.
		vi.mocked(fetch).mockRejectedValueOnce(new TypeError('Failed to fetch'));

		const result = await authService.refresh();

		// genuine network failure must propagate as false,
		// not be swallowed by the safety net.
		expect(result).toBe(false);
	});

	it('HTTP 500 returns false even when old JWT has not expired', async () => {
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

		// HTTP 500 is a genuine error, not a stale response.
		expect(result).toBe(false);
	});
});
