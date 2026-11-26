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

export interface ApiError {
	status: number;
	message: string;
	correlationId?: string;
	fieldErrors?: Record<string, string>;
}

export interface LoginResponse {
	accessToken: string;
	refreshToken: string;
	expiresIn: number;
	userId: string;
	displayName: string;
	role: string;
	avatarUrl?: string | null;
	trustedDeviceToken?: string;
	csrfToken?: string;
}

export interface MfaChallengeResponse {
	mfaRequired: true;
	mfaPendingToken: string;
	pendingTokenExpiresIn: number;
}

export type LoginResult = LoginResponse | MfaChallengeResponse;

export function isMfaChallenge(result: LoginResult): result is MfaChallengeResponse {
	return 'mfaRequired' in result && result.mfaRequired === true;
}

export class NetworkError extends Error {
	constructor(message: string) {
		super(message);
		this.name = 'NetworkError';
	}
}

export class HttpError extends Error {
	readonly status: number;
	readonly body: ApiError;

	constructor(status: number, body: ApiError) {
		super(body.message);
		this.name = 'HttpError';
		this.status = status;
		this.body = body;
	}
}

export class RateLimitError extends HttpError {
	readonly retryAfterMs: number | null;

	constructor(body: ApiError, retryAfterMs: number | null) {
		super(429, body);
		this.name = 'RateLimitError';
		this.retryAfterMs = retryAfterMs;
	}
}

export interface MfaEnrollResponse {
	secret: string;
	otpAuthUri: string;
}

export interface MfaLoginRequest {
	mfaPendingToken: string;
	totpCode?: string;
	recoveryCode?: string;
	trustDevice?: boolean;
}

export interface MfaRecoveryCodesResponse {
	recoveryCodes: string[];
}

export interface TrustedDevice {
	id: string;
	deviceName: string;
	userAgent: string;
	ipAddress: string;
	createdAt: string;
	lastUsedAt: string;
	expiresAt: string;
}

export interface PageResponse<T> {
	content: T[];
	totalElements: number;
	totalPages: number;
	number: number;
	size: number;
}
