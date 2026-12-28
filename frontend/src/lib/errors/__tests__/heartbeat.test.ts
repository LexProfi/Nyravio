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

let fetchMock: ReturnType<typeof vi.fn>;
let onlineProp: boolean;
let windowListeners: Record<string, (() => void)[]>;

beforeEach(() => {
	vi.resetModules();
	vi.useFakeTimers();

	fetchMock = vi.fn();
	vi.stubGlobal('fetch', fetchMock);

	onlineProp = true;
	windowListeners = {};

	vi.stubGlobal('window', {
		addEventListener: (event: string, handler: () => void) => {
			windowListeners[event] = windowListeners[event] ?? [];
			windowListeners[event].push(handler);
		},
		removeEventListener: (event: string, handler: () => void) => {
			if (windowListeners[event]) {
				windowListeners[event] = windowListeners[event].filter((h) => h !== handler);
			}
		}
	});

	vi.stubGlobal('navigator', {
		get onLine() {
			return onlineProp;
		}
	});

	vi.stubGlobal(
		'AbortController',
		class {
			signal = {};
			abort = vi.fn();
		}
	);
});

afterEach(() => {
	vi.useRealTimers();
	vi.unstubAllGlobals();
});

function mockHealthResponse(ok: boolean, status = ok ? 200 : 0): void {
	if (ok) {
		fetchMock.mockResolvedValue({ ok: true, status });
	} else {
		fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
	}
}

describe('heartbeat service', () => {
	it('starts polling at 30s intervals', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');
		mockHealthResponse(true);

		heartbeatService.start();

		expect(fetchMock).not.toHaveBeenCalled();
		await vi.advanceTimersByTimeAsync(30000);
		expect(fetchMock).toHaveBeenCalledOnce();

		await vi.advanceTimersByTimeAsync(30000);
		expect(fetchMock).toHaveBeenCalledTimes(2);

		heartbeatService.stop();
	});

	it('does not start twice', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');
		mockHealthResponse(true);

		heartbeatService.start();
		heartbeatService.start();

		await vi.advanceTimersByTimeAsync(30000);
		expect(fetchMock).toHaveBeenCalledOnce();

		heartbeatService.stop();
	});

	it('stops polling on stop()', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');
		mockHealthResponse(true);

		heartbeatService.start();
		heartbeatService.stop();

		await vi.advanceTimersByTimeAsync(60000);
		expect(fetchMock).not.toHaveBeenCalled();
	});

	it('sets offline after 3 consecutive failures', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');
		const { errorStore } = await import('../store.svelte.ts');
		errorStore.clearOnLogout();

		fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

		heartbeatService.start();

		await vi.advanceTimersByTimeAsync(30000);
		expect(errorStore.isOffline).toBe(false);

		await vi.advanceTimersByTimeAsync(5000);
		expect(errorStore.isOffline).toBe(false);

		await vi.advanceTimersByTimeAsync(5000);
		expect(errorStore.isOffline).toBe(true);
		expect(errorStore.isServerUnreachable).toBe(true);

		heartbeatService.stop();
	});

	it('clears offline when health check succeeds after failure', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');
		const { errorStore } = await import('../store.svelte.ts');
		errorStore.clearOnLogout();

		fetchMock
			.mockRejectedValueOnce(new TypeError('fail'))
			.mockRejectedValueOnce(new TypeError('fail'))
			.mockRejectedValueOnce(new TypeError('fail'))
			.mockResolvedValueOnce({ ok: true, status: 200 });

		heartbeatService.start();

		await vi.advanceTimersByTimeAsync(30000);
		await vi.advanceTimersByTimeAsync(5000);
		await vi.advanceTimersByTimeAsync(5000);
		expect(errorStore.isOffline).toBe(true);

		await vi.advanceTimersByTimeAsync(5000);
		expect(errorStore.isOffline).toBe(false);

		heartbeatService.stop();
	});

	it('treats 404 as reachable', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');
		const { errorStore } = await import('../store.svelte.ts');
		errorStore.clearOnLogout();

		fetchMock.mockResolvedValue({ ok: false, status: 404 });

		heartbeatService.start();
		await vi.advanceTimersByTimeAsync(30000);
		await vi.advanceTimersByTimeAsync(30000);
		await vi.advanceTimersByTimeAsync(30000);

		expect(errorStore.isOffline).toBe(false);

		heartbeatService.stop();
	});

	it('triggers immediate check on browser online event', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');
		mockHealthResponse(true);

		heartbeatService.start();

		const onlineHandlers = windowListeners['online'] ?? [];
		expect(onlineHandlers.length).toBe(1);

		onlineHandlers[0]();
		expect(fetchMock).toHaveBeenCalledOnce();

		heartbeatService.stop();
	});

	it('sets offline immediately on browser offline event', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');
		const { errorStore } = await import('../store.svelte.ts');
		errorStore.clearOnLogout();

		heartbeatService.start();

		const offlineHandlers = windowListeners['offline'] ?? [];
		expect(offlineHandlers.length).toBe(1);

		offlineHandlers[0]();
		expect(errorStore.isOffline).toBe(true);
		expect(errorStore.isServerUnreachable).toBe(false);

		heartbeatService.stop();
	});

	it('removes event listeners on stop', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');

		heartbeatService.start();
		expect((windowListeners['online'] ?? []).length).toBe(1);
		expect((windowListeners['offline'] ?? []).length).toBe(1);

		heartbeatService.stop();
		expect((windowListeners['online'] ?? []).length).toBe(0);
		expect((windowListeners['offline'] ?? []).length).toBe(0);
	});

	it('uses navigator.onLine false to skip fetch', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');
		const { errorStore } = await import('../store.svelte.ts');
		errorStore.clearOnLogout();

		onlineProp = false;

		heartbeatService.start();
		await vi.advanceTimersByTimeAsync(30000);

		expect(fetchMock).not.toHaveBeenCalled();
		expect(errorStore.isOffline).toBe(true);

		heartbeatService.stop();
	});

	it('backs off interval on sustained failure', async () => {
		const { heartbeatService } = await import('../heartbeat.svelte.ts');
		fetchMock.mockRejectedValue(new TypeError('fail'));

		heartbeatService.start();

		await vi.advanceTimersByTimeAsync(30000);
		await vi.advanceTimersByTimeAsync(5000);
		await vi.advanceTimersByTimeAsync(5000);

		expect(fetchMock).toHaveBeenCalledTimes(3);

		await vi.advanceTimersByTimeAsync(5000);
		expect(fetchMock).toHaveBeenCalledTimes(4);

		await vi.advanceTimersByTimeAsync(10000);
		expect(fetchMock).toHaveBeenCalledTimes(5);

		heartbeatService.stop();
	});
});

describe('connection recovery', () => {
	it('keeps the banner until the server answers and distinguishes a server outage', async () => {
		const { heartbeatService: service } = await import('../heartbeat.svelte.ts');
		const { errorStore } = await import('../store.svelte.ts');
		service.start();
		for (const healthy of [false, true]) {
			windowListeners.offline[0]();
			expect(errorStore.isOffline).toBe(true);
			mockHealthResponse(healthy);
			windowListeners.online[0]();
			expect(errorStore.isOffline).toBe(true);
			await vi.advanceTimersByTimeAsync(0);
			expect(errorStore.isServerUnreachable).toBe(!healthy);
			if (!healthy) {
				mockHealthResponse(true);
				await vi.advanceTimersByTimeAsync(5000);
			}
			expect(errorStore.isOffline).toBe(false);
		}
		service.stop();
	});
	it('ignores health checks superseded by disconnect or logout', async () => {
		const { heartbeatService: service } = await import('../heartbeat.svelte.ts');
		const { errorStore } = await import('../store.svelte.ts');
		service.start();
		for (const logout of [false, true]) {
			const stale = Promise.withResolvers<Response>();
			fetchMock.mockReturnValueOnce(stale.promise);
			windowListeners.online[0]();
			if (logout) {
				service.stop();
				errorStore.clearOnLogout();
				service.start();
			}
			windowListeners.offline[0]();
			stale.resolve(new Response());
			await vi.advanceTimersByTimeAsync(0);
			expect(errorStore.isOffline).toBe(true);
			mockHealthResponse(true);
			windowListeners.online[0]();
			await vi.advanceTimersByTimeAsync(0);
			expect(errorStore.isOffline).toBe(false);
		}
		expect(fetchMock).toHaveBeenCalledTimes(4);
		service.stop();
	});
});
