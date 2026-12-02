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
import { decodeJwtPayload, extractSessionId } from '../jwt';

function makeJwt(payload: Record<string, unknown>): string {
	const header = btoa(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
	const body = btoa(JSON.stringify(payload));
	return `${header}.${body}.signature`;
}

describe('decodeJwtPayload', () => {
	it('decodes a valid JWT payload', () => {
		const token = makeJwt({ sub: 'user-1', sid: 'session-abc', exp: 9999999999 });
		const payload = decodeJwtPayload(token);
		expect(payload).toEqual({ sub: 'user-1', sid: 'session-abc', exp: 9999999999 });
	});

	it('returns null for malformed token (no dots)', () => {
		expect(decodeJwtPayload('not-a-jwt')).toBeNull();
	});

	it('returns null for token with wrong number of parts', () => {
		expect(decodeJwtPayload('a.b')).toBeNull();
		expect(decodeJwtPayload('a.b.c.d')).toBeNull();
	});

	it('returns null for invalid base64 in payload', () => {
		expect(decodeJwtPayload('header.!!!invalid!!!.signature')).toBeNull();
	});

	it('returns null for non-JSON payload', () => {
		const header = btoa(JSON.stringify({ alg: 'HS256' }));
		const body = btoa('not json');
		expect(decodeJwtPayload(`${header}.${body}.sig`)).toBeNull();
	});

	it('handles URL-safe base64 characters', () => {
		// Create a payload that would produce - and _ in base64url encoding
		const payload = { data: '>>>???<<<' };
		const json = JSON.stringify(payload);
		// Standard base64 → replace + with - and / with _ to simulate base64url
		const urlSafe = btoa(json).replace(/\+/g, '-').replace(/\//g, '_');
		const header = btoa(JSON.stringify({ alg: 'HS256' }));
		const result = decodeJwtPayload(`${header}.${urlSafe}.sig`);
		expect(result).toEqual(payload);
	});

	it('preserves all payload fields', () => {
		const token = makeJwt({
			sub: 'user-1',
			sid: 'session-abc',
			exp: 1234567890,
			role: 'admin',
			tenantId: 'tenant-1'
		});
		const payload = decodeJwtPayload(token);
		expect(payload?.sub).toBe('user-1');
		expect(payload?.sid).toBe('session-abc');
		expect(payload?.role).toBe('admin');
	});
});

describe('extractSessionId', () => {
	it('extracts sid from a valid JWT', () => {
		const token = makeJwt({ sub: 'user-1', sid: 'my-session-id' });
		expect(extractSessionId(token)).toBe('my-session-id');
	});

	it('returns null when sid is missing', () => {
		const token = makeJwt({ sub: 'user-1' });
		expect(extractSessionId(token)).toBeNull();
	});

	it('returns null for malformed token', () => {
		expect(extractSessionId('invalid')).toBeNull();
	});

	it('returns null for empty string', () => {
		expect(extractSessionId('')).toBeNull();
	});
});
