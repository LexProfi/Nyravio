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

import { getApiBaseUrl, getAuthHeaders, getSessionSignal } from '#lib/api/client.ts';

export interface TranscriptionResponse {
	text: string;
	detectedLanguage: string | null;
	durationMs: number | null;
}

export async function transcribe(
	audioBlob: Blob,
	language?: string,
	signal?: AbortSignal,
	destination?: string
): Promise<TranscriptionResponse> {
	const formData = new FormData();

	const ext = mimeToExtension(audioBlob.type);
	const file = new File([audioBlob], `recording.${ext}`, {
		type: audioBlob.type
	});
	formData.append('audio', file);
	if (destination) formData.append('destination', destination);

	if (language && language !== 'auto') {
		formData.append('language', language);
	}

	const baseUrl = getApiBaseUrl();
	const authHeaders = getAuthHeaders();

	// Remove Content-Type — browser sets it with boundary for multipart
	delete authHeaders['Content-Type'];

	const response = await fetch(`${baseUrl}/api/stt/transcribe`, {
		method: 'POST',
		headers: authHeaders,
		body: formData,
		signal: signal ? AbortSignal.any([getSessionSignal(), signal]) : getSessionSignal()
	});

	if (!response.ok) {
		let message = `Transcription failed (HTTP ${response.status})`;
		try {
			const body = await response.json();
			if (body.message) {
				message = body.message;
			}
		} catch {
			// use default message
		}
		if (response.status === 503 && message.toLowerCase().includes('not enabled')) {
			throw new Error('Speech-to-text has been disabled by your administrator.');
		}
		throw new Error(message);
	}

	return (await response.json()) as TranscriptionResponse;
}

function mimeToExtension(mimeType: string): string {
	if (mimeType.includes('webm')) return 'webm';
	if (mimeType.includes('mp4')) return 'mp4';
	if (mimeType.includes('ogg')) return 'ogg';
	if (mimeType.includes('wav')) return 'wav';
	if (mimeType.includes('mpeg') || mimeType.includes('mp3')) return 'mp3';
	return 'webm';
}
