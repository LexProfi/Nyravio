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

import { api, configureAuth, fetchBlobUrl, setCsrfToken } from '../api/client';
import { HttpError, type LoginResponse, type LoginResult, isMfaChallenge } from '../api/types';
import { errorStore } from '#lib/errors/store.svelte.ts';
import { clearAllStores } from '#lib/session/registry.ts';

const REFRESH_TOKEN_KEY = 'nyravio_rt';
const TRUSTED_DEVICE_KEY = 'nyravio_tdt';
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

function getStoredRefreshToken(): string | null {
	try {
		return localStorage.getItem(REFRESH_TOKEN_KEY);
	} catch {
		return null;
	}
}

function storeRefreshToken(token: string): void {
	try {
		localStorage.setItem(REFRESH_TOKEN_KEY, token);
	} catch {
		// localStorage unavailable
	}
}

function clearRefreshToken(): void {
	try {
		localStorage.removeItem(REFRESH_TOKEN_KEY);
	} catch {
		// localStorage unavailable
	}
}

function getStoredTrustedDeviceToken(): string | null {
	try {
		return localStorage.getItem(TRUSTED_DEVICE_KEY);
	} catch {
		return null;
	}
}

function storeTrustedDeviceToken(token: string): void {
	try {
		localStorage.setItem(TRUSTED_DEVICE_KEY, token);
	} catch {
		// localStorage unavailable
	}
}

function clearTrustedDeviceToken(): void {
	try {
		localStorage.removeItem(TRUSTED_DEVICE_KEY);
	} catch {
		// localStorage unavailable
	}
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
	if (user && user.id !== response.userId) {
		advanceSession();
	}
	accessToken = response.accessToken;
	storeRefreshToken(response.refreshToken);
	tokenExpiresAt = Date.now() + response.expiresIn * 1000;
	user = {
		id: response.userId,
		displayName: response.displayName,
		role: response.role,
		avatarUrl: response.avatarUrl ?? null
	};
	loadAvatarBlob(user.avatarUrl);
	if (response.trustedDeviceToken) {
		storeTrustedDeviceToken(response.trustedDeviceToken);
	}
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
	clearRefreshToken();
	setCsrfToken(null);
	if (refreshTimer) {
		clearTimeout(refreshTimer);
		refreshTimer = null;
	}
	clearAllStores();
}

async function login(email: string, password: string): Promise<LoginResult> {
	const trustedToken = getStoredTrustedDeviceToken();
	const extraHeaders: Record<string, string> | undefined = trustedToken
		? { 'X-Trusted-Device-Token': trustedToken }
		: undefined;
	const result = await api.post<LoginResult>(
		'/api/auth/login',
		{ email, password },
		true,
		extraHeaders
	);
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
	const guard = createSessionGuard();
	const refreshToken = getStoredRefreshToken();
	if (!refreshToken) return false;

	try {
		const response = await api.post<LoginResponse>('/api/auth/refresh', { refreshToken }, true);
		if (!guard.isValid()) return false;
		setSession(response);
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
	// Capture the access token before clearing the session — the server
	// call needs it for authenticated logout, but we clear local state
	// first so concurrent code paths see an unauthenticated state
	// immediately (defense-in-depth: no stale token usage window).
	const token = accessToken;
	clearSession();
	try {
		if (token) {
			await fetch('/api/auth/logout', {
				method: 'POST',
				headers: { Authorization: `Bearer ${token}` }
			});
		}
	} catch {
		// best-effort — server may be unreachable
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

	const refreshToken = getStoredRefreshToken();
	if (refreshToken) {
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
	clearTrustedDeviceToken,
	updateAvatarUrl,
	createSessionGuard,
	getSessionSignal
};
