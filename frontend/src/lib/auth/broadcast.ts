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
	sessionId: string | null;
	generation: number;
}

interface SessionCredentialsMessage extends SessionCredentialsPayload {
	type: 'session-credentials';
}

interface LogoutMessage {
	type: 'logout';
	sessionId: string | null;
	generation: number;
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

export function broadcastLogout(sessionId: string | null, generation: number): void {
	getChannel()?.postMessage({
		type: 'logout',
		sessionId,
		generation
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
			typeof e.data.generation === 'number'
		) {
			callback(e.data as AuthMessage);
		}
	};
	ch.addEventListener('message', handler);
	return () => ch.removeEventListener('message', handler);
}
