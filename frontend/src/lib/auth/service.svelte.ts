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

/**
 * AUD-R21-04: Typed outcome from logout() — callers check the result
 * before deciding on navigation/cleanup.
 * - 'completed': session ended (server call attempted, local state cleared)
 * - 'cancelled': tab-local recovery cancellation (no server call, Path B)
 * - 'superseded': session identity changed while queued — logout is moot
 */
export type LogoutResult = 'completed' | 'cancelled' | 'superseded';

/**
 * AUD-R24-01: Internal typed outcome from performRefresh().
 * Distinguishes three cases so the caller can apply the safety net only
 * when credentials were actually refreshed by broadcast ('stale'), not
 * when a genuine HTTP failure occurred ('error').
 * - 'success': HTTP call succeeded, credentials applied
 * - 'stale':   context was stale (identity changed during operation) —
 *              fresh credentials may already exist from broadcast
 * - 'error':   genuine HTTP failure or identity conflict with recovery
 */
type RefreshOutcome = 'success' | 'stale' | 'error';

let accessToken: string | null = $state(null);
let user: AuthUser | null = $state(null);
let avatarBlobUrl: string | null = $state(null);
let tokenExpiresAt: number = $state(0);
let initialized: boolean = $state(false);
let refreshTimer: ReturnType<typeof setTimeout> | null = null;
let recoveryTimer: ReturnType<typeof setTimeout> | null = null;
let recoveryAttempts = 0;
let recoveryGeneration = 0;
// AUD-R21-03: In-memory cancellation flag — primary state. sessionStorage
// is secondary (reload persistence). Avoids storage access on the hot path.
let recoveryCancelled = false;
// AUD-R22-03: Once true, in-memory state is authoritative — do not
// re-hydrate from sessionStorage. Prevents stale marker from being
// reloaded when removeItem() fails but memory was explicitly cleared.
let recoveryCancelledResolved = false;
const MAX_RECOVERY_ATTEMPTS = 2;

/**
 * AUD-R21-01: Immutable identity snapshot for a single refresh operation.
 * Created once before queueing and threaded through every stage —
 * deduplication, post-lock guard, HTTP request, response handling.
 */
interface RefreshOpContext {
	readonly sessionGen: number;
	readonly recoveryGen: number;
	readonly sessionId: string | null;
	readonly preQueueRevision: number;
}

// AUD-R20-02 / AUD-R21-01: Identity-tagged dedup — callers only join an
// in-flight refresh when it belongs to the same (sessionGen, recoveryGen).
let activeRefresh: {
	promise: Promise<boolean>;
	sessionGen: number;
	recoveryGen: number;
} | null = null;
let sessionGeneration = 0;
let sessionController = new AbortController();
let currentSessionId: string | null = null;
// Two-level revision tracking (AUD-R9-03/04, AUD-R10-02):
//
// appliedRevision — the revision of the last auth state actually applied
//   locally (setSession, clearSession, applyBroadcastCredentials). Used
//   for stale message rejection: a broadcast with revision <= appliedRevision
//   carries credentials/logout we already processed.
//
// observedRevision — the highest revision we have SEEN, from any source
//   (localStorage storage events, applied operations). Always >=
//   appliedRevision. Used as a secondary staleness guard: a broadcast
//   with revision LESS THAN observedRevision is stale even if it exceeds
//   appliedRevision (e.g., another tab advanced much further). A broadcast
//   with revision EQUAL to observedRevision is accepted — the storage
//   event may have delivered the revision number before the
//   BroadcastChannel delivers the corresponding credentials.
let appliedRevision = 0;
let observedRevision = 0;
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
	const next = Math.max(shared, appliedRevision, observedRevision) + 1;
	try {
		if (typeof localStorage !== 'undefined') {
			localStorage.setItem(AUTH_REVISION_KEY, String(next));
		}
	} catch {
		// Storage unavailable — revision tracked in-memory only
	}
	appliedRevision = next;
	observedRevision = next;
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

/**
 * Cancel any pending recovery timer without resetting the attempt counter.
 * Called by credential establishment paths (setSession, applyBroadcastCredentials)
 * and clearSessionState. AUD-R17-01: prevents stale recovery from rotating a
 * valid session that was established after the 409. Callers also increment
 * recoveryGeneration (AUD-R18-01) to invalidate in-flight recovery already
 * past the timer and waiting for the Web Lock.
 */
function cancelRecoveryTimer(): void {
	if (recoveryTimer) {
		clearTimeout(recoveryTimer);
		recoveryTimer = null;
	}
}

/**
 * AUD-R16-02 / AUD-R17-01 / AUD-R17-02: Deterministic recovery after HTTP 409.
 *
 * After clearSessionState(), currentSessionId is null and no proactive refresh
 * is scheduled. This timer guarantees a recovery attempt: after a short delay
 * (allowing BroadcastChannel to deliver credentials if available),
 * silentRefresh() runs. With currentSessionId=null, performRefresh() omits
 * X-Expected-Session — the server accepts whichever session the cookie carries.
 *
 * AUD-R17-01 / AUD-R18-01: Recovery is bound to its own recoveryGeneration
 * counter. If credentials arrive via setSession() or applyBroadcastCredentials()
 * before OR AFTER the timer fires, the recovery is invalidated — both pending
 * timers (cancelRecoveryTimer) and in-flight operations waiting for the Web Lock
 * (recoveryGeneration mismatch).
 *
 * AUD-R17-02: Recovery attempts are counted. After MAX_RECOVERY_ATTEMPTS
 * consecutive 409 recoveries, errorStore.setSessionExpired() is called for a
 * guaranteed terminal state. Network/5xx failures during recovery also trigger
 * terminal state (checked after silentRefresh completes).
 */
function scheduleRecoveryRefresh(): void {
	cancelRecoveryTimer();

	recoveryAttempts++;
	if (recoveryAttempts > MAX_RECOVERY_ATTEMPTS) {
		// Terminal state: max recovery attempts exceeded.
		const returnUrl =
			typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
		errorStore.setSessionExpired(returnUrl);
		return;
	}

	// AUD-R18-01: Bind to recovery-specific generation — unlike sessionGeneration,
	// recoveryGeneration is incremented by ALL credential-establishment paths
	// (including applyBroadcastCredentials when transitioning from null→new session,
	// where identityChanged is false and sessionGeneration stays the same).
	// This invalidates both pending timers AND in-flight recovery already waiting
	// for the Web Lock inside silentRefresh().
	const myRecoveryGen = ++recoveryGeneration;
	recoveryTimer = setTimeout(async () => {
		recoveryTimer = null;
		if (recoveryGeneration !== myRecoveryGen) return;
		// AUD-R20-03: Recovery cancelled in this tab — skip.
		if (isRecoveryCancelled()) return;
		const success = await silentRefresh();
		// AUD-R17-02: If recovery failed and we're still in the same recovery
		// generation (not because of a new 409 which schedules another recovery,
		// or new credentials arriving via broadcast/setSession), set terminal state.
		if (!success && recoveryGeneration === myRecoveryGen) {
			const returnUrl =
				typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
			errorStore.setSessionExpired(returnUrl);
		}
	}, 150);
}

function setSession(response: LoginResponse): void {
	const newSessionId = extractSessionId(response.accessToken);

	// AUD-R17-01 / AUD-R18-01: Cancel any pending recovery timer AND
	// invalidate in-flight recovery (already waiting for Web Lock).
	// Reset the attempt counter so future 409 recoveries start fresh.
	cancelRecoveryTimer();
	recoveryGeneration++;
	recoveryAttempts = 0;

	// A new session supersedes a stale logout intent only when the
	// session identity has actually changed (login, MFA, setup — not
	// refresh). The intent stores the sessionId of the session being
	// logged out; if the new session has a different sessionId, the old
	// logout is irrelevant. During refresh, the sessionId stays the
	// same so the intent survives — preventing silent refresh from
	// cancelling an in-progress logout.
	const intentSessionId = getLogoutIntentSessionId();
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
	// A successful session establishment supersedes any stale
	// sessionExpired state (e.g. from a failed initialization refresh
	// in a fresh browser context where no cookies existed yet).
	errorStore.dismissSessionExpired();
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
	cancelRecoveryTimer();
	recoveryGeneration++;
	// Do NOT reset recoveryAttempts here — clearSessionState is called
	// by the 409 handler before scheduleRecoveryRefresh, and the counter
	// must survive to enforce MAX_RECOVERY_ATTEMPTS (AUD-R17-02).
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
		revision: appliedRevision
	};
}

async function login(email: string, password: string): Promise<LoginResult> {
	return withAuthLock(async () => {
		// Trusted device token is now an HttpOnly cookie sent automatically.
		const result = await api.post<LoginResult>('/api/auth/login', { email, password }, true);
		if (!isMfaChallenge(result)) {
			// AUD-R20-03: Explicit login clears recovery-cancelled marker.
			clearRecoveryCancelled();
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
		// AUD-R20-03: Explicit MFA verification clears recovery-cancelled marker.
		clearRecoveryCancelled();
		setSession(result);
		broadcastSessionCredentials(buildCredentialsPayload(result));
		return result;
	});
}

async function silentRefresh(): Promise<boolean> {
	// AUD-R21-01: Capture a single immutable identity snapshot BEFORE
	// any queuing. This same context is threaded through deduplication,
	// post-lock guards, HTTP request and response handling.
	const ctx: RefreshOpContext = {
		sessionGen: sessionGeneration,
		recoveryGen: recoveryGeneration,
		sessionId: currentSessionId,
		preQueueRevision: appliedRevision
	};

	// AUD-R20-02 / AUD-R21-01: Identity-aware deduplication — only join
	// an in-flight refresh when it belongs to the same identity context.
	if (
		activeRefresh &&
		activeRefresh.sessionGen === ctx.sessionGen &&
		activeRefresh.recoveryGen === ctx.recoveryGen
	) {
		return activeRefresh.promise;
	}

	const promise = withAuthLock(async () => {
		// Post-lock validity: another tab may have logged out while we
		// were queued. Proceeding with refresh would re-establish a
		// session the user intended to end.
		if (hasLogoutIntent()) return false;
		// AUD-R20-03: Recovery cancelled in this tab — user explicitly
		// logged out during 409 recovery. Do not auto-recover.
		if (isRecoveryCancelled()) return false;
		// AUD-R21-01: Session identity changed — this refresh belongs
		// to the wrong session. Hard gate, always bail.
		if (sessionGeneration !== ctx.sessionGen) return false;
		// Re-read authoritative shared revision from storage (AUD-R11-01) —
		// the corresponding storage event may not have been delivered yet.
		const authoritativeRevision = readSharedRevision();
		if (authoritativeRevision > observedRevision) {
			observedRevision = authoritativeRevision;
		}
		// AUD-R22-01: Freshness check BEFORE recoveryGeneration check.
		// A same-session broadcast increments recoveryGeneration but delivers
		// valid credentials — the refresh is already satisfied and must NOT
		// bail out. Checking freshness first distinguishes three outcomes:
		//   1. Same session, fresh credentials → satisfied (return true)
		//   2. recoveryGen changed, no fresh same-session creds → stale (false)
		//   3. Neither → proceed with HTTP call
		if (
			appliedRevision > ctx.preQueueRevision &&
			appliedRevision >= authoritativeRevision &&
			accessToken &&
			tokenExpiresAt > Date.now() &&
			currentSessionId === ctx.sessionId
		) {
			scheduleProactiveRefresh();
			return true;
		}
		// AUD-R22-01: If recoveryGeneration changed and credentials are NOT
		// fresh for the same session, the operation context is stale — another
		// recovery, cancellation, or identity transition path ran. EXCEPT when
		// the session identity is unchanged (same sessionId): a same-session
		// broadcast bumped recoveryGen but authoritative revision is ahead,
		// meaning another tab has newer data. Proceed to HTTP to get it.
		if (recoveryGeneration !== ctx.recoveryGen) {
			// When ctx.sessionId is null (recovery/no-session state), ANY
			// recoveryGen change means the context is stale — there is no
			// session identity to prove continuity. This covers logout's
			// pre-lock cancellation during 409 recovery.
			if (!ctx.sessionId || currentSessionId !== ctx.sessionId) return false;
		}
		// AUD-R21-01: Pass the original context through — performRefresh
		// uses it for staleness checks and X-Expected-Session header.
		const outcome = await performRefresh(ctx);
		// AUD-R24-01: Safety net only applies when the HTTP response was
		// discarded as stale ('stale') — fresh credentials may exist from
		// broadcast. Genuine HTTP failures ('error') must propagate so the
		// API client triggers onAuthFailure. Without this distinction,
		// network errors or HTTP 500s where the old JWT hasn't expired
		// would be silently swallowed as successful refreshes.
		// AUD-R25-02: Also verify that applied credentials are authoritative —
		// appliedRevision >= observedRevision ensures we haven't seen a newer
		// revision (via storage event) that hasn't been applied yet. Without
		// this, stale credentials from an older broadcast could be accepted
		// while a newer revision is pending delivery via BroadcastChannel.
		if (
			outcome === 'stale' &&
			accessToken &&
			tokenExpiresAt > Date.now() &&
			currentSessionId === ctx.sessionId &&
			appliedRevision >= observedRevision
		) {
			scheduleProactiveRefresh();
			return true;
		}
		return outcome === 'success';
	});
	activeRefresh = { promise, sessionGen: ctx.sessionGen, recoveryGen: ctx.recoveryGen };
	try {
		return await promise;
	} finally {
		if (activeRefresh?.promise === promise) {
			activeRefresh = null;
		}
	}
}

/**
 * Execute the HTTP refresh call. Called only from silentRefresh() while
 * holding the auth lock. The caller's RefreshOpContext is threaded through
 * to avoid re-capturing identity (AUD-R21-01).
 */
async function performRefresh(ctx: RefreshOpContext): Promise<RefreshOutcome> {
	// AUD-R23-01: Capture state just before the HTTP call. silentRefresh's
	// post-lock checks have already validated recoveryGeneration changes
	// from before this point (same-session broadcast → proceed to HTTP).
	// isStale() detects only changes that happen DURING the HTTP round-trip,
	// distinguishing a late HTTP error (stale request) from a genuine auth
	// failure of the current session. Without this, a late 401 from a
	// concurrent token rotation destroys fresh credentials delivered by
	// broadcast while the HTTP request was in flight.
	const preHttpRecoveryGen = recoveryGeneration;
	const preHttpAppliedRev = appliedRevision;

	const isStale = () => {
		// Hard gate: session identity fundamentally changed.
		if (sessionGeneration !== ctx.sessionGen) return true;
		// Detect changes during the HTTP round-trip only.
		if (recoveryGeneration !== preHttpRecoveryGen) {
			// Null session: any change is stale (no identity continuity).
			if (!ctx.sessionId) return true;
			// Different session: identity transition.
			if (currentSessionId !== ctx.sessionId) return true;
			// Same session, but credentials updated during the HTTP call —
			// the response (success or error) is from a superseded request.
			if (appliedRevision > preHttpAppliedRev) return true;
		}
		return false;
	};

	// Refresh token is in an HttpOnly cookie — sent automatically by the browser.
	// AUD-R12-01: Send expected session identity so the server can reject
	// cross-session rotation when the browser cookie changed between tabs.
	// Use the session ID from the original context, not current state.
	const expectedSessionHeaders = ctx.sessionId
		? { 'X-Expected-Session': ctx.sessionId }
		: undefined;
	try {
		const response = await api.post<LoginResponse>(
			'/api/auth/refresh',
			undefined,
			true,
			expectedSessionHeaders
		);
		// AUD-R20-01: Check identity after HTTP response — credentials may
		// have arrived via broadcast while we were waiting for the server.
		if (isStale()) return 'stale';
		setSession(response);
		broadcastSessionCredentials(buildCredentialsPayload(response));
		return 'success';
	} catch (e) {
		// AUD-R20-01: Check identity after HTTP error — same rationale.
		if (isStale()) return 'stale';
		// AUD-R15-03: 409 Conflict means the browser's cookie belongs to a
		// different session than our local credentials represent. The local
		// auth state is stale — credentials must not be used for new requests.
		// clearSessionState() enforces the invariant that active credentials
		// are always consistent with their session identity:
		//   1. advanceSession() aborts in-flight requests (prevents onAuthFailure
		//      from showing error screen for the abandoned session)
		//   2. All credentials and session-scoped stores are cleared
		//   3. currentSessionId becomes null — the next refresh enters the
		//      initialization/recovery lifecycle where X-Expected-Session is
		//      correctly omitted
		// Recovery: BroadcastChannel delivers the new session (fast path),
		// or scheduleRecoveryRefresh() fires after 150ms and refreshes
		// without X-Expected-Session (AUD-R16-02 deterministic path).
		if (e instanceof HttpError && e.status === 409) {
			clearSessionState();
			scheduleRecoveryRefresh();
			return 'error';
		}
		if (e instanceof HttpError && (e.status === 401 || e.status === 403)) {
			// Clear local state without advancing shared revision —
			// this is a local observation, not an authoritative logout.
			// Other tabs discover the failure independently.
			clearSessionState();
			const returnUrl =
				typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
			errorStore.setSessionExpired(returnUrl);
		}
		return 'error';
	}
}

async function logout(): Promise<LogoutResult> {
	// Capture session identity BEFORE queuing for the lock (AUD-R9-05).
	// If the session changes while we wait (another tab logs in as a
	// different user, or broadcasts credentials for a new session), the
	// original logout intent is moot — we must not clear the new session.
	const preQueueGeneration = sessionGeneration;
	// AUD-R20-03: Capture target session BEFORE queuing. This determines
	// which logout path to take: targeted (sid !== null) or local
	// cancellation (sid === null, i.e. during 409 recovery window).
	const targetSessionId = currentSessionId;

	// AUD-R21-02: Pre-lock cancellation intent — synchronously invalidate
	// any in-flight or pending recovery BEFORE queuing for the lock.
	// A recovery refresh already waiting for the lock will see the
	// recoveryGeneration mismatch and bail out when it acquires the lock.
	cancelRecoveryTimer();
	recoveryGeneration++;
	if (!targetSessionId) {
		// AUD-R21-03: Path B — set in-memory cancellation flag immediately
		// so isRecoveryCancelled() returns true even before lock acquisition.
		recoveryCancelled = true;
		recoveryCancelledResolved = true;
		// AUD-R22-03: Persist to sessionStorage immediately (pre-lock) so
		// a page reload during lock wait preserves the cancellation intent.
		try {
			if (typeof sessionStorage !== 'undefined') {
				sessionStorage.setItem('nyravio_recovery_cancelled', '1');
			}
		} catch {
			// sessionStorage unavailable — in-memory flag is primary
		}
	}

	return withAuthLock(async () => {
		// AUD-R21-04: Post-lock identity check — if sessionGeneration
		// advanced while queued, the logout is for a gone session.
		if (sessionGeneration !== preQueueGeneration) return 'superseded';

		// Cancel proactive refresh first to prevent race: the timer could fire
		// during the await below and restore the session we're trying to end.
		if (refreshTimer) {
			clearTimeout(refreshTimer);
			refreshTimer = null;
		}

		// AUD-R20-03 Path B: Local recovery cancellation.
		// During 409 recovery (currentSessionId === null, token === null),
		// the tab has no credentials to authorize a server logout. Sending
		// an untargeted server call would use the cookie — revoking whatever
		// session the cookie carries (possibly another tab's valid session).
		// Instead: clear local state (without advancing shared revision —
		// this is a tab-local decision, not a cross-tab event), persist
		// the tab-local cancellation marker, and skip server call + broadcast.
		if (!targetSessionId) {
			// AUD-R22-04: If credentials appeared while we were queued
			// (broadcast from another tab), a new session is active.
			// Don't destroy it — the user's intent to cancel recovery
			// is moot since recovery already succeeded via broadcast.
			if (accessToken) return 'superseded';
			clearSessionState();
			// sessionStorage was already persisted pre-lock (AUD-R22-03).
			return 'cancelled';
		}

		// AUD-R20-03 Path A: Targeted session logout.
		// We have a known session identity — capture credentials for the
		// server call, then clear local state immediately so concurrent
		// code paths see an unauthenticated state.
		const token = accessToken;
		const csrf = getCsrfToken();

		clearSession();
		broadcastLogout(targetSessionId, appliedRevision);

		// AUD-R21-04: Store intent with revision-based ownership — only the
		// matching revision can clear/retire this intent, preventing cross-tab
		// races where one tab's confirmed logout clears another tab's newer intent.
		const intentRevision = appliedRevision;
		setLogoutIntent(targetSessionId, intentRevision);

		const result = await attemptServerLogout(token, csrf, targetSessionId);
		if (result === 'confirmed') {
			clearLogoutIntent(intentRevision);
		}
		// 'transient': intent stays so initialize() will retry.
		// 'rejected': intent stays — initial logout with credentials that
		// get rejected (CSRF issue) should be retried via initialize().

		// AUD-R22-04: A new session could have been established via broadcast
		// during the server call. If we're now authenticated with a different
		// session, the logout completed on the server but a new session is
		// active — return 'superseded' so callers don't navigate away.
		if (accessToken && currentSessionId && currentSessionId !== targetSessionId) {
			return 'superseded';
		}
		return 'completed';
	});
}

/**
 * AUD-R21-04: Store logout intent with revision-based ownership.
 * Format: "sessionId@revision" or "1@revision" (blanket).
 * Only the owner (matching revision) can clear/retire the intent.
 */
function setLogoutIntent(sessionId: string | null, revision: number): void {
	try {
		if (typeof localStorage !== 'undefined') {
			// Stores the sessionId (non-secret UUID) + revision, not the CSRF token.
			// Persistent storage audit (AUD-R6-05): no secrets in localStorage.
			localStorage.setItem('nyravio_logout_intent', `${sessionId || '1'}@${revision}`);
		}
	} catch {
		// Storage unavailable in some contexts (private browsing, etc.)
	}
}

/**
 * AUD-R21-04: Clear logout intent. When ownerRevision is provided,
 * only clear if the stored intent was set by the same revision —
 * prevents one tab's confirmed logout from clearing another tab's
 * newer intent.
 */
function clearLogoutIntent(ownerRevision?: number): void {
	try {
		if (typeof localStorage !== 'undefined') {
			if (ownerRevision !== undefined) {
				const raw = localStorage.getItem('nyravio_logout_intent');
				if (!raw || !raw.endsWith(`@${ownerRevision}`)) return;
			}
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

/**
 * AUD-R22-03: Check if recovery was cancelled in this tab via logout
 * during the 409 recovery window. In-memory flag is primary (avoids
 * storage access on the hot path); sessionStorage is secondary for
 * reload persistence. Once the in-memory state has been explicitly
 * set or cleared in this page lifecycle (recoveryCancelledResolved),
 * sessionStorage is never re-read — prevents stale marker rehydration
 * when removeItem() fails. Cleared only by explicit login(),
 * verifyMfa() or createSessionFromSetup() — not by auto-recovery.
 */
function isRecoveryCancelled(): boolean {
	if (recoveryCancelledResolved) return recoveryCancelled;
	// First check in this page lifecycle: hydrate from persisted state.
	try {
		if (typeof sessionStorage !== 'undefined') {
			if (sessionStorage.getItem('nyravio_recovery_cancelled') === '1') {
				recoveryCancelled = true;
			}
		}
	} catch {
		// sessionStorage unavailable — in-memory flag is authoritative
	}
	recoveryCancelledResolved = true;
	return recoveryCancelled;
}

function clearRecoveryCancelled(): void {
	recoveryCancelled = false;
	recoveryCancelledResolved = true;
	try {
		if (typeof sessionStorage !== 'undefined') {
			sessionStorage.removeItem('nyravio_recovery_cancelled');
		}
	} catch {
		// sessionStorage unavailable — in-memory flag already cleared
	}
}

/**
 * Returns true when the intent is active (needs server retry).
 * A retired intent (prefix "retired:") still blocks silentRefresh
 * but does not trigger server retry — the server already rejected
 * the logout and retrying is pointless (AUD-R10-01).
 */
function isLogoutIntentActive(): boolean {
	const raw = getLogoutIntent();
	return raw !== null && !raw.startsWith('retired:');
}

/**
 * Extract the session ID from the logout intent, stripping the
 * "retired:" prefix and "@revision" suffix if present.
 * Returns null when no intent exists.
 */
function getLogoutIntentSessionId(): string | null {
	const raw = getLogoutIntent();
	if (!raw) return null;
	let value = raw.startsWith('retired:') ? raw.slice(8) : raw;
	const atIdx = value.lastIndexOf('@');
	if (atIdx > 0) value = value.substring(0, atIdx);
	return value;
}

/**
 * AUD-R21-04: Extract the revision from the logout intent for
 * ownership verification. Returns null when no intent or no revision.
 */
function getLogoutIntentRevision(): number | null {
	const raw = getLogoutIntent();
	if (!raw) return null;
	const atIdx = raw.lastIndexOf('@');
	if (atIdx < 0) return null;
	const rev = parseInt(raw.substring(atIdx + 1), 10);
	return isNaN(rev) ? null : rev;
}

/**
 * Transition an active intent to retired state. The intent still
 * blocks silentRefresh (user intended to log out) but will not
 * trigger server retry on next initialize() (AUD-R10-01).
 * AUD-R21-04: When ownerRevision is provided, only retire if
 * the stored intent was set by the same revision.
 */
function retireLogoutIntent(ownerRevision?: number): void {
	try {
		if (typeof localStorage !== 'undefined') {
			const current = localStorage.getItem('nyravio_logout_intent');
			if (current && !current.startsWith('retired:')) {
				if (ownerRevision !== undefined && !current.endsWith(`@${ownerRevision}`)) return;
				localStorage.setItem('nyravio_logout_intent', 'retired:' + current);
			}
		}
	} catch {
		// Storage unavailable
	}
}

type ServerLogoutResult = 'confirmed' | 'transient' | 'rejected';

async function attemptServerLogout(
	token: string | null,
	csrf: string | null,
	sessionId?: string | null
): Promise<ServerLogoutResult> {
	try {
		// Always call the server — even without a Bearer token the cookie-based
		// logout path on the server will revoke the session via the refresh cookie.
		// When retrying a failed logout (no token/csrf), pass the sessionId so the
		// server can target the correct session for revocation.
		await api.post('/api/auth/logout', sessionId ? { sessionId } : undefined, true, {
			...(token ? { Authorization: `Bearer ${token}` } : {}),
			...(csrf ? { 'X-CSRF-Token': csrf } : {})
		});
		return 'confirmed';
	} catch (e) {
		// Classify the failure to decide retry strategy (AUD-R9-02):
		// - 401/403: permanent rejection — no credentials can authorize this
		//   logout. Session either already revoked or we have no way to prove
		//   ownership. Clearing the intent prevents infinite retry.
		// - Other HTTP errors (5xx) or network errors: transient failure,
		//   intent stays for retry on next initialize.
		if (e instanceof HttpError && (e.status === 401 || e.status === 403)) {
			return 'rejected';
		}
		return 'transient';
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
	// Stale message — revision must exceed the last APPLIED revision
	// AND must not be older than the highest OBSERVED revision (AUD-R10-02).
	// Equal to observedRevision is accepted: the storage event may deliver
	// the revision number before the BroadcastChannel delivers credentials.
	if (msg.revision <= appliedRevision || msg.revision < observedRevision) return;

	// AUD-R20-03: Recovery was cancelled in this tab — user explicitly
	// logged out during 409 recovery. Block credential application from
	// other tabs. Cleared only by explicit login() or verifyMfa().
	if (isRecoveryCancelled()) return;

	// Check logout intent before applying credentials (AUD-R10-05).
	// A new session from a different tab supersedes a stale intent
	// (consistent with setSession). But if the intent targets the SAME
	// session (or is a blanket '1'), block credential application —
	// the user intended to end this session and a refresh from another
	// tab must not silently restore it.
	const intentSessionId = getLogoutIntentSessionId();
	if (intentSessionId) {
		if (msg.sessionId && intentSessionId !== '1' && intentSessionId !== msg.sessionId) {
			// Different session supersedes the stale intent — clear and proceed.
			clearLogoutIntent();
		} else {
			// Same session, blanket intent ('1'), or no sessionId in message —
			// block credential application. The user intended to end this
			// session (or any session) and must not be silently re-authenticated.
			return;
		}
	}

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

	// AUD-R17-01 / AUD-R18-01: Cancel any pending recovery timer AND
	// invalidate in-flight recovery (already waiting for Web Lock).
	// This is critical when transitioning null→new session: identityChanged
	// is false (user/sessionId were null), so sessionGeneration does not
	// advance — only recoveryGeneration prevents the stale recovery.
	cancelRecoveryTimer();
	recoveryGeneration++;
	recoveryAttempts = 0;

	accessToken = msg.accessToken;
	currentSessionId = msg.sessionId;
	// Use absolute expiry from sender — avoids artificially extending
	// token lifetime when broadcast delivery is delayed.
	tokenExpiresAt = msg.tokenExpiresAt;
	user = msg.user;
	appliedRevision = msg.revision;
	observedRevision = Math.max(observedRevision, msg.revision);
	loadAvatarBlob(msg.user.avatarUrl);
	// Always set CSRF — when session identity changed, the old token
	// must not persist. A null csrfToken correctly clears the stale value.
	setCsrfToken(msg.csrfToken);
	// Same as setSession(): a valid broadcast from another tab supersedes
	// any stale sessionExpired state in this tab.
	errorStore.dismissSessionExpired();
	scheduleProactiveRefresh();
}

async function createSessionFromSetup(factory: () => Promise<LoginResponse>): Promise<void> {
	// Wrap both the HTTP call and state transition inside the auth lock,
	// consistent with login() and verifyMfa() (AUD-R10-04). This prevents
	// a race where another tab's broadcast could arrive between the HTTP
	// response and the lock acquisition.
	await withAuthLock(async () => {
		const response = await factory();
		// AUD-R21-03: Explicit session establishment clears recovery-cancelled marker.
		clearRecoveryCancelled();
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

	// Seed local revisions from shared storage so stale broadcasts from
	// prior sessions are correctly filtered from the start.
	const seedRevision = readSharedRevision();
	appliedRevision = seedRevision;
	observedRevision = seedRevision;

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
			// Stale logout — revision must exceed last APPLIED revision
			// and must not be older than observed revision (AUD-R10-02).
			if (msg.revision <= appliedRevision || msg.revision < observedRevision) return;
			// Session-bound: only clear this tab's session if the logout
			// targets our session or is a blanket logout (no sessionId).
			if (msg.sessionId && currentSessionId && msg.sessionId !== currentSessionId) {
				return;
			}
			clearSessionState();
			appliedRevision = msg.revision;
			observedRevision = Math.max(observedRevision, msg.revision);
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
				// session must not destroy the current one. Strip the 'retired:'
				// prefix and '@revision' suffix to compare the actual session ID.
				let intentSid = e.newValue.startsWith('retired:') ? e.newValue.slice(8) : e.newValue;
				const atIdx = intentSid.lastIndexOf('@');
				if (atIdx > 0) intentSid = intentSid.substring(0, atIdx);
				if (intentSid !== '1' && currentSessionId && intentSid !== currentSessionId) {
					return;
				}
				clearSessionState();
				const returnUrl = window.location.pathname + window.location.search;
				errorStore.setSessionExpired(returnUrl);
			} else if (e.key === AUTH_REVISION_KEY && e.newValue) {
				// Another tab advanced the shared revision. Update ONLY
				// observedRevision — we know something changed but have
				// not received the credentials/logout via BroadcastChannel
				// yet. Updating appliedRevision here would cause the
				// corresponding BroadcastChannel message (carrying the
				// same revision) to be rejected as stale (AUD-R9-03/04).
				const newRev = parseInt(e.newValue, 10) || 0;
				if (newRev > observedRevision) {
					observedRevision = newRev;
				}
			}
		});
	}

	if (hasLogoutIntent()) {
		// Logout intent exists — either active (needs server retry) or
		// retired (server rejected, no retry but still blocking).
		if (isLogoutIntentActive()) {
			// Active intent: retry server-side revocation under the auth lock.
			await withAuthLock(async () => {
				if (!isLogoutIntentActive()) return; // Another tab handled it
				const intentSessionId = getLogoutIntentSessionId();
				// AUD-R21-04: Capture intent revision for ownership verification.
				const intentRevision = getLogoutIntentRevision() ?? undefined;
				// AUD-R24-03: For legacy intents without @revision suffix,
				// intentRevision is undefined and clearLogoutIntent(undefined)
				// would skip the ownership check — unconditionally clearing any
				// intent, including one set by another tab during the async call.
				// Capture the raw value as a snapshot; after the server call,
				// verify the intent hasn't been replaced before clearing/retiring.
				const rawSnapshot = intentRevision === undefined ? getLogoutIntent() : null;
				const result = await attemptServerLogout(null, null, intentSessionId);
				if (rawSnapshot !== null && getLogoutIntent() !== rawSnapshot) {
					// Intent changed during the async call — another tab set a
					// newer intent. Do not clear or retire it.
					return;
				}
				if (result === 'confirmed') {
					// Server revoked the session — fully clear the intent.
					// Ownership check: only clear if revision matches (another
					// tab may have set a newer intent while we were calling the server).
					clearLogoutIntent(intentRevision);
				} else if (result === 'rejected') {
					// 401/403: no credentials can authorize this logout.
					// Retire the intent — stop retrying but keep blocking
					// silentRefresh. The user intended to log out; a stale
					// cookie must not silently restore the session (AUD-R10-01).
					retireLogoutIntent(intentRevision);
				}
				// 'transient': network/server error, intent stays active for
				// next retry.
			});
		}
		// Don't attempt silent refresh — user intended to log out.
		// This applies to both active (pending retry) and retired (server
		// rejected but user's intent stands) states.
	} else if (isRecoveryCancelled()) {
		// AUD-R20-03: User explicitly logged out during 409 recovery in
		// this tab. Do not auto-recover — wait for explicit login.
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
