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

import { api, configureAuth, fetchBlobUrl, getCsrfToken, setCsrfToken } from '../api/client';
import { HttpError, type LoginResponse, type LoginResult, isMfaChallenge } from '../api/types';
import {
	broadcastLogout,
	broadcastSessionCredentials,
	onAuthMessage,
	type AuthMessage
} from './broadcast';
import { extractSessionId } from './jwt';
import { createMutex } from './mutex';
import { errorStore } from '#lib/errors/store.svelte.ts';
import { clearAllStores } from '#lib/session/registry.ts';

const REFRESH_THRESHOLD = 0.8;

export interface AuthUser {
	id: string;
	displayName: string;
	role: string;
	avatarUrl: string | null;
}

export interface SessionGuard {
	isValid(): boolean;
	readonly signal: AbortSignal;
}

let accessToken: string | null = $state(null);
let user: AuthUser | null = $state(null);
let avatarBlobUrl: string | null = $state(null);
let tokenExpiresAt: number = $state(0);
let initialized: boolean = $state(false);
let refreshTimer: ReturnType<typeof setTimeout> | null = null;
let activeRefreshPromise: Promise<boolean> | null = null;
let sessionGeneration = 0;
let sessionController = new AbortController();
let currentSessionId: string | null = null;
// Local cache of the shared auth revision. The authoritative value lives
// in localStorage (AUTH_REVISION_KEY), updated under the Web Lock for
// cross-tab atomicity. The local cache avoids a synchronous localStorage
// read on every broadcast message; it is updated on every local state
// change (advanceSharedRevision) and on accepted broadcast messages.
let authRevision = 0;
const AUTH_REVISION_KEY = 'nyravio_auth_rev';

function readSharedRevision(): number {
	try {
		if (typeof localStorage !== 'undefined') {
			const val = parseInt(localStorage.getItem(AUTH_REVISION_KEY) ?? '0', 10);
			return val > 0 ? val : 0;
		}
	} catch {
		// Storage unavailable (private browsing, security restrictions)
	}
	return 0;
}

/**
 * Increment the shared revision. Must only be called under
 * {@link withAuthLock} to ensure cross-tab atomicity. Uses
 * max(shared, local) as base to guarantee monotonicity even
 * when localStorage is unavailable.
 */
function advanceSharedRevision(): number {
	const shared = readSharedRevision();
	const next = Math.max(shared, authRevision) + 1;
	try {
		if (typeof localStorage !== 'undefined') {
			localStorage.setItem(AUTH_REVISION_KEY, String(next));
		}
	} catch {
		// Storage unavailable — revision tracked in-memory only
	}
	authRevision = next;
	return next;
}

const fallbackMutex = createMutex();

function advanceSession(): void {
	sessionGeneration++;
	sessionController.abort();
	sessionController = new AbortController();
}

function createSessionGuard(): SessionGuard {
	const gen = sessionGeneration;
	const sig = sessionController.signal;
	return {
		isValid: () => sessionGeneration === gen,
		signal: sig
	};
}

function getSessionSignal(): AbortSignal {
	return sessionController.signal;
}

/**
 * Unified auth coordinator. ALL auth-state-changing operations must
 * go through this function to ensure cross-tab mutual exclusion via
 * the Web Locks API. Falls back to a Promise-based mutex when Web
 * Locks are unavailable (SSR, jsdom, older browsers).
 */
async function withAuthLock<T>(operation: () => Promise<T>): Promise<T> {
	if (typeof navigator !== 'undefined' && navigator.locks) {
		return navigator.locks.request('nyravio-auth', operation);
	}
	return fallbackMutex.request(operation);
}

function scheduleProactiveRefresh(): void {
	if (refreshTimer) {
		clearTimeout(refreshTimer);
		refreshTimer = null;
	}
	if (!tokenExpiresAt || !accessToken) return;

	const now = Date.now();
	const lifetime = tokenExpiresAt - now;
	if (lifetime <= 0) return;

	const refreshAt = lifetime * REFRESH_THRESHOLD;
	refreshTimer = setTimeout(() => {
		silentRefresh();
	}, refreshAt);
}

function setSession(response: LoginResponse): void {
	const newSessionId = extractSessionId(response.accessToken);

	// A new session supersedes a stale logout intent only when the
	// session identity has actually changed (login, MFA, setup — not
	// refresh). The intent stores the sessionId of the session being
	// logged out; if the new session has a different sessionId, the old
	// logout is irrelevant. During refresh, the sessionId stays the
	// same so the intent survives — preventing silent refresh from
	// cancelling an in-progress logout.
	const intentSessionId = getLogoutIntent();
	if (intentSessionId && newSessionId && intentSessionId !== newSessionId) {
		clearLogoutIntent();
	}
	// Session identity change — abort in-flight requests pinned to the
	// old session and clear session-scoped stores to prevent data mixing.
	// Refresh of the same session (same sessionId) skips this — no
	// reason to discard the user's in-flight work and UI state.
	const identityChanged =
		(user && user.id !== response.userId) ||
		(currentSessionId && newSessionId && currentSessionId !== newSessionId);
	if (identityChanged) {
		advanceSession();
		clearAllStores();
	}

	accessToken = response.accessToken;
	currentSessionId = newSessionId;
	// Refresh token and trusted device token are now HttpOnly cookies
	// managed by the backend — no client-side storage needed.
	tokenExpiresAt = Date.now() + response.expiresIn * 1000;
	user = {
		id: response.userId,
		displayName: response.displayName,
		role: response.role,
		avatarUrl: response.avatarUrl ?? null
	};
	loadAvatarBlob(user.avatarUrl);
	if (response.csrfToken) {
		setCsrfToken(response.csrfToken);
	}
	advanceSharedRevision();
	scheduleProactiveRefresh();
}

/**
 * Clear all session state without advancing the shared revision.
 * Used by broadcast handlers (sender already advanced), auth failure
 * callbacks (local observation, not authoritative), and refresh error
 * paths. For intentional local logout, use {@link clearSession}.
 */
function clearSessionState(): void {
	advanceSession();
	accessToken = null;
	currentSessionId = null;
	user = null;
	if (avatarBlobUrl) {
		URL.revokeObjectURL(avatarBlobUrl);
		avatarBlobUrl = null;
	}
	tokenExpiresAt = 0;
	setCsrfToken(null);
	if (refreshTimer) {
		clearTimeout(refreshTimer);
		refreshTimer = null;
	}
	clearAllStores();
}

/**
 * Clear session state AND advance the shared revision. Only used by
 * local logout — the caller broadcasts the new revision to other tabs.
 * Must be called under {@link withAuthLock}.
 */
function clearSession(): void {
	clearSessionState();
	advanceSharedRevision();
}

function buildCredentialsPayload(response: LoginResponse) {
	return {
		accessToken: response.accessToken,
		csrfToken: response.csrfToken ?? null,
		user: {
			id: response.userId,
			displayName: response.displayName,
			role: response.role,
			avatarUrl: response.avatarUrl ?? null
		},
		expiresIn: response.expiresIn,
		tokenExpiresAt,
		sessionId: currentSessionId,
		revision: authRevision
	};
}

async function login(email: string, password: string): Promise<LoginResult> {
	return withAuthLock(async () => {
		// Trusted device token is now an HttpOnly cookie sent automatically.
		const result = await api.post<LoginResult>('/api/auth/login', { email, password }, true);
		if (!isMfaChallenge(result)) {
			setSession(result);
			broadcastSessionCredentials(buildCredentialsPayload(result));
		}
		return result;
	});
}

async function verifyMfa(
	mfaPendingToken: string,
	totpCode?: string,
	recoveryCode?: string,
	trustDevice?: boolean
): Promise<LoginResponse> {
	return withAuthLock(async () => {
		const result = await api.post<LoginResponse>(
			'/api/auth/mfa/verify',
			{ mfaPendingToken, totpCode, recoveryCode, trustDevice },
			true
		);
		setSession(result);
		broadcastSessionCredentials(buildCredentialsPayload(result));
		return result;
	});
}

async function silentRefresh(): Promise<boolean> {
	// Deduplicate concurrent refresh calls — proactive timer, reactive 401
	// retry, and multi-tab coordination all share a single in-flight request.
	if (activeRefreshPromise) return activeRefreshPromise;
	const preQueueRevision = authRevision;
	const promise = withAuthLock(async () => {
		// Post-lock validity: another tab may have logged out while we
		// were queued. Proceeding with refresh would re-establish a
		// session the user intended to end.
		if (hasLogoutIntent()) return false;
		// Post-lock freshness: if another tab (or broadcast) updated
		// credentials while we waited for the lock and the token is
		// still valid, skip the redundant server call.
		if (authRevision > preQueueRevision && accessToken) {
			scheduleProactiveRefresh();
			return true;
		}
		return performRefresh();
	});
	activeRefreshPromise = promise;
	try {
		return await promise;
	} finally {
		if (activeRefreshPromise === promise) {
			activeRefreshPromise = null;
		}
	}
}

async function performRefresh(): Promise<boolean> {
	const guard = createSessionGuard();
	// Refresh token is in an HttpOnly cookie — sent automatically by the browser.
	try {
		const response = await api.post<LoginResponse>('/api/auth/refresh', undefined, true);
		if (!guard.isValid()) return false;
		setSession(response);
		broadcastSessionCredentials(buildCredentialsPayload(response));
		return true;
	} catch (e) {
		if (!guard.isValid()) return false;
		if (e instanceof HttpError && (e.status === 401 || e.status === 403)) {
			// Clear local state without advancing shared revision —
			// this is a local observation, not an authoritative logout.
			// Other tabs discover the failure independently.
			clearSessionState();
			const returnUrl =
				typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
			errorStore.setSessionExpired(returnUrl);
		}
		return false;
	}
}

async function logout(): Promise<void> {
	await withAuthLock(async () => {
		// Cancel proactive refresh first to prevent race: the timer could fire
		// during the await below and restore the session we're trying to end.
		if (refreshTimer) {
			clearTimeout(refreshTimer);
			refreshTimer = null;
		}
		// Capture auth credentials before clearing the session — the server
		// call needs them, but we clear local state first so concurrent code
		// paths see an unauthenticated state immediately.
		const token = accessToken;
		const csrf = getCsrfToken();
		const sid = currentSessionId;
		clearSession();
		broadcastLogout(sid, authRevision);

		// Mark logout intent in localStorage with the session's sessionId (a
		// non-secret UUID) — ties the intent to the specific session being
		// logged out. Persists across tabs and page reloads until the server
		// confirms revocation or a genuinely new session (different sessionId)
		// supersedes it.
		setLogoutIntent(sid);

		const success = await attemptServerLogout(token, csrf, sid);
		if (success) {
			clearLogoutIntent();
		}
		// If failed, the intent stays so initialize() will retry.
	});
}

function setLogoutIntent(sessionId: string | null): void {
	try {
		if (typeof localStorage !== 'undefined') {
			// Stores the sessionId (non-secret UUID), not the CSRF token.
			// Persistent storage audit (AUD-R6-05): no secrets in localStorage.
			localStorage.setItem('nyravio_logout_intent', sessionId || '1');
		}
	} catch {
		// Storage unavailable in some contexts (private browsing, etc.)
	}
}

function clearLogoutIntent(): void {
	try {
		if (typeof localStorage !== 'undefined') {
			localStorage.removeItem('nyravio_logout_intent');
		}
	} catch {
		// Storage unavailable
	}
}

function getLogoutIntent(): string | null {
	try {
		if (typeof localStorage !== 'undefined') {
			return localStorage.getItem('nyravio_logout_intent');
		}
	} catch {
		// Storage unavailable
	}
	return null;
}

function hasLogoutIntent(): boolean {
	return getLogoutIntent() !== null;
}

async function attemptServerLogout(
	token: string | null,
	csrf: string | null,
	sessionId?: string | null
): Promise<boolean> {
	try {
		// Always call the server — even without a Bearer token the cookie-based
		// logout path on the server will revoke the session via the refresh cookie.
		// When retrying a failed logout (no token/csrf), pass the sessionId so the
		// server can target the correct session for revocation.
		await api.post('/api/auth/logout', sessionId ? { sessionId } : undefined, true, {
			...(token ? { Authorization: `Bearer ${token}` } : {}),
			...(csrf ? { 'X-CSRF-Token': csrf } : {})
		});
		return true;
	} catch {
		// Server unreachable — intent flag stays for retry on next initialize.
		return false;
	}
}

/**
 * Apply credentials received from another tab via BroadcastChannel.
 * This replaces the previous "session-update" approach that triggered
 * a redundant refresh call (ping-pong bug). The broadcasting tab
 * shares its credentials directly — the receiver applies them without
 * making a server call.
 */
function applyBroadcastCredentials(msg: AuthMessage & { type: 'session-credentials' }): void {
	// Stale message — shared revision must only advance.
	if (msg.revision <= authRevision) return;

	// Full isolation when user or session identity changes — abort
	// in-flight requests and clear session-scoped stores to prevent
	// data from a previous session leaking into the new one.
	if (user && user.id !== msg.user.id) {
		advanceSession();
		clearAllStores();
	} else if (currentSessionId && msg.sessionId && currentSessionId !== msg.sessionId) {
		advanceSession();
		clearAllStores();
	}

	accessToken = msg.accessToken;
	currentSessionId = msg.sessionId;
	// Use absolute expiry from sender — avoids artificially extending
	// token lifetime when broadcast delivery is delayed.
	tokenExpiresAt = msg.tokenExpiresAt;
	user = msg.user;
	authRevision = msg.revision;
	loadAvatarBlob(msg.user.avatarUrl);
	// Always set CSRF — when session identity changed, the old token
	// must not persist. A null csrfToken correctly clears the stale value.
	setCsrfToken(msg.csrfToken);
	scheduleProactiveRefresh();
}

async function createSessionFromSetup(response: LoginResponse): Promise<void> {
	await withAuthLock(async () => {
		setSession(response);
		broadcastSessionCredentials(buildCredentialsPayload(response));
	});
}

async function initialize(): Promise<void> {
	configureAuth({
		getAccessToken: () => accessToken,
		onRefreshNeeded: silentRefresh,
		onAuthFailure: () => {
			// Clear local state without advancing shared revision —
			// this is a local observation, not an authoritative logout.
			clearSessionState();
			const returnUrl =
				typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
			errorStore.setSessionExpired(returnUrl);
		},
		getSessionSignal
	});

	// Seed local revision from shared storage so stale broadcasts from
	// prior sessions are correctly filtered from the start.
	authRevision = readSharedRevision();

	// Remove legacy localStorage tokens from the pre-cookie migration era.
	// Before the HttpOnly cookie migration, refresh tokens (nyravio_rt) and
	// trusted device tokens (nyravio_tdt) were stored in localStorage. These
	// keys are no longer read by any code path — this cleanup prevents stale
	// secrets from lingering in browser storage. The removal runs on every
	// initialize() call; once all deployed clients have run at least one
	// session post-migration, this block can be removed.
	try {
		if (typeof localStorage !== 'undefined') {
			localStorage.removeItem('nyravio_rt');
			localStorage.removeItem('nyravio_tdt');
		}
	} catch {
		// Storage unavailable — legacy tokens remain but are unused.
	}

	// Coordinate session state across browser tabs via BroadcastChannel.
	onAuthMessage((msg) => {
		if (msg.type === 'logout') {
			// Stale logout — revision must only advance.
			if (msg.revision <= authRevision) return;
			// Session-bound: only clear this tab's session if the logout
			// targets our session or is a blanket logout (no sessionId).
			if (msg.sessionId && currentSessionId && msg.sessionId !== currentSessionId) {
				return;
			}
			clearSessionState();
			authRevision = msg.revision;
			const returnUrl =
				typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
			errorStore.setSessionExpired(returnUrl);
		} else if (msg.type === 'session-credentials') {
			// Another tab completed an auth operation — apply the credentials
			// directly instead of triggering a redundant refresh call. The
			// shared revision prevents applying stale messages.
			applyBroadcastCredentials(msg);
		}
	});

	// Cross-tab coordination via storage events.
	if (typeof window !== 'undefined') {
		window.addEventListener('storage', (e) => {
			if (e.key === 'nyravio_logout_intent' && e.newValue) {
				// Session-bound: only clear if the intent targets this session
				// or is a legacy blanket intent ('1'). A logout for a different
				// session must not destroy the current one.
				if (e.newValue !== '1' && currentSessionId && e.newValue !== currentSessionId) {
					return;
				}
				clearSessionState();
				const returnUrl = window.location.pathname + window.location.search;
				errorStore.setSessionExpired(returnUrl);
			} else if (e.key === AUTH_REVISION_KEY && e.newValue) {
				// Another tab advanced the shared revision. Update local
				// cache to maintain ordering. Credential sync happens via
				// BroadcastChannel; this handler only tracks the revision.
				const newRev = parseInt(e.newValue, 10) || 0;
				if (newRev > authRevision) {
					authRevision = newRev;
				}
			}
		});
	}

	if (hasLogoutIntent()) {
		// A previous logout failed to reach the server — retry the server-side
		// revocation under the auth lock so concurrent tabs don't race.
		await withAuthLock(async () => {
			if (!hasLogoutIntent()) return; // Another tab already handled it
			const intentSessionId = getLogoutIntent();
			const success = await attemptServerLogout(null, null, intentSessionId);
			if (success) {
				clearLogoutIntent();
			}
		});
		// Don't attempt silent refresh — user intended to log out.
	} else {
		// Always attempt silent refresh — the HttpOnly refresh token cookie
		// is invisible to JS, so we let the server decide if a session exists.
		await silentRefresh();
	}
	initialized = true;
}

function loadAvatarBlob(url: string | null): void {
	if (avatarBlobUrl) {
		URL.revokeObjectURL(avatarBlobUrl);
		avatarBlobUrl = null;
	}
	if (!url) return;
	const guard = createSessionGuard();
	fetchBlobUrl(url, 'avatar')
		.then((blobUrl) => {
			if (guard.isValid()) {
				avatarBlobUrl = blobUrl;
			} else {
				URL.revokeObjectURL(blobUrl);
			}
		})
		.catch(() => {
			if (guard.isValid()) {
				avatarBlobUrl = null;
			}
		});
}

function updateAvatarUrl(avatarUrl: string | null): void {
	if (user) {
		user = { ...user, avatarUrl };
		loadAvatarBlob(avatarUrl);
	}
}

export const authService = {
	get user() {
		return user;
	},
	get avatarBlobUrl() {
		return avatarBlobUrl;
	},
	get isAuthenticated() {
		return accessToken !== null;
	},
	get isInitialized() {
		return initialized;
	},
	login,
	verifyMfa,
	logout,
	refresh: silentRefresh,
	initialize,
	createSession: createSessionFromSetup,
	updateAvatarUrl,
	createSessionGuard,
	getSessionSignal
};
