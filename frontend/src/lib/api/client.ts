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
import type { FileUploadResponse } from '#lib/upload/types.ts';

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

export async function attemptRefresh(): Promise<boolean> {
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

export function uploadFile(
	file: File,
	onProgress: (loaded: number, total: number) => void,
	signal: AbortSignal
): Promise<FileUploadResponse> {
	return doUploadFile(file, onProgress, signal, false);
}

function doUploadFile(
	file: File,
	onProgress: (loaded: number, total: number) => void,
	signal: AbortSignal,
	isRetry: boolean
): Promise<FileUploadResponse> {
	if (signal.aborted) {
		return Promise.reject(new DOMException('Upload cancelled', 'AbortError'));
	}

	return new Promise((resolve, reject) => {
		const xhr = new XMLHttpRequest();
		const url = `${BASE_URL}/api/files`;

		const onAbort = () => xhr.abort();
		signal.addEventListener('abort', onAbort);

		xhr.upload.onprogress = (event) => {
			if (event.lengthComputable) {
				onProgress(event.loaded, event.total);
			}
		};

		xhr.onload = () => {
			signal.removeEventListener('abort', onAbort);
			if (xhr.status === 201) {
				try {
					resolve(JSON.parse(xhr.responseText) as FileUploadResponse);
				} catch {
					reject(new NetworkError('Failed to parse upload response'));
				}
			} else if (xhr.status === 401 && !isRetry) {
				attemptRefresh()
					.then((refreshed) => {
						if (refreshed) {
							doUploadFile(file, onProgress, signal, true).then(resolve, reject);
						} else {
							onAuthFailure();
							reject(new HttpError(401, { status: 401, message: 'Session expired' }));
						}
					})
					.catch(() => {
						onAuthFailure();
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
			signal.removeEventListener('abort', onAbort);
			reject(new NetworkError('Upload failed'));
		};
		xhr.onabort = () => {
			signal.removeEventListener('abort', onAbort);
			reject(new DOMException('Upload cancelled', 'AbortError'));
		};

		xhr.open('POST', url);
		xhr.setRequestHeader(CSRF_HEADER, CSRF_VALUE);
		const token = getAccessToken();
		if (token) {
			xhr.setRequestHeader('Authorization', `Bearer ${token}`);
		}

		const formData = new FormData();
		formData.append('file', file);
		xhr.send(formData);
	});
}

export async function downloadFile(fileId: string, filename: string): Promise<void> {
	const url = `${BASE_URL}/api/files/${encodeURIComponent(fileId)}/content`;

	async function doFetch(isRetry: boolean): Promise<Response> {
		const headers: Record<string, string> = {
			[CSRF_HEADER]: CSRF_VALUE
		};
		const token = getAccessToken();
		if (token) {
			headers['Authorization'] = `Bearer ${token}`;
		}

		let response: Response;
		try {
			response = await fetch(url, { headers });
		} catch {
			throw new NetworkError('Download failed');
		}

		if (response.status === 401 && !isRetry) {
			const refreshed = await attemptRefresh();
			if (refreshed) {
				return doFetch(true);
			}
			onAuthFailure();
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

export async function fetchFileUrl(fileId: string): Promise<string> {
	const url = `${BASE_URL}/api/files/${encodeURIComponent(fileId)}/content`;

	async function doFetch(isRetry: boolean): Promise<Response> {
		const headers: Record<string, string> = {
			[CSRF_HEADER]: CSRF_VALUE
		};
		const token = getAccessToken();
		if (token) {
			headers['Authorization'] = `Bearer ${token}`;
		}

		let response: Response;
		try {
			response = await fetch(url, { headers });
		} catch {
			throw new NetworkError('Failed to load file');
		}

		if (response.status === 401 && !isRetry) {
			const refreshed = await attemptRefresh();
			if (refreshed) {
				return doFetch(true);
			}
			onAuthFailure();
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
