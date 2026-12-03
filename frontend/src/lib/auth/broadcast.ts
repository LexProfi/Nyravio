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

export interface SessionCredentialsPayload {
	accessToken: string;
	csrfToken: string | null;
	user: { id: string; displayName: string; role: string; avatarUrl: string | null };
	expiresIn: number;
	/** Absolute token expiry (Date.now()-based) from the sender. Receivers
	 *  use this directly instead of recomputing from expiresIn — avoids
	 *  artificially extending token lifetime on delayed delivery. */
	tokenExpiresAt: number;
	sessionId: string | null;
	/** Shared auth revision — monotonically increasing, stored in
	 *  localStorage, updated under the Web Lock. */
	revision: number;
}

interface SessionCredentialsMessage extends SessionCredentialsPayload {
	type: 'session-credentials';
}

interface LogoutMessage {
	type: 'logout';
	sessionId: string | null;
	revision: number;
}

export type AuthMessage = SessionCredentialsMessage | LogoutMessage;

type AuthMessageCallback = (msg: AuthMessage) => void;

const CHANNEL_NAME = 'nyravio-auth';

let channel: BroadcastChannel | null = null;

function getChannel(): BroadcastChannel | null {
	if (channel) return channel;
	if (typeof BroadcastChannel === 'undefined') return null;
	try {
		channel = new BroadcastChannel(CHANNEL_NAME);
	} catch {
		// BroadcastChannel may throw in restrictive contexts (e.g. some test runners)
	}
	return channel;
}

export function broadcastLogout(sessionId: string | null, revision: number): void {
	getChannel()?.postMessage({
		type: 'logout',
		sessionId,
		revision
	} satisfies LogoutMessage);
}

export function broadcastSessionCredentials(data: SessionCredentialsPayload): void {
	getChannel()?.postMessage({
		type: 'session-credentials',
		...data
	} satisfies SessionCredentialsMessage);
}

export function onAuthMessage(callback: AuthMessageCallback): () => void {
	const ch = getChannel();
	if (!ch) return () => {};

	const handler = (e: MessageEvent) => {
		if (
			e.data &&
			typeof e.data === 'object' &&
			typeof e.data.type === 'string' &&
			typeof e.data.revision === 'number'
		) {
			callback(e.data as AuthMessage);
		}
	};
	ch.addEventListener('message', handler);
	return () => ch.removeEventListener('message', handler);
}
