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

export type ErrorCategory =
	'network' | 'auth' | 'rate-limit' | 'server' | 'streaming' | 'client' | 'maintenance';

export type BannerType =
	'offline' | 'server-unreachable' | 'rate-limit' | 'maintenance' | 'back-online';

export interface ErrorBannerState {
	type: BannerType;
	message: string;
	dismissible: boolean;
	retryAfterMs?: number;
}

export interface StreamingErrorInfo {
	phase: 'pre-stream' | 'mid-stream';
	message: string;
	correlationId?: string;
}

/** Base delays for read retries — actual delay adds random jitter up to 500 ms. */
export const READ_RETRY_DELAYS = [1000, 2000, 4000] as const;

/** Write operations never retry automatically. */
export const WRITE_RETRY_DELAYS: readonly number[] = [] as const;

/** @deprecated Use READ_RETRY_DELAYS instead. */
export const RETRY_DELAYS = READ_RETRY_DELAYS;

const RETRYABLE_SERVER_STATUSES = new Set([500, 502, 503]);

export function classifyHttpError(status: number): ErrorCategory {
	if (status === 401) return 'auth';
	if (status === 403) return 'client';
	if (status === 429) return 'rate-limit';
	if (status === 503) return 'maintenance';
	if (RETRYABLE_SERVER_STATUSES.has(status)) return 'server';
	if (status >= 400 && status < 500) return 'client';
	if (status >= 500) return 'server';
	return 'client';
}

export function isRetryableStatus(status: number): boolean {
	return RETRYABLE_SERVER_STATUSES.has(status);
}
