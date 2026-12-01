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

type AuthMessageType = 'logout' | 'session-update';

interface AuthMessage {
	type: AuthMessageType;
}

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

export function broadcastLogout(): void {
	getChannel()?.postMessage({ type: 'logout' } satisfies AuthMessage);
}

export function broadcastSessionUpdate(): void {
	getChannel()?.postMessage({ type: 'session-update' } satisfies AuthMessage);
}

export function onAuthMessage(callback: AuthMessageCallback): () => void {
	const ch = getChannel();
	if (!ch) return () => {};

	const handler = (e: MessageEvent) => {
		if (e.data && typeof e.data === 'object' && typeof e.data.type === 'string') {
			callback(e.data as AuthMessage);
		}
	};
	ch.addEventListener('message', handler);
	return () => ch.removeEventListener('message', handler);
}
