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

import { describe, it, expect, vi, beforeEach } from 'vitest';

let fetchMock: ReturnType<typeof vi.fn>;

beforeEach(async () => {
	vi.resetModules();
	fetchMock = vi.fn();
	vi.stubGlobal('fetch', fetchMock);
});

function mockFetchJson(data: unknown): Response {
	return {
		ok: true,
		status: 200,
		statusText: 'OK',
		json: () => Promise.resolve(data),
		headers: new Headers(),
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

describe('submitFeedback', () => {
	it('sends POST request with rating', async () => {
		const feedbackResponse = {
			id: 'fb-1',
			rating: 'THUMBS_UP',
			userId: 'u1',
			createdAt: '2026-01-01T00:00:00Z',
			updatedAt: '2026-01-01T00:00:00Z'
		};
		fetchMock.mockResolvedValueOnce(mockFetchJson(feedbackResponse));

		const { submitFeedback } = await import('../feedback.ts');
		const result = await submitFeedback('thread-1', 'msg-1', 'THUMBS_UP');

		expect(result).toEqual(feedbackResponse);
		expect(fetchMock).toHaveBeenCalledOnce();
		const [url, options] = fetchMock.mock.calls[0];
		expect(url).toContain('/api/threads/thread-1/messages/msg-1/feedback');
		expect(options.method).toBe('POST');
		expect(JSON.parse(options.body)).toEqual({ rating: 'THUMBS_UP' });
	});

	it('sends rating with comment when provided', async () => {
		const feedbackResponse = {
			id: 'fb-2',
			rating: 'THUMBS_DOWN',
			comment: 'Not helpful',
			userId: 'u1',
			createdAt: '2026-01-01T00:00:00Z',
			updatedAt: '2026-01-01T00:00:00Z'
		};
		fetchMock.mockResolvedValueOnce(mockFetchJson(feedbackResponse));

		const { submitFeedback } = await import('../feedback.ts');
		const result = await submitFeedback('thread-1', 'msg-1', 'THUMBS_DOWN', 'Not helpful');

		expect(result).toEqual(feedbackResponse);
		const body = JSON.parse(fetchMock.mock.calls[0][1].body);
		expect(body).toEqual({ rating: 'THUMBS_DOWN', comment: 'Not helpful' });
	});
});
