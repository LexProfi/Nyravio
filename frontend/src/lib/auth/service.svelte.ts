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
import { broadcastLogout, broadcastSessionUpdate, onAuthMessage } from './broadcast';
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
	// Clear any stale logout intent from a previous failed logout —
	// a successful session establishment supersedes it.
	setLogoutIntent(false);
	if (user && user.id !== response.userId) {
		// Different user — abort all in-flight requests pinned to old session.
		advanceSession();
	}
	accessToken = response.accessToken;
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
	scheduleProactiveRefresh();
}

function clearSession(): void {
	advanceSession();
	accessToken = null;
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

async function login(email: string, password: string): Promise<LoginResult> {
	// Trusted device token is now an HttpOnly cookie sent automatically.
	const result = await api.post<LoginResult>('/api/auth/login', { email, password }, true);
	if (!isMfaChallenge(result)) {
		setSession(result);
	}
	return result;
}

async function verifyMfa(
	mfaPendingToken: string,
	totpCode?: string,
	recoveryCode?: string,
	trustDevice?: boolean
): Promise<LoginResponse> {
	const result = await api.post<LoginResponse>(
		'/api/auth/mfa/verify',
		{ mfaPendingToken, totpCode, recoveryCode, trustDevice },
		true
	);
	setSession(result);
	return result;
}

async function silentRefresh(): Promise<boolean> {
	// Deduplicate concurrent refresh calls — proactive timer, reactive 401
	// retry, and multi-tab coordination all share a single in-flight request.
	if (activeRefreshPromise) return activeRefreshPromise;
	const promise = doSilentRefresh();
	activeRefreshPromise = promise;
	try {
		return await promise;
	} finally {
		if (activeRefreshPromise === promise) {
			activeRefreshPromise = null;
		}
	}
}

async function doSilentRefresh(): Promise<boolean> {
	// Use Web Locks API for cross-tab mutual exclusion on refresh.
	// Only one tab at a time performs the server call; other tabs queue
	// behind the lock. BroadcastChannel handles state notifications.
	if (typeof navigator !== 'undefined' && navigator.locks) {
		return navigator.locks.request('nyravio-refresh', () => performRefresh());
	}
	// Fallback for environments without Web Locks API (SSR, older browsers).
	return performRefresh();
}

async function performRefresh(): Promise<boolean> {
	const guard = createSessionGuard();
	// Refresh token is in an HttpOnly cookie — sent automatically by the browser.
	try {
		const response = await api.post<LoginResponse>('/api/auth/refresh', undefined, true);
		if (!guard.isValid()) return false;
		setSession(response);
		broadcastSessionUpdate();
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
	clearSession();
	broadcastLogout();

	// Mark logout intent in localStorage — persists across tabs and page
	// reloads until the server confirms revocation or a new login succeeds.
	// This replaces sessionStorage (which was per-tab only).
	setLogoutIntent(true);

	const success = await attemptServerLogout(token, csrf);
	if (success) {
		setLogoutIntent(false);
	}
	// If failed, the intent flag stays so initialize() will retry.
}

function setLogoutIntent(value: boolean): void {
	try {
		if (typeof localStorage !== 'undefined') {
			if (value) {
				localStorage.setItem('nyravio_logout_intent', '1');
			} else {
				localStorage.removeItem('nyravio_logout_intent');
			}
		}
	} catch {
		// Storage unavailable in some contexts (private browsing, etc.)
	}
}

function hasLogoutIntent(): boolean {
	try {
		if (typeof localStorage !== 'undefined') {
			return localStorage.getItem('nyravio_logout_intent') === '1';
		}
	} catch {
		// Storage unavailable
	}
	return false;
}

async function attemptServerLogout(token: string | null, csrf: string | null): Promise<boolean> {
	try {
		// Always call the server — even without a Bearer token the cookie-based
		// logout path on the server will revoke the session via the refresh cookie.
		await api.post('/api/auth/logout', undefined, true, {
			...(token ? { Authorization: `Bearer ${token}` } : {}),
			...(csrf ? { 'X-CSRF-Token': csrf } : {})
		});
		return true;
	} catch {
		// Server unreachable — intent flag stays for retry on next initialize.
		return false;
	}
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
			clearSession();
			const returnUrl =
				typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
			errorStore.setSessionExpired(returnUrl);
		}
	});

	// Cross-tab coordination via storage event — when another tab sets the
	// logout intent flag, this tab clears its session immediately.
	if (typeof window !== 'undefined') {
		window.addEventListener('storage', (e) => {
			if (e.key === 'nyravio_logout_intent' && e.newValue === '1') {
				clearSession();
				const returnUrl = window.location.pathname + window.location.search;
				errorStore.setSessionExpired(returnUrl);
			}
		});
	}

	if (hasLogoutIntent()) {
		// A previous logout failed to reach the server — retry the server-side
		// revocation (the refresh cookie is still present), then clear the flag.
		await attemptServerLogout(null, null);
		setLogoutIntent(false);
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
	createSession: setSession,
	updateAvatarUrl,
	createSessionGuard,
	getSessionSignal
};
