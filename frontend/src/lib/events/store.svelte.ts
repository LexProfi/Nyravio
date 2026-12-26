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
import { closeEventStream, connectEventStream } from './stream.ts';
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

function scheduleReconnect(attempt: number): void {
	clearReconnectTimer();
	if (stopped) return;

	connectionState = 'reconnecting';
	const delay = Math.min(
		INITIAL_BACKOFF_MS * Math.pow(2, attempt) + Math.random() * 500,
		MAX_BACKOFF_MS
	);

	reconnectTimer = setTimeout(() => {
		reconnectTimer = null;
		attemptConnect(attempt);
	}, delay);
}

function attemptConnect(attempt: number): void {
	if (stopped) return;

	clearHeartbeatTimer();
	connectionState = 'connecting';
	abortController = new AbortController();
	const signal = abortController.signal;

	let connectionId = '';
	function release() {
		if (connectionId) void closeEventStream(connectionId, signal.reason === 'unconfirmed-close');
		connectionId = '';
	}
	signal.addEventListener('abort', release, { once: true });

	function retry() {
		if (signal.aborted) return;
		clearHeartbeatTimer();
		abortController?.abort('unconfirmed-close');
		scheduleReconnect(attempt + 1);
	}

	function heartbeat() {
		if (signal.aborted) return;
		clearHeartbeatTimer();
		heartbeatTimer = setTimeout(retry, HEARTBEAT_TIMEOUT_MS);
	}

	function expire() {
		connectionId = '';
		disconnect();
		const returnUrl =
			typeof window !== 'undefined' ? window.location.pathname + window.location.search : '/';
		errorStore.setSessionExpired(returnUrl);
	}

	const handlers: StreamHandlers = {
		onConnected(id) {
			if (signal.aborted) return;
			connectionId = id;
			connectionState = 'connected';
			heartbeat();
		},
		onEvent(event) {
			if (signal.aborted) return;
			if (event.id) lastEventId = event.id;
			heartbeat();
			dispatch(event);
		},
		onSystemGap() {
			if (signal.aborted) return;
			heartbeat();
			dispatch({ id: '', type: 'system.gap', timestamp: new Date().toISOString(), payload: {} });
		},
		onShuttingDown: retry,
		onSessionRevoked() {
			if (signal.aborted) return;
			expire();
			dispatch({
				id: '',
				type: 'system.session_revoked',
				timestamp: new Date().toISOString(),
				payload: {}
			});
		},
		onDisconnected(reason) {
			if (signal.aborted) return;
			if (reason === 'unauthorized') expire();
			else retry();
		},
		onHeartbeat() {
			if (signal.aborted) return;
			// Only reset backoff after a stable connection, never on a handshake loop.
			attempt = 0;
			heartbeat();
		}
	};

	heartbeat();
	void connectEventStream(lastEventId, handlers, signal).then(retry, retry);
}

function connect(): void {
	if (connectionState !== 'disconnected') return;
	if (!authService.isAuthenticated) return;
	stopped = false;
	attemptConnect(0);
}

function disconnect(event?: PageTransitionEvent): void {
	stopped = true;
	clearReconnectTimer();
	clearHeartbeatTimer();
	if (abortController) {
		abortController.abort(event && !event.persisted ? 'unconfirmed-close' : undefined);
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
