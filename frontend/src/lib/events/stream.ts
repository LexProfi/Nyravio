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

import { getAuthHeaders, attemptRefresh } from '#lib/api/client.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import type { RealtimeEvent } from './types.ts';

const EVENT_STREAM_URL = '/api/events/stream';

export interface StreamHandlers {
	onEvent(event: RealtimeEvent): void;
	onSystemGap(): void;
	onShuttingDown(): void;
	onSessionRevoked(): void;
	onConnected(connectionId: string): void;
	onDisconnected(reason: 'network' | 'unauthorized' | 'closed'): void;
	onHeartbeat(): void;
}

export interface SseFrame {
	id: string | null;
	event: string | null;
	data: string | null;
}

export function parseSseFrames(
	raw: string,
	buffer: string
): { frames: SseFrame[]; remainder: string } {
	const combined = buffer + raw;
	const parts = combined.split('\n\n');
	const remainder = parts.pop() ?? '';
	const frames: SseFrame[] = [];

	for (const part of parts) {
		if (part.trim().length === 0) continue;
		const frame: SseFrame = { id: null, event: null, data: null };
		let isComment = false;

		for (const line of part.split('\n')) {
			if (line.startsWith(':')) {
				isComment = true;
				continue;
			}
			const colonIndex = line.indexOf(':');
			if (colonIndex < 0) continue;
			const field = line.substring(0, colonIndex);
			const value = line.substring(colonIndex + 1).trimStart();

			switch (field) {
				case 'id':
					frame.id = value;
					break;
				case 'event':
					frame.event = value;
					break;
				case 'data':
					frame.data = frame.data !== null ? frame.data + '\n' + value : value;
					break;
			}
		}

		if (isComment && frame.id === null && frame.event === null && frame.data === null) {
			frames.push({ id: null, event: null, data: null });
		} else if (frame.data !== null || frame.event !== null) {
			frames.push(frame);
		}
	}

	return { frames, remainder };
}

const PENDING_CLOSE = 'nyravio.events.pending-close';

// A disconnect can precede pagehide, and browsers may discard the keepalive. Only hand off an ID that the
// previous document already closed, never a live identifier that a cloned tab
// could inherit. Retry once, independently of opening the new subscription.
function retryInterruptedClose(): void {
	try {
		const id = sessionStorage.getItem(PENDING_CLOSE);
		if (!id) return;
		sessionStorage.removeItem(PENDING_CLOSE);
		void closeEventStream(id);
	} catch {
		// Storage may be disabled. The transport still detects disconnects.
	}
}

export async function closeEventStream(
	connectionId: string,
	retryIfUnconfirmed = false
): Promise<void> {
	if (!/^[a-zA-Z0-9-]{1,64}$/.test(connectionId)) return;
	const headers = getAuthHeaders();
	if (!headers.Authorization) return;
	if (retryIfUnconfirmed) {
		try {
			sessionStorage.setItem(PENDING_CLOSE, connectionId);
		} catch {
			// Keep sending the close even if storage is unavailable.
		}
	}
	try {
		const response = await fetch(`${EVENT_STREAM_URL}/${connectionId}`, {
			method: 'DELETE',
			headers,
			keepalive: true
		});
		if (
			retryIfUnconfirmed &&
			response.ok &&
			sessionStorage.getItem(PENDING_CLOSE) === connectionId
		) {
			sessionStorage.removeItem(PENDING_CLOSE);
		}
	} catch {
		// Offline or already retryIfUnconfirmed. Server-side transport cleanup remains authoritative.
	}
}

export async function connectEventStream(
	lastEventId: string | null,
	handlers: StreamHandlers,
	signal: AbortSignal
): Promise<void> {
	const sessionSignal = authService.getSessionSignal();
	const combinedSignal = AbortSignal.any([sessionSignal, signal]);
	if (!combinedSignal.aborted) retryInterruptedClose();
	const response = await doConnect(lastEventId, handlers, combinedSignal, false);
	if (!response) return;
	await consumeStream(response, handlers, combinedSignal);
}

async function doConnect(
	lastEventId: string | null,
	handlers: StreamHandlers,
	signal: AbortSignal,
	isRetry: boolean
): Promise<Response | null> {
	const headers = getAuthHeaders();
	delete headers['Content-Type'];
	headers['Accept'] = 'text/event-stream';
	if (lastEventId) {
		headers['Last-Event-ID'] = lastEventId;
	}

	let response: Response;
	try {
		response = await fetch(EVENT_STREAM_URL, { headers, signal });
	} catch {
		if (signal.aborted) return null;
		handlers.onDisconnected('network');
		return null;
	}

	if (response.status === 401 && !isRetry) {
		if (signal.aborted) return null;
		const refreshed = await attemptRefresh();
		if (refreshed && !signal.aborted) {
			return doConnect(lastEventId, handlers, signal, true);
		}
		if (!signal.aborted) {
			handlers.onDisconnected('unauthorized');
		}
		return null;
	}

	if (response.status === 401 || response.status === 403) {
		handlers.onDisconnected('unauthorized');
		return null;
	}

	if (!response.ok) {
		handlers.onDisconnected('network');
		return null;
	}

	return response;
}

async function consumeStream(
	response: Response,
	handlers: StreamHandlers,
	signal: AbortSignal
): Promise<void> {
	if (!response.body) {
		handlers.onDisconnected('closed');
		return;
	}

	const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
	let buffer = '';

	try {
		while (true) {
			const { done, value } = await reader.read();
			if (done || signal.aborted) break;

			const result = parseSseFrames(value, buffer);
			buffer = result.remainder;

			for (const frame of result.frames) {
				if (signal.aborted) return;
				if (frame.id === null && frame.event === null && frame.data === null) {
					handlers.onHeartbeat();
					continue;
				}

				dispatchFrame(frame, handlers);
			}
		}

		if (!signal.aborted) {
			handlers.onDisconnected('closed');
		}
	} catch {
		if (!signal.aborted) {
			handlers.onDisconnected('network');
		}
	} finally {
		try {
			await reader.cancel();
		} catch {
			// already closed
		}
	}
}

function dispatchFrame(frame: SseFrame, handlers: StreamHandlers): void {
	const eventType = frame.event;

	if (eventType === 'system.connected') {
		let connectionId = '';
		if (frame.data) {
			try {
				const parsed = JSON.parse(frame.data);
				connectionId = parsed.payload?.connectionId ?? parsed.connectionId ?? '';
			} catch {
				// ignore parse error
			}
		}
		handlers.onConnected(connectionId);
		return;
	}

	if (eventType === 'system.gap') {
		handlers.onSystemGap();
		return;
	}

	if (eventType === 'system.overflow') {
		handlers.onSystemGap();
		return;
	}

	if (eventType === 'system.shutting_down') {
		handlers.onShuttingDown();
		return;
	}

	if (eventType === 'system.session_revoked') {
		handlers.onSessionRevoked();
		return;
	}

	if (eventType === 'system.heartbeat') {
		handlers.onHeartbeat();
		return;
	}

	if (!frame.data) return;

	try {
		const envelope = JSON.parse(frame.data) as RealtimeEvent;
		if (frame.id) {
			envelope.id = frame.id;
		}
		handlers.onEvent(envelope);
	} catch {
		// ignore malformed event data
	}
}
