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

/**
 * Minimal JWT payload decoder. NOT a verifier — only reads claims
 * from tokens received over trusted channels (server responses).
 * The backend signs JWTs with HMAC; the client does not verify
 * signatures — it uses the payload solely for session identity.
 */

export interface JwtPayload {
	sub?: string;
	sid?: string;
	exp?: number;
	[key: string]: unknown;
}

export function decodeJwtPayload(token: string): JwtPayload | null {
	try {
		const parts = token.split('.');
		if (parts.length !== 3) return null;
		const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
		const json = atob(base64);
		return JSON.parse(json) as JwtPayload;
	} catch {
		return null;
	}
}

export function extractSessionId(accessToken: string): string | null {
	const payload = decodeJwtPayload(accessToken);
	return payload?.sid ?? null;
}
