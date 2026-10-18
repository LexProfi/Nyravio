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

import { HttpError, NetworkError, type ApiError } from './types';

const BASE_URL = import.meta.env.VITE_API_BASE_URL ?? '';
const CSRF_HEADER = 'X-Requested-With';
const CSRF_VALUE = 'Nyravio';

let getAccessToken: () => string | null = () => null;
let onRefreshNeeded: () => Promise<boolean> = async () => false;
let onAuthFailure: () => void = () => {};

let refreshPromise: Promise<boolean> | null = null;

export function configureAuth(config: {
	getAccessToken: () => string | null;
	onRefreshNeeded: () => Promise<boolean>;
	onAuthFailure: () => void;
}): void {
	getAccessToken = config.getAccessToken;
	onRefreshNeeded = config.onRefreshNeeded;
	onAuthFailure = config.onAuthFailure;
}

async function parseErrorBody(response: Response): Promise<ApiError> {
	try {
		const body = await response.json();
		return {
			status: response.status,
			message: body.message ?? response.statusText,
			correlationId: body.correlationId,
			fieldErrors: body.fieldErrors
		};
	} catch {
		return {
			status: response.status,
			message: response.statusText
		};
	}
}

async function executeRequest<T>(
	path: string,
	options: RequestInit,
	skipAuth = false,
	isRetry = false
): Promise<T> {
	const url = `${BASE_URL}${path}`;
	const headers: Record<string, string> = {
		[CSRF_HEADER]: CSRF_VALUE,
		...(options.headers as Record<string, string>)
	};

	if (!skipAuth) {
		const token = getAccessToken();
		if (token) {
			headers['Authorization'] = `Bearer ${token}`;
		}
	}

	let response: Response;
	try {
		response = await fetch(url, { ...options, headers });
	} catch {
		throw new NetworkError('Network request failed');
	}

	if (response.status === 401 && !skipAuth && !isRetry) {
		const refreshed = await attemptRefresh();
		if (refreshed) {
			return executeRequest<T>(path, options, false, true);
		}
		onAuthFailure();
		throw new HttpError(401, { status: 401, message: 'Session expired' });
	}

	if (!response.ok) {
		const errorBody = await parseErrorBody(response);
		throw new HttpError(response.status, errorBody);
	}

	if (response.status === 204) {
		return undefined as T;
	}

	return response.json();
}

async function attemptRefresh(): Promise<boolean> {
	if (refreshPromise) {
		return refreshPromise;
	}
	refreshPromise = onRefreshNeeded();
	try {
		return await refreshPromise;
	} finally {
		refreshPromise = null;
	}
}

function request<T>(method: string, path: string, body?: unknown, skipAuth = false): Promise<T> {
	const options: RequestInit = {
		method,
		headers: { 'Content-Type': 'application/json' }
	};
	if (body !== undefined) {
		options.body = JSON.stringify(body);
	}
	return executeRequest<T>(path, options, skipAuth);
}

export function getAuthHeaders(): Record<string, string> {
	const headers: Record<string, string> = {
		'Content-Type': 'application/json',
		[CSRF_HEADER]: CSRF_VALUE
	};
	const token = getAccessToken();
	if (token) {
		headers['Authorization'] = `Bearer ${token}`;
	}
	return headers;
}

export const api = {
	get<T>(path: string): Promise<T> {
		return executeRequest<T>(path, { method: 'GET' });
	},
	post<T>(path: string, body?: unknown, skipAuth = false): Promise<T> {
		return request<T>('POST', path, body, skipAuth);
	},
	put<T>(path: string, body?: unknown): Promise<T> {
		return request<T>('PUT', path, body);
	},
	patch<T>(path: string, body?: unknown): Promise<T> {
		return request<T>('PATCH', path, body);
	},
	delete<T>(path: string): Promise<T> {
		return executeRequest<T>(path, { method: 'DELETE' });
	}
};
