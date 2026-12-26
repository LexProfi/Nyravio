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

import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { parseSseFrames, connectEventStream, type StreamHandlers } from '../stream';

// Module-level session controller used by the authService mock below.
// Each test that needs a fresh session signal should reassign sessionAc.
let sessionAc = new AbortController();

vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: {
		getSessionSignal: vi.fn(() => sessionAc.signal)
	}
}));

vi.mock('#lib/api/client.ts', () => ({
	getAuthHeaders: vi.fn(() => ({ 'X-Requested-With': 'Nyravio' })),
	attemptRefresh: vi.fn(() => Promise.resolve(false))
}));

function makeHandlers(): StreamHandlers & {
	events: Array<{ type: string; payload: Record<string, unknown> }>;
	systemGaps: number;
	shuttingDowns: number;
	sessionRevocations: number;
	connections: string[];
	disconnections: Array<'network' | 'unauthorized' | 'closed'>;
	heartbeats: number;
} {
	const events: Array<{ type: string; payload: Record<string, unknown> }> = [];
	const connections: string[] = [];
	const disconnections: Array<'network' | 'unauthorized' | 'closed'> = [];

	return {
		events,
		systemGaps: 0,
		shuttingDowns: 0,
		sessionRevocations: 0,
		connections,
		disconnections,
		heartbeats: 0,
		onEvent(event) {
			events.push({ type: event.type, payload: event.payload });
		},
		onSystemGap() {
			this.systemGaps++;
		},
		onShuttingDown() {
			this.shuttingDowns++;
		},
		onSessionRevoked() {
			this.sessionRevocations++;
		},
		onConnected(connectionId: string) {
			connections.push(connectionId);
		},
		onDisconnected(reason) {
			disconnections.push(reason);
		},
		onHeartbeat() {
			this.heartbeats++;
		}
	};
}

describe('parseSseFrames', () => {
	it('parses a single complete frame', () => {
		const raw =
			'id: 1\nevent: test.event\ndata: {"id":1,"type":"test.event","timestamp":"2026-01-01T00:00:00Z","payload":{"key":"value"}}\n\n';
		const { frames, remainder } = parseSseFrames(raw, '');

		expect(frames).toHaveLength(1);
		expect(frames[0].id).toBe('1');
		expect(frames[0].event).toBe('test.event');
		expect(frames[0].data).toContain('"key":"value"');
		expect(remainder).toBe('');
	});

	it('parses multiple frames', () => {
		const raw = 'id: 1\nevent: a\ndata: {"id":1}\n\n' + 'id: 2\nevent: b\ndata: {"id":2}\n\n';
		const { frames, remainder } = parseSseFrames(raw, '');

		expect(frames).toHaveLength(2);
		expect(frames[0].event).toBe('a');
		expect(frames[1].event).toBe('b');
		expect(remainder).toBe('');
	});

	it('buffers partial frames', () => {
		const { frames: frames1, remainder: rem1 } = parseSseFrames('id: 1\nevent: test', '');
		expect(frames1).toHaveLength(0);
		expect(rem1).toBe('id: 1\nevent: test');

		const { frames: frames2, remainder: rem2 } = parseSseFrames('\ndata: {"id":1}\n\n', rem1);
		expect(frames2).toHaveLength(1);
		expect(frames2[0].id).toBe('1');
		expect(frames2[0].event).toBe('test');
		expect(rem2).toBe('');
	});

	it('recognizes heartbeat comment frames', () => {
		const raw = ': heartbeat\n\n';
		const { frames, remainder } = parseSseFrames(raw, '');

		expect(frames).toHaveLength(1);
		expect(frames[0].id).toBeNull();
		expect(frames[0].event).toBeNull();
		expect(frames[0].data).toBeNull();
		expect(remainder).toBe('');
	});

	it('handles multi-line data fields', () => {
		const raw = 'id: 1\nevent: test\ndata: line1\ndata: line2\n\n';
		const { frames } = parseSseFrames(raw, '');

		expect(frames).toHaveLength(1);
		expect(frames[0].data).toBe('line1\nline2');
	});

	it('handles multiple chunks accumulating', () => {
		const chunk1 = 'id: 5\neve';
		const { frames: f1, remainder: r1 } = parseSseFrames(chunk1, '');
		expect(f1).toHaveLength(0);

		const chunk2 = 'nt: thread.title_updated\nda';
		const { frames: f2, remainder: r2 } = parseSseFrames(chunk2, r1);
		expect(f2).toHaveLength(0);

		const chunk3 =
			'ta: {"id":5,"type":"thread.title_updated","timestamp":"2026-01-01","payload":{"threadId":"t1","title":"Test"}}\n\n';
		const { frames: f3, remainder: r3 } = parseSseFrames(chunk3, r2);
		expect(f3).toHaveLength(1);
		expect(f3[0].id).toBe('5');
		expect(f3[0].event).toBe('thread.title_updated');
		expect(r3).toBe('');
	});

	it('ignores empty frames between double newlines', () => {
		const raw = '\n\nid: 1\nevent: test\ndata: ok\n\n';
		const { frames } = parseSseFrames(raw, '');

		expect(frames).toHaveLength(1);
		expect(frames[0].event).toBe('test');
	});

	it('returns empty frames for empty input', () => {
		const { frames, remainder } = parseSseFrames('', '');
		expect(frames).toHaveLength(0);
		expect(remainder).toBe('');
	});

	it('handles frame with only event and no data', () => {
		const raw = 'event: system.gap\n\n';
		const { frames } = parseSseFrames(raw, '');

		expect(frames).toHaveLength(1);
		expect(frames[0].event).toBe('system.gap');
		expect(frames[0].data).toBeNull();
	});
});

it('still closes on unload if the browser blocks session storage', async () => {
	const { getAuthHeaders } = await import('#lib/api/client.ts');
	const { closeEventStream } = await import('../stream');
	const fetchClose = vi.fn().mockResolvedValue({ ok: true });
	const unavailable = () => {
		throw new DOMException('blocked', 'SecurityError');
	};
	vi.stubGlobal('sessionStorage', { setItem: unavailable, getItem: unavailable });
	vi.stubGlobal('fetch', fetchClose);
	try {
		vi.mocked(getAuthHeaders).mockReturnValueOnce({ Authorization: 'Bearer test' });
		await closeEventStream('tab-1', true);
		expect(fetchClose).toHaveBeenCalledWith(
			'/api/events/stream/tab-1',
			expect.objectContaining({ method: 'DELETE', keepalive: true })
		);
		await closeEventStream('../other', true);
		expect(fetchClose).toHaveBeenCalledTimes(1);
	} finally {
		vi.unstubAllGlobals();
	}
});
describe('connectEventStream', () => {
	let fetchMock: ReturnType<typeof vi.fn>;

	beforeEach(() => {
		sessionAc = new AbortController();
		fetchMock = vi.fn();
		vi.stubGlobal('fetch', fetchMock);
		vi.stubGlobal('localStorage', {
			getItem: vi.fn(() => null),
			setItem: vi.fn(),
			removeItem: vi.fn()
		});
	});

	afterEach(() => {
		vi.unstubAllGlobals();
	});

	function makeStreamBody(chunks: string[]): ReadableStream<Uint8Array> {
		const encoder = new TextEncoder();
		let index = 0;
		return new ReadableStream({
			pull(controller) {
				if (index < chunks.length) {
					controller.enqueue(encoder.encode(chunks[index++]));
				} else {
					controller.close();
				}
			}
		});
	}

	function makeOkResponse(chunks: string[]): Response {
		return {
			ok: true,
			status: 200,
			body: makeStreamBody(chunks),
			headers: new Headers({ 'content-type': 'text/event-stream' })
		} as unknown as Response;
	}

	it('dispatches regular events', async () => {
		const sseData =
			'id: 1\nevent: thread.title_updated\ndata: {"id":1,"type":"thread.title_updated","timestamp":"2026-01-01T00:00:00Z","payload":{"threadId":"t1","title":"Test"}}\n\n';
		fetchMock.mockResolvedValue(makeOkResponse([sseData]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.events).toHaveLength(1);
		expect(handlers.events[0].type).toBe('thread.title_updated');
		expect(handlers.events[0].payload).toEqual({ threadId: 't1', title: 'Test' });
	});

	it('dispatches system.connected event', async () => {
		const sseData = 'event: system.connected\ndata: {"payload":{"connectionId":"conn-1"}}\n\n';
		fetchMock.mockResolvedValue(makeOkResponse([sseData]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.connections).toHaveLength(1);
		expect(handlers.connections[0]).toBe('conn-1');
	});

	it('dispatches system.gap event', async () => {
		const sseData = 'event: system.gap\ndata: {}\n\n';
		fetchMock.mockResolvedValue(makeOkResponse([sseData]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.systemGaps).toBe(1);
	});

	it('dispatches system.shutting_down event', async () => {
		const sseData = 'event: system.shutting_down\ndata: {}\n\n';
		fetchMock.mockResolvedValue(makeOkResponse([sseData]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.shuttingDowns).toBe(1);
	});

	it('dispatches system.session_revoked event', async () => {
		const sseData = 'event: system.session_revoked\ndata: {"reason":"session_revoked"}\n\n';
		fetchMock.mockResolvedValue(makeOkResponse([sseData]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.sessionRevocations).toBe(1);
	});

	it('recognizes heartbeat comment frames', async () => {
		const sseData = ': heartbeat\n\n';
		fetchMock.mockResolvedValue(makeOkResponse([sseData]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.heartbeats).toBe(1);
	});

	it('dispatches system.heartbeat event as heartbeat', async () => {
		const sseData =
			'event: system.heartbeat\ndata: {"seq":1,"timestamp":"2026-01-01T00:00:00Z"}\n\n';
		fetchMock.mockResolvedValue(makeOkResponse([sseData]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.heartbeats).toBe(1);
		expect(handlers.events).toHaveLength(0);
	});

	it('dispatches system.overflow as gap', async () => {
		const sseData = 'event: system.overflow\ndata: {"reason":"delivery_overflow"}\n\n';
		fetchMock.mockResolvedValue(makeOkResponse([sseData]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.systemGaps).toBe(1);
		expect(handlers.events).toHaveLength(0);
	});

	it('ends the session after a second unauthorized handshake', async () => {
		const { attemptRefresh } = await import('#lib/api/client.ts');
		vi.mocked(attemptRefresh).mockResolvedValueOnce(true);
		fetchMock.mockResolvedValue({ status: 401, ok: false });
		const handlers = makeHandlers();
		await connectEventStream(null, handlers, new AbortController().signal);
		expect(fetchMock).toHaveBeenCalledTimes(2);
		expect(handlers.disconnections).toEqual(['unauthorized']);
	});

	it('calls onDisconnected on network error', async () => {
		fetchMock.mockRejectedValue(new Error('Network failure'));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.disconnections).toEqual(['network']);
	});

	it('calls onDisconnected closed when stream ends', async () => {
		fetchMock.mockResolvedValue(makeOkResponse([]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.disconnections).toEqual(['closed']);
	});

	it('sends Last-Event-ID header when provided', async () => {
		fetchMock.mockResolvedValue(makeOkResponse([]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream('42', handlers, ac.signal);

		const callHeaders = fetchMock.mock.calls[0][1].headers;
		expect(callHeaders['Last-Event-ID']).toBe('42');
	});

	it('does not send Last-Event-ID when null', async () => {
		fetchMock.mockResolvedValue(makeOkResponse([]));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		const callHeaders = fetchMock.mock.calls[0][1].headers;
		expect(callHeaders['Last-Event-ID']).toBeUndefined();
	});

	it('returns silently when signal is already aborted', async () => {
		fetchMock.mockRejectedValue(new DOMException('Aborted', 'AbortError'));

		const handlers = makeHandlers();
		const ac = new AbortController();
		ac.abort();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.disconnections).toHaveLength(0);
	});

	it('handles non-200 response', async () => {
		fetchMock.mockResolvedValue({
			ok: false,
			status: 500,
			body: null,
			headers: new Headers()
		} as unknown as Response);

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.disconnections).toEqual(['network']);
	});

	it('handles null response body', async () => {
		fetchMock.mockResolvedValue({
			ok: true,
			status: 200,
			body: null,
			headers: new Headers()
		} as unknown as Response);

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		expect(handlers.disconnections).toEqual(['closed']);
	});

	it('aborts fetch when session signal fires before connection (DEF-012)', async () => {
		// Session signal is already aborted before the fetch resolves.
		sessionAc.abort();
		fetchMock.mockRejectedValue(new DOMException('Aborted', 'AbortError'));

		const handlers = makeHandlers();
		const ac = new AbortController();

		await connectEventStream(null, handlers, ac.signal);

		// combinedSignal is aborted (via session), so no disconnect callback fired.
		expect(handlers.disconnections).toHaveLength(0);
		// Fetch was called with an already-aborted signal.
		const fetchSignal: AbortSignal = fetchMock.mock.calls[0][1].signal;
		expect(fetchSignal.aborted).toBe(true);
	});

	it('tears down stream silently when session signal fires mid-stream (DEF-012)', async () => {
		// Provide a stream body that never closes on its own; the session abort
		// is what should terminate the read loop.
		let streamController!: ReadableStreamDefaultController<Uint8Array>;
		const neverEndingBody = new ReadableStream<Uint8Array>({
			start(c) {
				streamController = c;
			}
		});
		fetchMock.mockResolvedValue({
			ok: true,
			status: 200,
			body: neverEndingBody,
			headers: new Headers({ 'content-type': 'text/event-stream' })
		} as unknown as Response);

		const handlers = makeHandlers();
		const ac = new AbortController();

		// Start the stream, then abort the session signal after one tick.
		const streamPromise = connectEventStream(null, handlers, ac.signal);
		// Abort the session (simulates logout / user switch).
		sessionAc.abort();
		// Close the underlying stream to unblock the reader after abort.
		streamController.close();

		await streamPromise;

		// Session abort should suppress the onDisconnected callback.
		expect(handlers.disconnections).toHaveLength(0);
	});
});
