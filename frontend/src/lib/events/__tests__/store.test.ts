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
import type { StreamHandlers } from '../stream';
import type { RealtimeEvent } from '../types';

let connectMock: ReturnType<typeof vi.fn>;

beforeEach(() => {
	vi.resetModules();
	connectMock = vi.fn(() => new Promise<void>(() => {}));

	vi.stubGlobal('localStorage', {
		getItem: vi.fn(() => null),
		setItem: vi.fn(),
		removeItem: vi.fn()
	});
	vi.stubGlobal('fetch', vi.fn());
});

afterEach(() => {
	vi.unstubAllGlobals();
	vi.restoreAllMocks();
});

async function importStore() {
	vi.doMock('../stream', () => ({
		connectEventStream: connectMock,
		closeEventStream: vi.fn()
	}));
	vi.doMock('#lib/auth/service.svelte.ts', () => ({
		authService: { isAuthenticated: true }
	}));
	vi.doMock('#lib/errors/store.svelte.ts', () => ({
		errorStore: { setSessionExpired: vi.fn() }
	}));
	vi.doMock('#lib/session/registry.ts', () => ({
		registerSessionStore: vi.fn()
	}));
	const mod = await import('../store.svelte');
	return mod.eventStore;
}

function makeEvent(type: string, id = '1'): RealtimeEvent {
	return {
		id,
		type,
		timestamp: '2026-01-01T00:00:00Z',
		payload: { key: 'value' }
	};
}

describe('eventStore.subscribe', () => {
	it('dispatches events to subscribed handlers', async () => {
		const store = await importStore();
		const received: RealtimeEvent[] = [];
		store.subscribe('test.event', (e) => received.push(e));

		connectMock.mockImplementation(
			async (_lastId: unknown, handlers: { onEvent: (e: RealtimeEvent) => void }) => {
				handlers.onEvent(makeEvent('test.event'));
			}
		);

		store.connect();
		await vi.waitFor(() => expect(received).toHaveLength(1));

		expect(received[0].type).toBe('test.event');
		expect(received[0].payload).toEqual({ key: 'value' });

		store.disconnect();
	});

	it('returns unsubscribe function', async () => {
		const store = await importStore();
		const received: RealtimeEvent[] = [];
		const unsub = store.subscribe('test.event', (e) => received.push(e));

		connectMock.mockImplementation(
			async (_lastId: unknown, handlers: { onEvent: (e: RealtimeEvent) => void }) => {
				handlers.onEvent(makeEvent('test.event', '1'));
			}
		);

		store.connect();
		await vi.waitFor(() => expect(received).toHaveLength(1));
		store.disconnect();

		unsub();

		connectMock.mockImplementation(
			async (_lastId: unknown, handlers: { onEvent: (e: RealtimeEvent) => void }) => {
				handlers.onEvent(makeEvent('test.event', '2'));
			}
		);

		store.connect();
		await vi.waitFor(() => expect(connectMock).toHaveBeenCalledTimes(2));

		expect(received).toHaveLength(1);
		store.disconnect();
	});

	it('supports wildcard * listener', async () => {
		const store = await importStore();
		const received: RealtimeEvent[] = [];
		store.subscribe('*', (e) => received.push(e));

		connectMock.mockImplementation(
			async (_lastId: unknown, handlers: { onEvent: (e: RealtimeEvent) => void }) => {
				handlers.onEvent(makeEvent('any.event'));
			}
		);

		store.connect();
		await vi.waitFor(() => expect(received).toHaveLength(1));

		expect(received[0].type).toBe('any.event');
		store.disconnect();
	});

	it('handler error does not break other handlers', async () => {
		const store = await importStore();
		const received: RealtimeEvent[] = [];
		store.subscribe('test.event', () => {
			throw new Error('handler failed');
		});
		store.subscribe('test.event', (e) => received.push(e));

		connectMock.mockImplementation(
			async (_lastId: unknown, handlers: { onEvent: (e: RealtimeEvent) => void }) => {
				handlers.onEvent(makeEvent('test.event'));
			}
		);

		store.connect();
		await vi.waitFor(() => expect(received).toHaveLength(1));
		store.disconnect();
	});
});

describe('eventStore.connectionState', () => {
	it('starts as disconnected', async () => {
		const store = await importStore();
		expect(store.connectionState).toBe('disconnected');
	});

	it('transitions to connecting on connect', async () => {
		const store = await importStore();
		connectMock.mockImplementation(() => new Promise<void>(() => {}));

		store.connect();

		await vi.waitFor(() => expect(store.connectionState).toBe('connecting'));
		store.disconnect();
	});

	it('transitions to connected on system.connected', async () => {
		const store = await importStore();

		connectMock.mockImplementation(
			async (_lastId: unknown, handlers: { onConnected: (id: string) => void }) => {
				handlers.onConnected('conn-1');
				return new Promise<void>(() => {});
			}
		);

		store.connect();
		await vi.waitFor(() => expect(store.connectionState).toBe('connected'));
		store.disconnect();
	});

	it('returns to disconnected on disconnect', async () => {
		const store = await importStore();
		connectMock.mockImplementation(() => new Promise<void>(() => {}));

		store.connect();
		await vi.waitFor(() => expect(store.connectionState).toBe('connecting'));

		store.disconnect();
		expect(store.connectionState).toBe('disconnected');
	});
});

describe('eventStore.connect', () => {
	it('does not double-connect', async () => {
		const store = await importStore();
		connectMock.mockImplementation(() => new Promise<void>(() => {}));

		store.connect();
		store.connect();

		await vi.waitFor(() => expect(connectMock).toHaveBeenCalledTimes(1));
		store.disconnect();
	});
});

describe('eventStore.disconnect', () => {
	it('aborts the active connection', async () => {
		const store = await importStore();
		let capturedSignal: AbortSignal | null = null;

		connectMock.mockImplementation(
			async (_lastId: unknown, _handlers: unknown, signal: AbortSignal) => {
				capturedSignal = signal;
				return new Promise<void>(() => {});
			}
		);

		store.connect();
		await vi.waitFor(() => expect(capturedSignal).not.toBeNull());

		store.disconnect();
		expect(capturedSignal!.aborted).toBe(true);
	});
});

describe('eventStore.clearOnLogout', () => {
	it('disconnects and clears listeners', async () => {
		const store = await importStore();
		const received: RealtimeEvent[] = [];
		store.subscribe('test.event', (e) => received.push(e));

		store.clearOnLogout();

		connectMock.mockImplementation(
			async (_lastId: unknown, handlers: { onEvent: (e: RealtimeEvent) => void }) => {
				handlers.onEvent(makeEvent('test.event'));
			}
		);

		store.connect();
		await vi.waitFor(() => expect(connectMock).toHaveBeenCalledTimes(1));

		expect(received).toHaveLength(0);
		expect(store.connectionState).not.toBe('disconnected');

		store.disconnect();
	});

	it('resets connectionState to disconnected', async () => {
		const store = await importStore();
		connectMock.mockImplementation(() => new Promise<void>(() => {}));

		store.connect();
		await vi.waitFor(() => expect(store.connectionState).toBe('connecting'));

		store.clearOnLogout();
		expect(store.connectionState).toBe('disconnected');
	});
});

it('ignores delayed frames and completion from a replaced subscription', async () => {
	vi.useFakeTimers();
	try {
		const store = await importStore();
		const old = Promise.withResolvers<void>();
		connectMock.mockReturnValueOnce(old.promise);
		store.connect();
		const superseded = connectMock.mock.calls[0][1] as StreamHandlers;
		store.disconnect();
		store.connect();
		const active = connectMock.mock.calls[1][1] as StreamHandlers;
		active.onConnected('current');
		const receive = vi.fn();
		store.subscribe('*', receive);
		superseded.onEvent(makeEvent('stale'));
		superseded.onDisconnected('network');
		old.resolve();
		await vi.advanceTimersByTimeAsync(5000);
		expect(receive).not.toHaveBeenCalled();
		expect(store.connectionState).toBe('connected');
		expect(connectMock).toHaveBeenCalledTimes(2);
		store.disconnect();
	} finally {
		vi.useRealTimers();
	}
});

it('reconnects once after a silent stream and cancels retries on disconnect', async () => {
	vi.useFakeTimers();
	try {
		const store = await importStore();
		store.connect();
		const [, handlers, signal] = connectMock.mock.calls[0];
		handlers.onConnected('quiet');
		await vi.advanceTimersByTimeAsync(65000);
		expect(signal.aborted).toBe(true);
		expect(connectMock).toHaveBeenCalledTimes(2);
		connectMock.mock.calls[1][1].onDisconnected('network');
		store.disconnect();
		await vi.advanceTimersByTimeAsync(60000);
		expect(connectMock).toHaveBeenCalledTimes(2);
	} finally {
		vi.useRealTimers();
	}
});

it('backs off across short-lived connections and stops on session revocation', async () => {
	vi.useFakeTimers();
	vi.spyOn(Math, 'random').mockReturnValue(0);
	try {
		const store = await importStore();
		store.connect();
		for (const [index, delay] of [2000, 4000, 8000, 16000, 30000, 30000].entries()) {
			const handlers = connectMock.mock.calls[index][1] as StreamHandlers;
			handlers.onConnected(String(index));
			handlers.onDisconnected('closed');
			await vi.advanceTimersByTimeAsync(delay - 1);
			expect(connectMock).toHaveBeenCalledTimes(index + 1);
			await vi.advanceTimersByTimeAsync(1);
			expect(connectMock).toHaveBeenCalledTimes(index + 2);
		}
		const active = connectMock.mock.calls.at(-1)![1] as StreamHandlers;
		active.onSessionRevoked();
		await vi.advanceTimersByTimeAsync(60000);
		expect(connectMock).toHaveBeenCalledTimes(7);
		expect(store.connectionState).toBe('disconnected');
	} finally {
		vi.useRealTimers();
	}
});
