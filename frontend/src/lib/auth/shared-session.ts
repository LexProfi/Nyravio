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

// Cross-tab storage contains ordering and logout markers only. The service owns
// the credentials and decides when an observed revision has actually been applied.
export const AUTH_REVISION_KEY = 'nyravio_auth_rev';
export const LOGOUT_INTENT_KEY = 'nyravio_logout_intent';

export function isStaleRevision(incoming: number, applied: number, observed: number): boolean {
	// A storage event may precede the credentials for the same revision.
	return incoming <= applied || incoming < observed;
}

export function readSharedRevision(): number {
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

// Caller holds the auth lock. In-memory revisions remain authoritative when storage fails.
export function publishRevision(applied: number, observed: number): number {
	const next = Math.max(readSharedRevision(), applied, observed) + 1;
	try {
		localStorage.setItem(AUTH_REVISION_KEY, String(next));
	} catch {
		// Storage can be unavailable even when the browser exposes localStorage.
	}
	return next;
}

export function readLogoutIntent(): string | null {
	try {
		return localStorage.getItem(LOGOUT_INTENT_KEY);
	} catch {
		return null;
	}
}

const RETIRED = 'retired:';

export function logoutSessionId(raw: string | null): string | null {
	if (!raw) return null;
	const value = raw.startsWith(RETIRED) ? raw.slice(RETIRED.length) : raw;
	const suffix = value.lastIndexOf('@');
	return suffix > 0 ? value.slice(0, suffix) : value;
}

export function isActiveIntent(raw: string | null): raw is string {
	return raw !== null && !raw.startsWith(RETIRED);
}

// Older tabs wrote a session ID or blanket '1' without a revision. Compare the
// exact snapshot for those intents after awaiting a response from the server.
export function intentOwner(raw: string): number | string {
	const suffix = raw.lastIndexOf('@');
	if (suffix < 0) return raw;
	const revision = parseInt(raw.slice(suffix + 1), 10);
	return Number.isNaN(revision) ? raw : revision;
}

export function setLogoutIntent(sessionId: string | null, revision: number): void {
	try {
		localStorage.setItem(LOGOUT_INTENT_KEY, `${sessionId || '1'}@${revision}`);
	} catch {
		// The local logout still proceeds without shared storage.
	}
}

function ownedBy(current: string | null, owner: number | string): boolean {
	return typeof owner === 'number' ? !!current?.endsWith(`@${owner}`) : current === owner;
}

// Unconditional removal is reserved for a superseding login.
export function clearLogoutIntent(owner?: number | string): void {
	try {
		if (owner !== undefined && !ownedBy(localStorage.getItem(LOGOUT_INTENT_KEY), owner)) return;
		localStorage.removeItem(LOGOUT_INTENT_KEY);
	} catch {
		// Storage unavailable.
	}
}

// A rejected retry still blocks silent refresh, but must not be retried again.
export function retireLogoutIntent(owner: number | string): void {
	try {
		const current = localStorage.getItem(LOGOUT_INTENT_KEY);
		if (current && isActiveIntent(current) && ownedBy(current, owner)) {
			localStorage.setItem(LOGOUT_INTENT_KEY, RETIRED + current);
		}
	} catch {
		// Storage unavailable.
	}
}
