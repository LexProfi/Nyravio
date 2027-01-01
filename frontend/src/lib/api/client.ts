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

import { HttpError, NetworkError, RateLimitError, type ApiError } from './types';
import type { FileUploadResponse } from '#lib/upload/types.ts';
import { isRetryableStatus, READ_RETRY_DELAYS, WRITE_RETRY_DELAYS } from '#lib/errors/types.ts';
import { IDEMPOTENCY_HEADER } from './operation.ts';

const BASE_URL = import.meta.env.VITE_API_BASE_URL ?? '';
const CUSTOM_HEADER = 'X-Requested-With';
const CUSTOM_VALUE = 'Nyravio';
const CSRF_HEADER = 'X-CSRF-Token';
const API_TIMEOUT_MS = 30_000;
const DOWNLOAD_TIMEOUT_MS = 60_000;

let csrfToken: string | null = null;

export function setCsrfToken(token: string | null): void {
	csrfToken = token;
}

export function getCsrfToken(): string | null {
	return csrfToken;
}

let getAccessToken: () => string | null = () => null;
let onRefreshNeeded: () => Promise<boolean> = async () => false;
let onAuthFailure: () => void = () => {};
let getSessionSignal: () => AbortSignal = () => new AbortController().signal;

let refreshPromise: Promise<boolean> | null = null;
let refreshSessionSignal: AbortSignal | null = null;

export function configureAuth(config: {
	getAccessToken: () => string | null;
	onRefreshNeeded: () => Promise<boolean>;
	onAuthFailure: () => void;
	getSessionSignal: () => AbortSignal;
}): void {
	getAccessToken = config.getAccessToken;
	onRefreshNeeded = config.onRefreshNeeded;
	onAuthFailure = config.onAuthFailure;
	getSessionSignal = config.getSessionSignal;
	refreshPromise = null;
	refreshSessionSignal = null;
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

async function executeRequestCore(
	path: string,
	options: RequestInit,
	skipAuth: boolean,
	pinnedSessionSignal?: AbortSignal
): Promise<Response> {
	const url = `${BASE_URL}${path}`;
	const headers: Record<string, string> = {
		[CUSTOM_HEADER]: CUSTOM_VALUE,
		...(options.headers as Record<string, string>)
	};

	if (!skipAuth) {
		const token = getAccessToken();
		if (token) {
			headers['Authorization'] = `Bearer ${token}`;
		}
		if (csrfToken) {
			headers[CSRF_HEADER] = csrfToken;
		}
	}

	const sessionSignal = pinnedSessionSignal ?? (skipAuth ? undefined : getSessionSignal());
	const requestSignal = options.signal ?? AbortSignal.timeout(API_TIMEOUT_MS);
	const signal = sessionSignal ? AbortSignal.any([sessionSignal, requestSignal]) : requestSignal;

	let response: Response;
	try {
		response = await fetch(url, {
			...options,
			headers,
			signal
		});
	} catch (err) {
		if (err instanceof DOMException && err.name === 'TimeoutError') {
			throw new NetworkError('Request timed out');
		}
		throw new NetworkError('Network request failed');
	}

	if (response.status === 429) {
		const errorBody = await parseErrorBody(response);
		const retryAfter = parseRetryAfter(response.headers.get('Retry-After'));
		throw new RateLimitError(errorBody, retryAfter);
	}

	if (!response.ok) {
		const errorBody = await parseErrorBody(response);
		throw new HttpError(response.status, errorBody);
	}

	return response;
}

async function executeRequest<T>(
	path: string,
	options: RequestInit,
	skipAuth = false,
	pinnedSessionSignal?: AbortSignal
): Promise<T> {
	const response = await executeRequestCore(path, options, skipAuth, pinnedSessionSignal);
	if (response.status === 204 || response.status === 202) {
		return undefined as T;
	}
	return response.json();
}

export interface ResponseWithHeaders<T> {
	data: T;
	headers: Headers;
}

async function executeRequestWithHeaders<T>(
	path: string,
	options: RequestInit,
	skipAuth = false,
	pinnedSessionSignal?: AbortSignal
): Promise<ResponseWithHeaders<T>> {
	const response = await executeRequestCore(path, options, skipAuth, pinnedSessionSignal);
	if (response.status === 204 || response.status === 202) {
		return { data: undefined as T, headers: response.headers };
	}
	return { data: await response.json(), headers: response.headers };
}

function parseRetryAfter(value: string | null): number | null {
	if (!value) return null;
	const seconds = Number(value);
	if (!Number.isNaN(seconds) && seconds > 0) return Math.round(seconds * 1000);
	return null;
}

function delay(ms: number, signal?: AbortSignal): Promise<void> {
	if (signal?.aborted) return Promise.reject(new DOMException('Session changed', 'AbortError'));
	return new Promise((resolve, reject) => {
		const onAbort = () => {
			clearTimeout(timer);
			reject(new DOMException('Session changed', 'AbortError'));
		};
		const timer = setTimeout(() => {
			signal?.removeEventListener('abort', onAbort);
			resolve();
		}, ms);
		signal?.addEventListener('abort', onAbort, { once: true });
	});
}

async function executeWithRetry<T>(
	path: string,
	options: RequestInit,
	skipAuth = false
): Promise<T> {
	const method = (options.method ?? 'GET').toUpperCase();
	const isRead = method === 'GET' || method === 'HEAD';
	const delays = isRead ? READ_RETRY_DELAYS : WRITE_RETRY_DELAYS;
	const pinnedSessionSignal = skipAuth ? undefined : getSessionSignal();
	let authRetriesRemaining = skipAuth ? 0 : 1;

	for (let attempt = 0; attempt <= delays.length; attempt++) {
		try {
			return await executeRequest<T>(path, options, skipAuth, pinnedSessionSignal);
		} catch (err) {
			if (pinnedSessionSignal?.aborted) throw err;
			if (err instanceof RateLimitError) throw err;

			if (err instanceof HttpError && err.status === 401) {
				if (authRetriesRemaining > 0) {
					authRetriesRemaining--;
					const refreshed = await attemptRefresh();
					if (refreshed && !pinnedSessionSignal?.aborted) {
						attempt--;
						continue;
					}
				}
				// Only fire onAuthFailure for non-auth requests (pinnedSessionSignal
				// exists). Auth-flow requests (skipAuth=true → pinnedSessionSignal
				// undefined) handle their own failures — calling onAuthFailure here
				// would destroy a session that may have changed during the HTTP wait.
				if (pinnedSessionSignal && !pinnedSessionSignal.aborted) {
					onAuthFailure();
				}
				throw err;
			}

			if (
				isRead &&
				err instanceof HttpError &&
				isRetryableStatus(err.status) &&
				attempt < delays.length
			) {
				const jitter = Math.floor(Math.random() * 500);
				await delay(delays[attempt] + jitter, pinnedSessionSignal);
				continue;
			}
			throw err;
		}
	}
	throw new Error('Unreachable');
}

export async function attemptRefresh(): Promise<boolean> {
	if (refreshPromise && refreshSessionSignal && !refreshSessionSignal.aborted) {
		return refreshPromise;
	}
	refreshPromise = null;
	const mySessionSignal = getSessionSignal();
	refreshSessionSignal = mySessionSignal;
	const myPromise = onRefreshNeeded();
	refreshPromise = myPromise;
	try {
		return await myPromise;
	} finally {
		// Only clear if we are still the active refresh operation.
		// A session change may have started a new refresh concurrently.
		if (refreshPromise === myPromise && refreshSessionSignal === mySessionSignal) {
			refreshPromise = null;
			refreshSessionSignal = null;
		}
	}
}

async function executeWithRetryHeaders<T>(
	path: string,
	options: RequestInit,
	skipAuth = false
): Promise<ResponseWithHeaders<T>> {
	const method = (options.method ?? 'GET').toUpperCase();
	const isRead = method === 'GET' || method === 'HEAD';
	const delays = isRead ? READ_RETRY_DELAYS : WRITE_RETRY_DELAYS;
	const pinnedSessionSignal = skipAuth ? undefined : getSessionSignal();
	let authRetriesRemaining = skipAuth ? 0 : 1;

	for (let attempt = 0; attempt <= delays.length; attempt++) {
		try {
			return await executeRequestWithHeaders<T>(path, options, skipAuth, pinnedSessionSignal);
		} catch (err) {
			if (pinnedSessionSignal?.aborted) throw err;
			if (err instanceof RateLimitError) throw err;

			if (err instanceof HttpError && err.status === 401) {
				if (authRetriesRemaining > 0) {
					authRetriesRemaining--;
					const refreshed = await attemptRefresh();
					if (refreshed && !pinnedSessionSignal?.aborted) {
						attempt--;
						continue;
					}
				}
				// Only fire onAuthFailure for non-auth requests (pinnedSessionSignal
				// exists). Auth-flow requests (skipAuth=true → pinnedSessionSignal
				// undefined) handle their own failures — calling onAuthFailure here
				// would destroy a session that may have changed during the HTTP wait.
				if (pinnedSessionSignal && !pinnedSessionSignal.aborted) {
					onAuthFailure();
				}
				throw err;
			}

			if (
				isRead &&
				err instanceof HttpError &&
				isRetryableStatus(err.status) &&
				attempt < delays.length
			) {
				const jitter = Math.floor(Math.random() * 500);
				await delay(delays[attempt] + jitter, pinnedSessionSignal);
				continue;
			}
			throw err;
		}
	}
	throw new Error('Unreachable');
}

function request<T>(
	method: string,
	path: string,
	body?: unknown,
	skipAuth = false,
	extraHeaders?: Record<string, string>,
	operationId?: string
): Promise<T> {
	const headers: Record<string, string> = { ...extraHeaders };
	if (body !== undefined) {
		headers['Content-Type'] = 'application/json';
	}
	if (operationId) {
		headers[IDEMPOTENCY_HEADER] = operationId;
	}
	const options: RequestInit = { method, headers };
	if (body !== undefined) {
		options.body = JSON.stringify(body);
	}
	return executeWithRetry<T>(path, options, skipAuth);
}

export { getSessionSignal };

export function getApiBaseUrl(): string {
	return BASE_URL;
}

export function getAuthHeaders(): Record<string, string> {
	const headers: Record<string, string> = {
		'Content-Type': 'application/json',
		[CUSTOM_HEADER]: CUSTOM_VALUE
	};
	const token = getAccessToken();
	if (token) {
		headers['Authorization'] = `Bearer ${token}`;
	}
	if (csrfToken) {
		headers[CSRF_HEADER] = csrfToken;
	}
	return headers;
}

export function uploadFile(
	file: File,
	onProgress: (loaded: number, total: number) => void,
	signal: AbortSignal
): Promise<FileUploadResponse> {
	const pinnedSessionSignal = getSessionSignal();
	return doUploadFile(file, onProgress, signal, false, pinnedSessionSignal);
}

function doUploadFile(
	file: File,
	onProgress: (loaded: number, total: number) => void,
	signal: AbortSignal,
	isRetry: boolean,
	pinnedSessionSignal?: AbortSignal
): Promise<FileUploadResponse> {
	if (signal.aborted) {
		return Promise.reject(new DOMException('Upload cancelled', 'AbortError'));
	}

	const sessionSig = pinnedSessionSignal ?? getSessionSignal();
	if (sessionSig.aborted) {
		return Promise.reject(new DOMException('Session changed', 'AbortError'));
	}

	return new Promise((resolve, reject) => {
		const xhr = new XMLHttpRequest();
		const url = `${BASE_URL}/api/files`;

		const onAbort = () => xhr.abort();
		signal.addEventListener('abort', onAbort, { once: true });
		const onSessionAbort = () => xhr.abort();
		sessionSig.addEventListener('abort', onSessionAbort, { once: true });

		function cleanup() {
			signal.removeEventListener('abort', onAbort);
			sessionSig.removeEventListener('abort', onSessionAbort);
		}

		xhr.upload.onprogress = (event) => {
			if (event.lengthComputable) {
				onProgress(event.loaded, event.total);
			}
		};

		xhr.onload = () => {
			cleanup();
			if (xhr.status === 201) {
				try {
					resolve(JSON.parse(xhr.responseText) as FileUploadResponse);
				} catch {
					reject(new NetworkError('Failed to parse upload response'));
				}
			} else if (xhr.status === 401 && !isRetry) {
				attemptRefresh()
					.then((refreshed) => {
						if (refreshed && !sessionSig.aborted) {
							doUploadFile(file, onProgress, signal, true, sessionSig).then(resolve, reject);
						} else {
							if (!sessionSig.aborted) onAuthFailure();
							reject(new HttpError(401, { status: 401, message: 'Session expired' }));
						}
					})
					.catch(() => {
						if (!sessionSig.aborted) onAuthFailure();
						reject(new HttpError(401, { status: 401, message: 'Session expired' }));
					});
			} else {
				let message = xhr.statusText || `HTTP ${xhr.status}`;
				try {
					const body = JSON.parse(xhr.responseText);
					if (body.message) message = body.message;
				} catch {
					// use statusText fallback
				}
				reject(new HttpError(xhr.status, { status: xhr.status, message }));
			}
		};

		xhr.onerror = () => {
			cleanup();
			reject(new NetworkError('Upload failed'));
		};
		xhr.onabort = () => {
			cleanup();
			reject(new DOMException('Upload cancelled', 'AbortError'));
		};

		try {
			xhr.open('POST', url);
			xhr.setRequestHeader(CUSTOM_HEADER, CUSTOM_VALUE);
			if (csrfToken) {
				xhr.setRequestHeader(CSRF_HEADER, csrfToken);
			}
			const token = getAccessToken();
			if (token) {
				xhr.setRequestHeader('Authorization', `Bearer ${token}`);
			}

			const formData = new FormData();
			formData.append('file', file);
			xhr.send(formData);
		} catch (err) {
			cleanup();
			reject(err instanceof Error ? err : new Error('Upload setup failed'));
		}
	});
}

export async function downloadFile(fileId: string, filename: string): Promise<void> {
	const url = `${BASE_URL}/api/files/${encodeURIComponent(fileId)}/content`;
	const pinnedSessionSignal = getSessionSignal();

	async function doFetch(isRetry: boolean): Promise<Response> {
		if (pinnedSessionSignal.aborted) {
			throw new DOMException('Session changed', 'AbortError');
		}

		const headers: Record<string, string> = {
			[CUSTOM_HEADER]: CUSTOM_VALUE
		};
		const token = getAccessToken();
		if (token) {
			headers['Authorization'] = `Bearer ${token}`;
		}

		let response: Response;
		try {
			response = await fetch(url, {
				headers,
				signal: AbortSignal.any([pinnedSessionSignal, AbortSignal.timeout(DOWNLOAD_TIMEOUT_MS)])
			});
		} catch (err) {
			if (err instanceof DOMException && err.name === 'TimeoutError') {
				throw new NetworkError('Download timed out');
			}
			throw new NetworkError('Download failed');
		}

		if (response.status === 401 && !isRetry) {
			const refreshed = await attemptRefresh();
			if (refreshed && !pinnedSessionSignal.aborted) {
				return doFetch(true);
			}
			if (!pinnedSessionSignal.aborted) onAuthFailure();
			throw new HttpError(401, { status: 401, message: 'Session expired' });
		}

		if (!response.ok) {
			const errorBody = await parseErrorBody(response);
			throw new HttpError(response.status, errorBody);
		}

		return response;
	}

	const response = await doFetch(false);
	const blob = await response.blob();
	const objectUrl = URL.createObjectURL(blob);
	const anchor = document.createElement('a');
	anchor.href = objectUrl;
	anchor.download = filename;
	document.body.appendChild(anchor);
	anchor.click();
	document.body.removeChild(anchor);
	URL.revokeObjectURL(objectUrl);
}

export async function fetchBlobUrl(
	path: string,
	errorLabel: string,
	signal?: AbortSignal
): Promise<string> {
	const url = `${BASE_URL}${path}`;
	const pinnedSessionSignal = getSessionSignal();

	async function doFetch(isRetry: boolean): Promise<Response> {
		if (pinnedSessionSignal.aborted) {
			throw new DOMException('Session changed', 'AbortError');
		}

		const headers: Record<string, string> = {
			[CUSTOM_HEADER]: CUSTOM_VALUE
		};
		const token = getAccessToken();
		if (token) {
			headers['Authorization'] = `Bearer ${token}`;
		}

		let response: Response;
		try {
			response = await fetch(url, {
				headers,
				signal: AbortSignal.any([
					pinnedSessionSignal,
					AbortSignal.timeout(DOWNLOAD_TIMEOUT_MS),
					...(signal ? [signal] : [])
				])
			});
		} catch (err) {
			if (err instanceof DOMException && err.name === 'TimeoutError') {
				throw new NetworkError(`${errorLabel} download timed out`);
			}
			throw new NetworkError(`Failed to load ${errorLabel}`);
		}

		if (response.status === 401 && !isRetry) {
			const refreshed = await attemptRefresh();
			if (refreshed && !pinnedSessionSignal.aborted) {
				return doFetch(true);
			}
			if (!pinnedSessionSignal.aborted) onAuthFailure();
			throw new HttpError(401, { status: 401, message: 'Session expired' });
		}

		if (!response.ok) {
			const errorBody = await parseErrorBody(response);
			throw new HttpError(response.status, errorBody);
		}

		return response;
	}

	const response = await doFetch(false);
	const blob = await response.blob();
	return URL.createObjectURL(blob);
}

export async function fetchFileUrl(fileId: string): Promise<string> {
	return fetchBlobUrl(`/api/files/${encodeURIComponent(fileId)}/content`, 'file');
}

export async function fetchFileText(fileId: string): Promise<string> {
	const url = `${BASE_URL}/api/files/${encodeURIComponent(fileId)}/content`;
	const pinnedSessionSignal = getSessionSignal();

	async function doFetch(isRetry: boolean): Promise<Response> {
		if (pinnedSessionSignal.aborted) {
			throw new DOMException('Session changed', 'AbortError');
		}

		const headers: Record<string, string> = {
			[CUSTOM_HEADER]: CUSTOM_VALUE
		};
		const token = getAccessToken();
		if (token) {
			headers['Authorization'] = `Bearer ${token}`;
		}

		let response: Response;
		try {
			response = await fetch(url, {
				headers,
				signal: AbortSignal.any([pinnedSessionSignal, AbortSignal.timeout(DOWNLOAD_TIMEOUT_MS)])
			});
		} catch (err) {
			if (err instanceof DOMException && err.name === 'TimeoutError') {
				throw new NetworkError('File content download timed out');
			}
			throw new NetworkError('Failed to load file content');
		}

		if (response.status === 401 && !isRetry) {
			const refreshed = await attemptRefresh();
			if (refreshed && !pinnedSessionSignal.aborted) {
				return doFetch(true);
			}
			if (!pinnedSessionSignal.aborted) onAuthFailure();
			throw new HttpError(401, { status: 401, message: 'Session expired' });
		}

		if (!response.ok) {
			const errorBody = await parseErrorBody(response);
			throw new HttpError(response.status, errorBody);
		}

		return response;
	}

	const response = await doFetch(false);
	return response.text();
}

export async function fetchImageUrl(imageId: string, signal?: AbortSignal): Promise<string> {
	return fetchBlobUrl(`/api/images/${encodeURIComponent(imageId)}`, 'image', signal);
}

export const api = {
	get<T>(path: string, skipAuth = false, signal?: AbortSignal): Promise<T> {
		return executeWithRetry<T>(path, { method: 'GET', signal }, skipAuth);
	},
	getWithHeaders<T>(path: string, skipAuth = false): Promise<ResponseWithHeaders<T>> {
		return executeWithRetryHeaders<T>(path, { method: 'GET' }, skipAuth);
	},
	post<T>(
		path: string,
		body?: unknown,
		skipAuth = false,
		extraHeaders?: Record<string, string>,
		operationId?: string
	): Promise<T> {
		return request<T>('POST', path, body, skipAuth, extraHeaders, operationId);
	},
	put<T>(path: string, body?: unknown, operationId?: string): Promise<T> {
		return request<T>('PUT', path, body, false, undefined, operationId);
	},
	patch<T>(path: string, body?: unknown, operationId?: string): Promise<T> {
		return request<T>('PATCH', path, body, false, undefined, operationId);
	},
	delete<T>(path: string, operationId?: string): Promise<T> {
		return request<T>('DELETE', path, undefined, false, undefined, operationId);
	}
};
