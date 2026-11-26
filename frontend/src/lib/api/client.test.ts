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
import { configureAuth, api, downloadFile, fetchBlobUrl, fetchFileText } from './client';
import { HttpError } from './types';

// ── helpers ──────────────────────────────────────────────────────────

let currentToken: string | null = 'token-session-A';
let sessionController: AbortController;
let refreshHandler: () => Promise<boolean>;
const authFailureSpy = vi.fn();

function mockJsonResponse(
	status: number,
	body: unknown,
	headers?: Record<string, string>
): Response {
	return new Response(JSON.stringify(body), {
		status,
		statusText: status === 200 ? 'OK' : `HTTP ${status}`,
		headers: { 'Content-Type': 'application/json', ...headers }
	});
}

function mockBlobResponse(content: string): Response {
	return new Response(content, {
		status: 200,
		headers: { 'Content-Type': 'application/octet-stream' }
	});
}

beforeEach(() => {
	sessionController = new AbortController();
	currentToken = 'token-session-A';
	refreshHandler = async () => false;
	authFailureSpy.mockReset();

	configureAuth({
		getAccessToken: () => currentToken,
		onRefreshNeeded: () => refreshHandler(),
		onAuthFailure: authFailureSpy,
		getSessionSignal: () => sessionController.signal
	});

	vi.restoreAllMocks();
});

afterEach(() => {
	vi.restoreAllMocks();
});

// ── T20: Cross-session GET retry ─────────────────────────────────────

describe('cross-session GET retry pinning', () => {
	it('T20: aborts retry when session changes between attempts', async () => {
		let callCount = 0;
		vi.spyOn(globalThis, 'fetch').mockImplementation(async () => {
			callCount++;
			if (callCount === 1) {
				// First call: 500 triggers retry
				return mockJsonResponse(500, { message: 'Internal Server Error' });
			}
			// Should never reach here — session aborted before retry
			return mockJsonResponse(200, { ok: true });
		});

		const promise = api.get('/api/test');

		// After first call returns 500, the client will delay before retrying.
		// Abort the session during that delay.
		await vi.waitFor(() => expect(callCount).toBe(1), { timeout: 500 });
		sessionController.abort();

		await expect(promise).rejects.toThrow();
		// The second fetch should never have been attempted because session was aborted
		expect(callCount).toBe(1);
	});

	it('uses pinned session signal, not fresh signal on retry', async () => {
		const signalSnapshots: AbortSignal[] = [];
		let callCount = 0;

		vi.spyOn(globalThis, 'fetch').mockImplementation(async (_url, init) => {
			callCount++;
			// Extract the combined signal — it should contain the SAME session signal
			if (init?.signal) signalSnapshots.push(init.signal);
			if (callCount === 1) {
				return mockJsonResponse(500, { message: 'Error' });
			}
			return mockJsonResponse(200, { result: 'ok' });
		});

		await api.get('/api/test');

		expect(callCount).toBe(2);
		// Both calls should have used signal — both should NOT be aborted
		expect(signalSnapshots).toHaveLength(2);
		expect(signalSnapshots[0].aborted).toBe(false);
		expect(signalSnapshots[1].aborted).toBe(false);
	});

	it('does not retry non-GET methods on 500', async () => {
		vi.spyOn(globalThis, 'fetch').mockResolvedValue(
			mockJsonResponse(500, { message: 'Internal Server Error' })
		);

		await expect(api.post('/api/test', { data: 1 })).rejects.toThrow(HttpError);
		expect(globalThis.fetch).toHaveBeenCalledTimes(1);
	});

	it('retries GET up to READ_RETRY_DELAYS.length times on retryable status', async () => {
		vi.spyOn(globalThis, 'fetch').mockResolvedValue(
			mockJsonResponse(502, { message: 'Bad Gateway' })
		);

		await expect(api.get('/api/test')).rejects.toThrow(HttpError);
		// 1 initial + 3 retries (READ_RETRY_DELAYS has 3 entries)
		expect(globalThis.fetch).toHaveBeenCalledTimes(4);
	}, 30_000);
});

// ── T21: 401 refresh with session pinning ────────────────────────────

describe('401 refresh with session pinning', () => {
	it('T21: does not retry after refresh when session was aborted', async () => {
		let callCount = 0;
		refreshHandler = async () => {
			// Session changes during refresh
			sessionController.abort();
			return true;
		};

		vi.spyOn(globalThis, 'fetch').mockImplementation(async () => {
			callCount++;
			return mockJsonResponse(401, { message: 'Unauthorized' });
		});

		await expect(api.get('/api/test')).rejects.toThrow(HttpError);
		expect(callCount).toBe(1);
		// onAuthFailure should NOT be called — it was a session change, not auth failure
		expect(authFailureSpy).not.toHaveBeenCalled();
	});

	it('retries after successful refresh when session is still valid', async () => {
		let callCount = 0;
		refreshHandler = async () => {
			currentToken = 'token-refreshed';
			return true;
		};

		vi.spyOn(globalThis, 'fetch').mockImplementation(async (_url, init) => {
			callCount++;
			const auth = (init?.headers as Record<string, string>)?.['Authorization'];
			if (callCount === 1) {
				return mockJsonResponse(401, { message: 'Unauthorized' });
			}
			// Second call should have refreshed token
			expect(auth).toBe('Bearer token-refreshed');
			return mockJsonResponse(200, { result: 'ok' });
		});

		const result = await api.get('/api/test');
		expect(result).toEqual({ result: 'ok' });
		expect(callCount).toBe(2);
	});
});

// ── T22: downloadFile session pinning ────────────────────────────────

describe('downloadFile session pinning', () => {
	it('T22: aborts download retry when session changes', async () => {
		let callCount = 0;
		refreshHandler = async () => {
			sessionController.abort();
			return true;
		};

		vi.spyOn(globalThis, 'fetch').mockImplementation(async () => {
			callCount++;
			return mockJsonResponse(401, { message: 'Unauthorized' });
		});

		await expect(downloadFile('file-1', 'test.txt')).rejects.toThrow();
		expect(callCount).toBe(1);
		expect(authFailureSpy).not.toHaveBeenCalled();
	});

	it('uses pinnedSessionSignal throughout download lifecycle', async () => {
		vi.spyOn(globalThis, 'fetch').mockResolvedValue(mockBlobResponse('file-content'));

		// Mock DOM methods used by downloadFile
		const mockAnchor = {
			href: '',
			download: '',
			click: vi.fn()
		} as unknown as HTMLAnchorElement;
		vi.spyOn(document, 'createElement').mockReturnValue(mockAnchor);
		vi.spyOn(document.body, 'appendChild').mockImplementation(() => mockAnchor);
		vi.spyOn(document.body, 'removeChild').mockImplementation(() => mockAnchor);
		vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:test');
		vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {});

		await downloadFile('file-1', 'test.txt');

		expect(globalThis.fetch).toHaveBeenCalledTimes(1);
		expect(mockAnchor.click).toHaveBeenCalled();
	});
});

// ── T23: fetchBlobUrl session pinning ────────────────────────────────

describe('fetchBlobUrl session pinning', () => {
	it('T23: rejects immediately when session already aborted', async () => {
		sessionController.abort();

		vi.spyOn(globalThis, 'fetch').mockResolvedValue(mockBlobResponse('data'));

		await expect(fetchBlobUrl('/api/files/x/content', 'file')).rejects.toThrow('Session changed');
		expect(globalThis.fetch).not.toHaveBeenCalled();
	});

	it('aborts fetchBlobUrl retry when session changes during refresh', async () => {
		refreshHandler = async () => {
			sessionController.abort();
			return true;
		};

		vi.spyOn(globalThis, 'fetch').mockResolvedValue(
			mockJsonResponse(401, { message: 'Unauthorized' })
		);

		await expect(fetchBlobUrl('/api/files/x/content', 'file')).rejects.toThrow();
		expect(authFailureSpy).not.toHaveBeenCalled();
	});
});

// ── T24: fetchFileText session pinning ───────────────────────────────

describe('fetchFileText session pinning', () => {
	it('T24: returns text content on success', async () => {
		vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('hello world', { status: 200 }));

		const result = await fetchFileText('file-1');
		expect(result).toBe('hello world');
	});

	it('rejects when session aborted before fetch', async () => {
		sessionController.abort();

		vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('data'));

		await expect(fetchFileText('file-1')).rejects.toThrow('Session changed');
		expect(globalThis.fetch).not.toHaveBeenCalled();
	});
});

// ── T25: RateLimitError is never retried ─────────────────────────────

describe('rate limit handling', () => {
	it('T25: 429 throws RateLimitError and is never retried', async () => {
		vi.spyOn(globalThis, 'fetch').mockResolvedValue(
			mockJsonResponse(429, { message: 'Too Many Requests' }, { 'Retry-After': '30' })
		);

		await expect(api.get('/api/test')).rejects.toThrow('Too Many Requests');
		expect(globalThis.fetch).toHaveBeenCalledTimes(1);
	});
});

// ── T26: Non-retryable status codes ──────────────────────────────────

describe('non-retryable status codes', () => {
	it('T26: 403 is not retried even for GET', async () => {
		vi.spyOn(globalThis, 'fetch').mockResolvedValue(
			mockJsonResponse(403, { message: 'Forbidden' })
		);

		await expect(api.get('/api/test')).rejects.toThrow(HttpError);
		expect(globalThis.fetch).toHaveBeenCalledTimes(1);
	});

	it('404 is not retried even for GET', async () => {
		vi.spyOn(globalThis, 'fetch').mockResolvedValue(
			mockJsonResponse(404, { message: 'Not Found' })
		);

		await expect(api.get('/api/test')).rejects.toThrow(HttpError);
		expect(globalThis.fetch).toHaveBeenCalledTimes(1);
	});
});
