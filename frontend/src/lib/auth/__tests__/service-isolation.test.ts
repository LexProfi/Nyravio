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

describe('authService — late responses and session isolation', () => {
	useAuthBrowser();

	it('queued logout is skipped if session identity changed while waiting', async () => {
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

	it('in-flight recovery is invalidated when broadcast credentials arrive after timer fires', async () => {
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

	it('recovery silentRefresh passes recoveryGeneration to in-lock check', async () => {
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
		// the in-lock check catches the mismatch. In the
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

	it('performRefresh discards response when broadcast arrives during HTTP wait', async () => {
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

		// Stale HTTP response must be discarded — user-B stays
		expect(authService.user?.id).toBe('user-B');
	});

	it('stale recovery 401 after broadcast credentials does not clear Session B', async () => {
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

		// Stale 401 must NOT clear Session B or set sessionExpired
		expect(authService.isAuthenticated).toBe(true);
		expect(authService.user?.id).toBe('user-B');
	});

	it('late recovery success after logout cancellation does not restore session', async () => {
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

	it('RefreshOpContext is immutable through the entire refresh lifecycle', async () => {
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

		// The refresh response is DISCARDED (isStale() returns true
		// because recoveryGeneration changed when broadcast arrived).
		expect(result).toBe(false);
		// Session should be the broadcast session, not the refresh response.
		expect(authService.user?.id).toBe('user-B');
	});

	it('recovery refresh uses RefreshOpContext captured at schedule time', async () => {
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

	it('pre-lock cancellation prevents queued recovery from proceeding', async () => {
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

		// logout Path B (no session during 409 recovery)
		expect(logoutResult).toBe('cancelled');
		// Must remain logged out — recovery's response was discarded
		// because logout's pre-lock cancellation incremented recoveryGen.
		expect(authService.isAuthenticated).toBe(false);
	});

	it('logout() returns superseded when session identity changes while queued', async () => {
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

	it('same-session broadcast does not invalidate in-flight refresh', async () => {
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
		// Under the three-outcome model, same-session broadcast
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

		// Same-session broadcast bumps recoveryGen but
		// session identity is unchanged → NOT stale → both succeed.
		expect(r1).toBe(true);
		expect(r2).toBe(true);
		expect(authService.isAuthenticated).toBe(true);
	});

	it('late HTTP 401 does not destroy session when fresh credentials exist', async () => {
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

		// The late 401 must be discarded — broadcast already
		// delivered fresh credentials. Session must NOT be destroyed.
		expect(authService.isAuthenticated).toBe(true);
		// silentRefresh safety net returns true: fresh credentials exist
		expect(result).toBe(true);
	});
});
