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

function mockResponse(
	status: number,
	body?: unknown,
	ok?: boolean,
	statusText?: string,
	headers?: Record<string, string>
): Response {
	return {
		status,
		ok: ok ?? (status >= 200 && status < 300),
		statusText: statusText ?? (status === 200 ? 'OK' : status === 204 ? 'No Content' : 'Error'),
		json: vi.fn().mockResolvedValue(body ?? {}),
		headers: new Headers(headers),
		redirected: false,
		type: 'basic',
		url: '',
		body: null,
		bodyUsed: false,
		clone: vi.fn(),
		arrayBuffer: vi.fn(),
		blob: vi.fn(),
		formData: vi.fn(),
		text: vi.fn(),
		bytes: vi.fn()
	} as unknown as Response;
}

function expectHttpError(err: unknown, status: number, message?: string) {
	expect(err).toBeTypeOf('object');
	const e = err as {
		name: string;
		status: number;
		body: { message: string; correlationId?: string; fieldErrors?: Record<string, string> };
	};
	expect(e.name).toBe('HttpError');
	expect(e.status).toBe(status);
	if (message) expect(e.body.message).toBe(message);
	return e;
}

function expectNetworkError(err: unknown) {
	expect(err).toBeTypeOf('object');
	const e = err as { name: string; message: string };
	expect(e.name).toBe('NetworkError');
	return e;
}

let fetchMock: ReturnType<typeof vi.fn>;

beforeEach(() => {
	fetchMock = vi.fn();
	vi.stubGlobal('fetch', fetchMock);
});

afterEach(() => {
	vi.unstubAllGlobals();
});

describe('api.get', () => {
	it('makes a GET request and returns parsed JSON', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		const data = { id: 1, name: 'test' };
		fetchMock.mockResolvedValue(mockResponse(200, data));

		const result = await api.get('/items');

		expect(fetchMock).toHaveBeenCalledOnce();
		const [url, options] = fetchMock.mock.calls[0];
		expect(url).toBe('/items');
		expect(options.method).toBe('GET');
		expect(result).toEqual(data);
	});

	it('attaches Authorization header when token is configured', async () => {
		vi.resetModules();
		const { api, configureAuth } = await import('../client');

		configureAuth({
			getAccessToken: () => 'my-token',
			onRefreshNeeded: async () => false,
			onAuthFailure: () => {},
			getSessionSignal: () => new AbortController().signal
		});

		fetchMock.mockResolvedValue(mockResponse(200, { ok: true }));
		await api.get('/protected');

		const [, options] = fetchMock.mock.calls[0];
		expect(options.headers['Authorization']).toBe('Bearer my-token');
	});
});

describe('api.post', () => {
	it('sends JSON body with Content-Type header', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		const payload = { username: 'alice', email: 'alice@example.com' };
		fetchMock.mockResolvedValue(mockResponse(200, { created: true }));

		await api.post('/users', payload);

		const [url, options] = fetchMock.mock.calls[0];
		expect(url).toBe('/users');
		expect(options.method).toBe('POST');
		expect(options.headers['Content-Type']).toBe('application/json');
		expect(JSON.parse(options.body)).toEqual(payload);
	});

	it('omits body when no payload provided', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockResolvedValue(mockResponse(200, {}));
		await api.post('/trigger');

		const [, options] = fetchMock.mock.calls[0];
		expect(options.body).toBeUndefined();
	});
});

describe('api.post with skipAuth', () => {
	it('does not attach Authorization header when skipAuth is true', async () => {
		vi.resetModules();
		const { api, configureAuth } = await import('../client');

		configureAuth({
			getAccessToken: () => 'secret-token',
			onRefreshNeeded: async () => false,
			onAuthFailure: () => {},
			getSessionSignal: () => new AbortController().signal
		});

		fetchMock.mockResolvedValue(mockResponse(200, {}));
		await api.post('/public/login', { user: 'test' }, true);

		const [, options] = fetchMock.mock.calls[0];
		expect(options.headers['Authorization']).toBeUndefined();
	});
});

describe('204 response', () => {
	it('returns undefined for 204 No Content', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockResolvedValue(mockResponse(204));
		const result = await api.delete('/items/1');

		expect(result).toBeUndefined();
	});
});

describe('error responses', () => {
	it('throws HttpError with parsed body on non-OK response', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		const errorBody = {
			message: 'Validation failed',
			correlationId: 'abc-123',
			fieldErrors: { email: 'invalid format' }
		};
		fetchMock.mockResolvedValue(mockResponse(422, errorBody, false));

		try {
			await api.post('/users', { email: 'bad' });
			expect.unreachable('should have thrown');
		} catch (err) {
			const e = expectHttpError(err, 422, 'Validation failed');
			expect(e.body.correlationId).toBe('abc-123');
			expect(e.body.fieldErrors).toEqual({ email: 'invalid format' });
		}
	});

	it('uses statusText when response body is not valid JSON', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		const response = mockResponse(418, undefined, false, 'I am a teapot');
		(response.json as ReturnType<typeof vi.fn>).mockRejectedValue(new SyntaxError('bad json'));
		fetchMock.mockResolvedValue(response);

		try {
			await api.get('/broken');
			expect.unreachable('should have thrown');
		} catch (err) {
			expectHttpError(err, 418, 'I am a teapot');
		}
	});
});

describe('network error', () => {
	it('throws NetworkError when fetch rejects', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

		try {
			await api.get('/offline');
			expect.unreachable('should have thrown');
		} catch (err) {
			const e = expectNetworkError(err);
			expect(e.message).toBe('Network request failed');
		}
	});
});

describe('401 handling and token refresh', () => {
	it('retries the request after successful refresh', async () => {
		vi.resetModules();
		const { api, configureAuth } = await import('../client');

		const onRefreshNeeded = vi.fn().mockResolvedValue(true);
		configureAuth({
			getAccessToken: vi
				.fn()
				.mockReturnValueOnce('expired-token')
				.mockReturnValueOnce('fresh-token'),
			onRefreshNeeded,
			onAuthFailure: () => {},
			getSessionSignal: () => new AbortController().signal
		});

		const successData = { id: 42 };
		fetchMock
			.mockResolvedValueOnce(mockResponse(401, {}, false))
			.mockResolvedValueOnce(mockResponse(200, successData));

		const result = await api.get('/resource');

		expect(onRefreshNeeded).toHaveBeenCalledOnce();
		expect(fetchMock).toHaveBeenCalledTimes(2);
		const [, retryOptions] = fetchMock.mock.calls[1];
		expect(retryOptions.headers['Authorization']).toBe('Bearer fresh-token');
		expect(result).toEqual(successData);
	});

	it('calls onAuthFailure and throws HttpError when refresh fails', async () => {
		vi.resetModules();
		const { api, configureAuth } = await import('../client');

		const onAuthFailure = vi.fn();
		configureAuth({
			getAccessToken: () => 'expired-token',
			onRefreshNeeded: async () => false,
			onAuthFailure,
			getSessionSignal: () => new AbortController().signal
		});

		fetchMock.mockResolvedValue(mockResponse(401, { message: 'Session expired' }, false));

		try {
			await api.get('/secure');
			expect.unreachable('should have thrown');
		} catch (err) {
			expectHttpError(err, 401, 'Session expired');
		}

		expect(onAuthFailure).toHaveBeenCalledOnce();
	});
});

describe('concurrent 401 refresh deduplication', () => {
	it('calls onRefreshNeeded only once for concurrent 401 responses', async () => {
		vi.resetModules();
		const { api, configureAuth } = await import('../client');

		let resolveRefresh!: (value: boolean) => void;
		const refreshPromise = new Promise<boolean>((resolve) => {
			resolveRefresh = resolve;
		});
		const onRefreshNeeded = vi.fn().mockReturnValue(refreshPromise);

		let callCount = 0;
		configureAuth({
			getAccessToken: () => {
				callCount++;
				return callCount <= 2 ? 'expired' : 'fresh';
			},
			onRefreshNeeded,
			onAuthFailure: () => {},
			getSessionSignal: () => new AbortController().signal
		});

		fetchMock.mockImplementation(async () => {
			const currentCallCount = fetchMock.mock.calls.length;
			if (currentCallCount <= 2) {
				return mockResponse(401, {}, false);
			}
			return mockResponse(200, { ok: true });
		});

		const req1 = api.get('/a');
		const req2 = api.get('/b');

		await vi.waitFor(() => {
			expect(onRefreshNeeded).toHaveBeenCalled();
		});

		resolveRefresh(true);
		await Promise.all([req1, req2]);

		expect(onRefreshNeeded).toHaveBeenCalledOnce();
	});
});

describe('CSRF header', () => {
	it('includes X-Requested-With header on all requests', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockResolvedValue(mockResponse(200, { ok: true }));
		await api.get('/test');

		const [, options] = fetchMock.mock.calls[0];
		expect(options.headers['X-Requested-With']).toBe('Nyravio');
	});
});

describe('retry guard', () => {
	it('does not retry more than once on repeated 401', async () => {
		vi.resetModules();
		const { api, configureAuth } = await import('../client');

		configureAuth({
			getAccessToken: () => 'expired',
			onRefreshNeeded: async () => true,
			onAuthFailure: () => {},
			getSessionSignal: () => new AbortController().signal
		});

		fetchMock
			.mockResolvedValueOnce(mockResponse(401, {}, false))
			.mockResolvedValueOnce(
				mockResponse(401, { message: 'Still expired' }, false, 'Unauthorized')
			);

		try {
			await api.get('/resource');
			expect.unreachable('should have thrown');
		} catch (err) {
			expectHttpError(err, 401);
		}

		expect(fetchMock).toHaveBeenCalledTimes(2);
	});
});

describe('configureAuth', () => {
	it('sets callbacks that are used by subsequent requests', async () => {
		vi.resetModules();
		const { api, configureAuth } = await import('../client');

		fetchMock.mockResolvedValue(mockResponse(200, {}));

		await api.get('/no-auth');
		const [, firstOptions] = fetchMock.mock.calls[0];
		expect(firstOptions.headers['Authorization']).toBeUndefined();

		configureAuth({
			getAccessToken: () => 'configured-token',
			onRefreshNeeded: async () => false,
			onAuthFailure: () => {},
			getSessionSignal: () => new AbortController().signal
		});

		await api.get('/with-auth');
		const [, secondOptions] = fetchMock.mock.calls[1];
		expect(secondOptions.headers['Authorization']).toBe('Bearer configured-token');
	});
});

describe('429 rate-limit handling', () => {
	it('throws RateLimitError with retryAfterMs from Retry-After header', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockResolvedValue(
			mockResponse(429, { message: 'Too many requests' }, false, 'Too Many Requests', {
				'Retry-After': '30'
			})
		);

		try {
			await api.get('/limited');
			expect.unreachable('should have thrown');
		} catch (err) {
			const e = err as { name: string; status: number; retryAfterMs: number | null };
			expect(e.name).toBe('RateLimitError');
			expect(e.status).toBe(429);
			expect(e.retryAfterMs).toBe(30000);
		}
	});

	it('throws RateLimitError with null when no Retry-After header', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockResolvedValue(
			mockResponse(429, { message: 'Rate limited' }, false, 'Too Many Requests')
		);

		try {
			await api.get('/limited');
			expect.unreachable('should have thrown');
		} catch (err) {
			const e = err as { name: string; retryAfterMs: number | null };
			expect(e.name).toBe('RateLimitError');
			expect(e.retryAfterMs).toBeNull();
		}
	});

	it('does not retry on 429', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockResolvedValue(
			mockResponse(429, { message: 'Rate limited' }, false, 'Too Many Requests')
		);

		try {
			await api.post('/action', {});
			expect.unreachable('should have thrown');
		} catch {
			// expected
		}

		expect(fetchMock).toHaveBeenCalledOnce();
	});
});

describe('5xx auto-retry', () => {
	beforeEach(() => {
		vi.useFakeTimers();
	});

	afterEach(() => {
		vi.useRealTimers();
	});

	it('retries on 500 and succeeds on second attempt', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock
			.mockResolvedValueOnce(
				mockResponse(500, { message: 'Internal error' }, false, 'Internal Server Error')
			)
			.mockResolvedValueOnce(mockResponse(200, { ok: true }));

		const promise = api.get('/flaky');
		await vi.advanceTimersByTimeAsync(2000);
		const result = await promise;

		expect(result).toEqual({ ok: true });
		expect(fetchMock).toHaveBeenCalledTimes(2);
	});

	it('retries on 502 up to 3 times then throws', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockImplementation(() =>
			Promise.resolve(mockResponse(502, { message: 'Bad gateway' }, false, 'Bad Gateway'))
		);

		let caught: unknown;
		const promise = api.get('/down').catch((err: unknown) => {
			caught = err;
		});

		// READ_RETRY_DELAYS = [1000, 2000, 4000] + up to 500ms jitter each
		await vi.advanceTimersByTimeAsync(1500);
		await vi.advanceTimersByTimeAsync(2500);
		await vi.advanceTimersByTimeAsync(4500);
		await promise;

		expectHttpError(caught, 502, 'Bad gateway');
		// 1 initial + 3 retries
		expect(fetchMock).toHaveBeenCalledTimes(4);
	});

	it('retries on 503 (now retryable)', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock
			.mockResolvedValueOnce(
				mockResponse(503, { message: 'Unavailable' }, false, 'Service Unavailable')
			)
			.mockResolvedValueOnce(mockResponse(200, { recovered: true }));

		const promise = api.get('/maintenance');
		await vi.advanceTimersByTimeAsync(1500);
		const result = await promise;

		expect(result).toEqual({ recovered: true });
		expect(fetchMock).toHaveBeenCalledTimes(2);
	});

	it('does not retry POST on 500', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockResolvedValue(
			mockResponse(500, { message: 'Internal error' }, false, 'Internal Server Error')
		);

		try {
			await api.post('/create', { data: 'test' });
			expect.unreachable('should have thrown');
		} catch (err) {
			expectHttpError(err, 500, 'Internal error');
		}

		expect(fetchMock).toHaveBeenCalledOnce();
	});

	it('does not retry on 400 client errors', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockResolvedValue(
			mockResponse(400, { message: 'Bad request' }, false, 'Bad Request')
		);

		try {
			await api.post('/bad', {});
			expect.unreachable('should have thrown');
		} catch (err) {
			expectHttpError(err, 400, 'Bad request');
		}

		expect(fetchMock).toHaveBeenCalledOnce();
	});

	it('does not retry on 404', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockResolvedValue(mockResponse(404, { message: 'Not found' }, false, 'Not Found'));

		try {
			await api.get('/missing');
			expect.unreachable('should have thrown');
		} catch (err) {
			expectHttpError(err, 404, 'Not found');
		}

		expect(fetchMock).toHaveBeenCalledOnce();
	});

	it('does not retry NetworkError', async () => {
		vi.resetModules();
		const { api } = await import('../client');

		fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

		try {
			await api.get('/offline');
			expect.unreachable('should have thrown');
		} catch (err) {
			expectNetworkError(err);
		}

		expect(fetchMock).toHaveBeenCalledOnce();
	});
});
