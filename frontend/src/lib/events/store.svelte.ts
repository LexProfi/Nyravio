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

import { SvelteMap, SvelteSet } from 'svelte/reactivity';
import { connectEventStream } from './stream.ts';
import type { RealtimeEvent, EventHandler, ConnectionState } from './types.ts';
import type { StreamHandlers } from './stream.ts';
import { errorStore } from '#lib/errors/store.svelte.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const INITIAL_BACKOFF_MS = 1000;
const MAX_BACKOFF_MS = 30_000;
const HEARTBEAT_TIMEOUT_MS = 60_000;

let connectionState: ConnectionState = $state('disconnected');
let lastEventId: string | null = null;
let abortController: AbortController | null = null;
let reconnectTimer: ReturnType<typeof setTimeout> | null = null;
let heartbeatTimer: ReturnType<typeof setTimeout> | null = null;
let stopped = false;
const listeners: SvelteMap<string, SvelteSet<EventHandler>> = new SvelteMap();

function subscribe(eventType: string, handler: EventHandler): () => void {
	let handlerSet = listeners.get(eventType);
	if (!handlerSet) {
		handlerSet = new SvelteSet();
		listeners.set(eventType, handlerSet);
	}
	handlerSet.add(handler);

	return () => {
		handlerSet!.delete(handler);
		if (handlerSet!.size === 0) {
			listeners.delete(eventType);
		}
	};
}

function dispatch(event: RealtimeEvent): void {
	const typed = listeners.get(event.type);
	if (typed) {
		for (const handler of typed) {
			try {
				handler(event);
			} catch {
				// handler error does not break dispatch
			}
		}
	}

	const wildcard = listeners.get('*');
	if (wildcard) {
		for (const handler of wildcard) {
			try {
				handler(event);
			} catch {
				// handler error does not break dispatch
			}
		}
	}
}

function resetHeartbeatTimer(): void {
	if (heartbeatTimer) clearTimeout(heartbeatTimer);
	heartbeatTimer = setTimeout(() => {
		if (abortController && !abortController.signal.aborted) {
			abortController.abort();
		}
	}, HEARTBEAT_TIMEOUT_MS);
}

function clearHeartbeatTimer(): void {
	if (heartbeatTimer) {
		clearTimeout(heartbeatTimer);
		heartbeatTimer = null;
	}
}

function clearReconnectTimer(): void {
	if (reconnectTimer) {
		clearTimeout(reconnectTimer);
		reconnectTimer = null;
	}
}

function scheduleReconnect(attempt: number, immediate: boolean): void {
	clearReconnectTimer();
	if (stopped) return;

	connectionState = 'reconnecting';
	const delay = immediate
		? 0
		: Math.min(INITIAL_BACKOFF_MS * Math.pow(2, attempt) + Math.random() * 500, MAX_BACKOFF_MS);

	reconnectTimer = setTimeout(() => {
		reconnectTimer = null;
		attemptConnect(immediate ? 0 : attempt);
	}, delay);
}

function attemptConnect(attempt: number): void {
	if (stopped) return;

	clearHeartbeatTimer();
	connectionState = 'connecting';
	abortController = new AbortController();
	const signal = abortController.signal;

	let connectedSuccessfully = false;

	const handlers: StreamHandlers = {
		onConnected() {
			connectionState = 'connected';
			connectedSuccessfully = true;
			resetHeartbeatTimer();
		},
		onEvent(event: RealtimeEvent) {
			if (event.id) {
				lastEventId = event.id;
			}
			resetHeartbeatTimer();
			dispatch(event);
		},
		onSystemGap() {
			resetHeartbeatTimer();
			dispatch({
				id: '',
				type: 'system.gap',
				timestamp: new Date().toISOString(),
				payload: {}
			});
		},
		onShuttingDown() {
			clearHeartbeatTimer();
			if (abortController && !abortController.signal.aborted) {
				abortController.abort();
			}
			scheduleReconnect(0, true);
		},
		onSessionRevoked() {
			clearHeartbeatTimer();
			stopped = true;
			if (abortController && !abortController.signal.aborted) {
				abortController.abort();
			}
			connectionState = 'disconnected';
			const returnUrl =
				typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
			errorStore.setSessionExpired(returnUrl);
			dispatch({
				id: '',
				type: 'system.session_revoked',
				timestamp: new Date().toISOString(),
				payload: {}
			});
		},
		onDisconnected(reason) {
			clearHeartbeatTimer();
			if (stopped) return;
			if (reason === 'unauthorized') {
				connectionState = 'disconnected';
				const returnUrl =
					typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
				errorStore.setSessionExpired(returnUrl);
				return;
			}
			scheduleReconnect(attempt + 1, false);
		},
		onHeartbeat() {
			resetHeartbeatTimer();
		}
	};

	connectEventStream(lastEventId, handlers, signal).then(() => {
		clearHeartbeatTimer();
		if (!stopped && connectionState !== 'disconnected' && !reconnectTimer) {
			scheduleReconnect(connectedSuccessfully ? 0 : attempt + 1, false);
		}
	});
}

function connect(): void {
	if (connectionState !== 'disconnected') return;
	if (!authService.isAuthenticated) return;
	stopped = false;
	attemptConnect(0);
}

function disconnect(): void {
	stopped = true;
	clearReconnectTimer();
	clearHeartbeatTimer();
	if (abortController) {
		abortController.abort();
		abortController = null;
	}
	connectionState = 'disconnected';
}

function clearOnLogout(): void {
	disconnect();
	lastEventId = null;
	listeners.clear();
}

registerSessionStore(clearOnLogout);

export const eventStore = {
	get connectionState(): ConnectionState {
		return connectionState;
	},
	subscribe,
	connect,
	disconnect,
	clearOnLogout
};
