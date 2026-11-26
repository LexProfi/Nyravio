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

import { describe, it, expect } from 'vitest';
import {
	classifyHttpError,
	isRetryableStatus,
	READ_RETRY_DELAYS,
	WRITE_RETRY_DELAYS
} from '../types.ts';

describe('classifyHttpError', () => {
	it('classifies 401 as auth', () => {
		expect(classifyHttpError(401)).toBe('auth');
	});

	it('classifies 403 as client', () => {
		expect(classifyHttpError(403)).toBe('client');
	});

	it('classifies 429 as rate-limit', () => {
		expect(classifyHttpError(429)).toBe('rate-limit');
	});

	it('classifies 503 as maintenance', () => {
		expect(classifyHttpError(503)).toBe('maintenance');
	});

	it('classifies 500 as server', () => {
		expect(classifyHttpError(500)).toBe('server');
	});

	it('classifies 502 as server', () => {
		expect(classifyHttpError(502)).toBe('server');
	});

	it('classifies 400 as client', () => {
		expect(classifyHttpError(400)).toBe('client');
	});

	it('classifies 422 as client', () => {
		expect(classifyHttpError(422)).toBe('client');
	});

	it('classifies 404 as client', () => {
		expect(classifyHttpError(404)).toBe('client');
	});

	it('classifies 504 as server', () => {
		expect(classifyHttpError(504)).toBe('server');
	});

	it('classifies 409 as client', () => {
		expect(classifyHttpError(409)).toBe('client');
	});
});

describe('isRetryableStatus', () => {
	it('returns true for 500', () => {
		expect(isRetryableStatus(500)).toBe(true);
	});

	it('returns true for 502', () => {
		expect(isRetryableStatus(502)).toBe(true);
	});

	it('returns true for 503 (maintenance, retryable)', () => {
		expect(isRetryableStatus(503)).toBe(true);
	});

	it('returns false for 504', () => {
		expect(isRetryableStatus(504)).toBe(false);
	});

	it('returns false for 400', () => {
		expect(isRetryableStatus(400)).toBe(false);
	});

	it('returns false for 429', () => {
		expect(isRetryableStatus(429)).toBe(false);
	});
});

describe('retry delay configuration', () => {
	it('READ_RETRY_DELAYS has three entries: 1s, 2s, 4s', () => {
		expect(READ_RETRY_DELAYS).toEqual([1000, 2000, 4000]);
	});

	it('WRITE_RETRY_DELAYS is empty (writes never retry)', () => {
		expect(WRITE_RETRY_DELAYS).toEqual([]);
	});
});
