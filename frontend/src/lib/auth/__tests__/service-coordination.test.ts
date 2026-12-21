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

describe('authService — cross-tab coordination', () => {
	useAuthBrowser();

	it('broadcast credentials clear sessionExpired from another tab', async () => {
		// Same root cause, broadcast path: tab is in sessionExpired state,
		// another tab logs in and broadcasts credentials → sessionExpired must clear.
		setupStore();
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

	it('all session-mutating operations are coordinated via withAuthLock', async () => {
		// Structural contract test: read the auth service source and verify
		// that every session-mutating function wraps its logic in withAuthLock.
		// Split source at function boundaries so the check is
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

	it('fallback mutex is used when Web Locks API is unavailable', async () => {
		setupStore();
		// jsdom does not provide navigator.locks — the fallback mutex path
		// is what all tests in this suite exercise. Verify this explicitly:
		expect(typeof navigator === 'undefined' || !navigator.locks).toBe(true);
		// If we can still login/logout successfully, the fallback works.
		const authService = await initAndLogin();
		expect(authService.isAuthenticated).toBe(true);
	});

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

	it('storage event then credentials with same revision: credentials accepted', async () => {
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

	it('storage event then logout broadcast with same revision: logout accepted', async () => {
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

	it('repeated credentials message is idempotent', async () => {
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

	it('broadcast credentials for new session clear stale logout intent', async () => {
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

	it('broadcast credentials for same session are blocked by logout intent', async () => {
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
		// this session. Display name should remain unchanged.
		expect(authService.user?.displayName).toBe('Test User');
	});

	it('broadcast with revision less than observedRevision is rejected', async () => {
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

	it('logout broadcast with revision less than observedRevision is rejected', async () => {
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
});
