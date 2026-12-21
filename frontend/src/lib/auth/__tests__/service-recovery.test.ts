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

describe('authService — conflict recovery and cancellation', () => {
	useAuthBrowser();

	it('refresh returning 409 invalidates local session state', async () => {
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

		// Verify ALL state invariants after 409, not just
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

	it('reactive refresh 409 clears session without triggering error screen', async () => {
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

		// Verify 409 handler clears session WITHOUT triggering
		// the error screen. clearSessionState() (not onAuthFailure) handles
		// the 409 — advanceSession() aborts the signal so onAuthFailure
		// is a no-op for the abandoned session.
		expect(authService.isAuthenticated).toBe(false);
		expect(authService.user).toBeNull();
		expect(getCsrfToken()).toBeNull();

		const { errorStore } = await import('../../errors/store.svelte');
		expect(errorStore.sessionExpired).toBe(false);
	});

	it('after 409, recovery refresh establishes new session cleanly', async () => {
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

	it('after 409 recovery, same-user session change is detected on next transition', async () => {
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

	it('409 schedules deterministic recovery refresh after 150ms', async () => {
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

	it('409 recovery timer is cancelled if clearSessionState runs again', async () => {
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

	it('broadcast credentials blocked after logout clears session', async () => {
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

	it('recovery-cancelled marker blocks broadcast credentials in this tab', async () => {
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

	it('recovery timer is cancelled when BroadcastChannel delivers credentials', async () => {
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
		// This must cancel the recovery timer.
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

	it('recovery timer is cancelled when setSession runs via successful refresh', async () => {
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

	it('recovery after network failure sets sessionExpired terminal state', async () => {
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

	it('recovery after 5xx sets sessionExpired terminal state', async () => {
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

	it('repeated 409 exceeding MAX_RECOVERY_ATTEMPTS triggers terminal state', async () => {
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

	it('successful session establishment resets recovery attempt counter', async () => {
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

	it('logout during 409 recovery window uses local cancellation Path B', async () => {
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

		// Path B: No server call — sessionId is null during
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

	it('409 recovery does not make HTTP calls when recovery timer is cancelled by broadcast', async () => {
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
		// Verify CSRF was non-null before 409 (from login)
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

		// Verify ABSENCE of HTTP refresh call after cancellation
		expect(refreshCallsAfter).toBe(refreshCallsBefore);
	});

	it('refresh with non-null CSRF before 409 clears CSRF after 409', async () => {
		setupStore();
		const authService = await initAndLogin();

		const { getCsrfToken } = await import('../../api/client');
		// Verify CSRF is non-null before 409 (login sets it)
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

	it('recovery-cancelled marker blocks scheduled recovery refresh', async () => {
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

	it('explicit login clears recovery-cancelled marker', async () => {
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

	it('recovery-cancelled blocks initialize silentRefresh', async () => {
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

	it('in-memory recoveryCancelled is primary, sessionStorage is secondary', async () => {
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

	it('createSessionFromSetup clears recoveryCancelled', async () => {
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

	it('pre-lock cancellation sets recoveryCancelled before lock for Path B', async () => {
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
});
