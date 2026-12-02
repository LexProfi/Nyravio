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
// Monotonically increasing counter for cross-tab broadcast ordering.
// Incremented on every setSession() and clearSession() — unlike
// sessionGeneration (cancellation epoch), this advances on refresh too.
let broadcastVersion = 0;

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
	if (user && user.id !== response.userId) {
		// Different user — abort all in-flight requests pinned to old session.
		advanceSession();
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
	broadcastVersion++;
	scheduleProactiveRefresh();
}

function clearSession(): void {
	advanceSession();
	broadcastVersion++;
	accessToken = null;
	currentSessionId = null;
	user = null;
	if (avatarBlobUrl) {
		URL.revokeObjectURL(avatarBlobUrl);
		avatarBlobUrl = null;
	}
	tokenExpiresAt = 0;
	// Refresh token cookie is cleared by the backend on logout response.
	setCsrfToken(null);
	if (refreshTimer) {
		clearTimeout(refreshTimer);
		refreshTimer = null;
	}
	clearAllStores();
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
		sessionId: currentSessionId,
		version: broadcastVersion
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
	const promise = withAuthLock(async () => {
		// Post-lock validity: another tab may have logged out while we
		// were queued. Proceeding with refresh would re-establish a
		// session the user intended to end.
		if (hasLogoutIntent()) return false;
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
			clearSession();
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
		broadcastLogout(sid, broadcastVersion);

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
	// Full isolation when user or session identity changes — abort
	// in-flight requests and clear UI stores to prevent data mixing.
	if (user && user.id !== msg.user.id) {
		advanceSession();
		clearAllStores();
	} else if (currentSessionId && msg.sessionId && currentSessionId !== msg.sessionId) {
		advanceSession();
	}
	accessToken = msg.accessToken;
	currentSessionId = msg.sessionId;
	tokenExpiresAt = Date.now() + msg.expiresIn * 1000;
	user = msg.user;
	broadcastVersion = msg.version;
	loadAvatarBlob(msg.user.avatarUrl);
	if (msg.csrfToken) {
		setCsrfToken(msg.csrfToken);
	}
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
			clearSession();
			const returnUrl =
				typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
			errorStore.setSessionExpired(returnUrl);
		},
		getSessionSignal
	});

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
			// Only clear this tab's session if the logout targets our session
			// or is a blanket logout (no sessionId). A logout from a different
			// session (e.g. a stale tab) must not destroy the current one.
			if (msg.sessionId && currentSessionId && msg.sessionId !== currentSessionId) {
				return;
			}
			clearSession();
			broadcastVersion = msg.version;
			const returnUrl =
				typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
			errorStore.setSessionExpired(returnUrl);
		} else if (msg.type === 'session-credentials') {
			// Another tab completed an auth operation — apply the credentials
			// directly instead of triggering a redundant refresh call. The
			// broadcast version counter prevents applying stale messages.
			if (msg.version > broadcastVersion) {
				applyBroadcastCredentials(msg);
			}
		}
	});

	// Cross-tab coordination via storage event — when another tab sets the
	// logout intent flag, this tab clears its session immediately. The
	// stored value is the session's sessionId (non-secret UUID), so any
	// non-null newValue indicates a logout intent was set.
	if (typeof window !== 'undefined') {
		window.addEventListener('storage', (e) => {
			if (e.key === 'nyravio_logout_intent' && e.newValue) {
				clearSession();
				const returnUrl = window.location.pathname + window.location.search;
				errorStore.setSessionExpired(returnUrl);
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
