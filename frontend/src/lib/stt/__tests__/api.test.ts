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

// @vitest-environment jsdom
import { describe, it, expect, vi, afterEach, beforeEach } from 'vitest';

vi.mock('#lib/api/client.ts', () => ({
	getApiBaseUrl: vi.fn(() => ''),
	getAuthHeaders: vi.fn(() => ({
		'Content-Type': 'application/json',
		'X-Requested-With': 'Nyravio'
	})),
	getSessionSignal: vi.fn(() => new AbortController().signal)
}));

import { transcribe } from '../api.ts';

describe('stt/api', () => {
	beforeEach(() => {
		vi.restoreAllMocks();
	});

	afterEach(() => {
		vi.restoreAllMocks();
	});

	it('sends multipart request and returns transcription', async () => {
		const mockResponse = { text: 'Hello', detectedLanguage: 'en', durationMs: 2500 };
		global.fetch = vi.fn().mockResolvedValue({
			ok: true,
			json: () => Promise.resolve(mockResponse)
		});

		const blob = new Blob(['audio-data'], { type: 'audio/webm' });
		const result = await transcribe(blob);

		expect(global.fetch).toHaveBeenCalledTimes(1);
		const [url, options] = vi.mocked(global.fetch).mock.calls[0]!;
		expect(url).toBe('/api/stt/transcribe');
		expect(options!.method).toBe('POST');
		expect(options!.body).toBeInstanceOf(FormData);
		expect(result.text).toBe('Hello');
		expect(result.detectedLanguage).toBe('en');
		expect(result.durationMs).toBe(2500);
	});

	it('includes language parameter when provided', async () => {
		global.fetch = vi.fn().mockResolvedValue({
			ok: true,
			json: () => Promise.resolve({ text: 'Hi', detectedLanguage: 'ru', durationMs: null })
		});

		const blob = new Blob(['audio'], { type: 'audio/webm' });
		await transcribe(blob, 'ru');

		const formData = vi.mocked(global.fetch).mock.calls[0]![1]!.body as FormData;
		expect(formData.get('language')).toBe('ru');
	});

	it('does not include language for "auto"', async () => {
		global.fetch = vi.fn().mockResolvedValue({
			ok: true,
			json: () => Promise.resolve({ text: '', detectedLanguage: null, durationMs: null })
		});

		const blob = new Blob(['audio'], { type: 'audio/webm' });
		await transcribe(blob, 'auto');

		const formData = vi.mocked(global.fetch).mock.calls[0]![1]!.body as FormData;
		expect(formData.get('language')).toBeNull();
	});

	it('throws on HTTP error with server message', async () => {
		global.fetch = vi.fn().mockResolvedValue({
			ok: false,
			status: 400,
			json: () => Promise.resolve({ message: 'Unsupported format' })
		});

		const blob = new Blob(['audio'], { type: 'audio/webm' });
		await expect(transcribe(blob)).rejects.toThrow('Unsupported format');
	});

	it('throws generic message when no body message', async () => {
		global.fetch = vi.fn().mockResolvedValue({
			ok: false,
			status: 503,
			json: () => Promise.reject(new Error('no json'))
		});

		const blob = new Blob(['audio'], { type: 'audio/webm' });
		await expect(transcribe(blob)).rejects.toThrow('Transcription failed (HTTP 503)');
	});
});
