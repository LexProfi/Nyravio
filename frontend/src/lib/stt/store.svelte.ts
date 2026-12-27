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

import {
	startRecording,
	isRecordingSupported,
	RecorderError,
	type RecorderHandle
} from './recorder.ts';
import { api } from '#lib/api/client.ts';
import { transcribe } from './api.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

export type SttState = 'idle' | 'listening' | 'processing' | 'error';

const SILENCE_THRESHOLD = 10;
const SILENCE_DURATION_MS = 3000;
const DURATION_UPDATE_INTERVAL = 1000;
const MAX_DURATION_DEFAULT = 300;
const TRANSCRIPTION_TIMEOUT_MS = 90_000;

let state: SttState = $state('idle');
let duration: number = $state(0);
let errorMessage: string | null = $state(null);
let analyserNode: AnalyserNode | null = $state(null);
let silenceProgress: number = $state(0);

let recorderHandle: RecorderHandle | null = null;
let durationTimer: ReturnType<typeof setInterval> | null = null;
let silenceTimer: ReturnType<typeof setInterval> | null = null;
let silenceStart: number | null = null;
let abortController: AbortController | null = null;
let onTranscriptCallback: ((text: string) => void) | null = null;
let maxDurationSeconds = MAX_DURATION_DEFAULT;
let errorResetTimer: ReturnType<typeof setTimeout> | null = null;
let recordingStartTime: number = 0;

const _isSupported = typeof navigator !== 'undefined' ? isRecordingSupported() : false;

function resetTimers() {
	if (durationTimer) {
		clearInterval(durationTimer);
		durationTimer = null;
	}
	if (silenceTimer) {
		clearInterval(silenceTimer);
		silenceTimer = null;
	}
	silenceStart = null;
	silenceProgress = 0;
	silenceData = null;
}

function clearErrorResetTimer() {
	if (errorResetTimer) {
		clearTimeout(errorResetTimer);
		errorResetTimer = null;
	}
}

let silenceData: Uint8Array<ArrayBuffer> | null = null;

function isSilent(analyser: AnalyserNode): boolean {
	if (!silenceData || silenceData.length !== analyser.frequencyBinCount) {
		silenceData = new Uint8Array(analyser.frequencyBinCount);
	}
	analyser.getByteFrequencyData(silenceData);
	let sum = 0;
	for (let i = 0; i < silenceData.length; i++) {
		sum += silenceData[i];
	}
	const avg = sum / silenceData.length;
	return avg < SILENCE_THRESHOLD;
}

function startSilenceDetection(analyser: AnalyserNode) {
	silenceTimer = setInterval(() => {
		if (state !== 'listening') return;

		if (isSilent(analyser)) {
			if (silenceStart === null) {
				silenceStart = Date.now();
			}
			const elapsed = Date.now() - silenceStart;
			silenceProgress = Math.min(elapsed / SILENCE_DURATION_MS, 1);

			if (elapsed >= SILENCE_DURATION_MS) {
				void stopAndTranscribe();
			}
		} else {
			silenceStart = null;
			silenceProgress = 0;
		}
	}, 100);
}

async function startListening(
	onTranscript: (text: string) => void,
	configMaxDuration?: number
): Promise<void> {
	if (state === 'listening' || state === 'processing') return;

	clearErrorResetTimer();
	onTranscriptCallback = onTranscript;
	maxDurationSeconds = configMaxDuration ?? MAX_DURATION_DEFAULT;
	errorMessage = null;

	try {
		recorderHandle = await startRecording(maxDurationSeconds, () => {
			void stopAndTranscribe();
		});
		analyserNode = recorderHandle.getAnalyserNode();
		state = 'listening';
		duration = 0;
		recordingStartTime = Date.now();

		durationTimer = setInterval(() => {
			duration = (Date.now() - recordingStartTime) / 1000;
		}, DURATION_UPDATE_INTERVAL);

		startSilenceDetection(analyserNode);
	} catch (err: unknown) {
		state = 'error';
		if (err instanceof RecorderError) {
			switch (err.code) {
				case 'PERMISSION_DENIED':
					errorMessage =
						'Microphone access denied. Please allow microphone access in your browser settings.';
					break;
				case 'NO_DEVICE':
					errorMessage = 'No microphone found. Please connect a microphone and try again.';
					break;
				case 'NOT_SUPPORTED':
					errorMessage = 'Audio recording is not supported in this browser.';
					break;
				default:
					errorMessage = 'Failed to start recording.';
			}
		} else {
			errorMessage = 'Failed to start recording.';
		}
		scheduleErrorReset();
	}
}

async function stopAndTranscribe(): Promise<void> {
	if (state !== 'listening' || !recorderHandle) return;

	// Immediately transition to prevent concurrent calls
	state = 'processing';
	resetTimers();
	const handle = recorderHandle;
	recorderHandle = null;

	let blob: Blob;
	try {
		blob = await handle.stop();
	} catch {
		state = 'error';
		errorMessage = 'Failed to stop recording.';
		analyserNode = null;
		scheduleErrorReset();
		return;
	}

	analyserNode = null;
	abortController = new AbortController();
	const timeoutId = setTimeout(() => abortController?.abort(), TRANSCRIPTION_TIMEOUT_MS);

	try {
		const result = await transcribe(blob, undefined, abortController.signal);
		clearTimeout(timeoutId);
		abortController = null;

		if (result.text && result.text.trim()) {
			onTranscriptCallback?.(result.text.trim());
		} else {
			errorMessage = 'No speech detected. Try again.';
			state = 'error';
			scheduleErrorReset();
			return;
		}

		state = 'idle';
		duration = 0;
	} catch (err: unknown) {
		clearTimeout(timeoutId);
		abortController = null;
		if (err instanceof DOMException && err.name === 'AbortError') {
			state = 'idle';
			duration = 0;
			return;
		}
		state = 'error';
		errorMessage = err instanceof Error ? err.message : 'Transcription failed.';
		scheduleErrorReset();
	}
}

function cancel(): void {
	clearErrorResetTimer();
	resetTimers();

	if (abortController) {
		abortController.abort();
		abortController = null;
	}

	if (recorderHandle) {
		recorderHandle.cancel();
		recorderHandle = null;
	}

	analyserNode = null;
	state = 'idle';
	duration = 0;
	errorMessage = null;
	silenceProgress = 0;
}

function toggle(onTranscript: (text: string) => void, configMaxDuration?: number): void {
	if (state === 'listening') {
		void stopAndTranscribe();
	} else if (state === 'idle') {
		void startListening(onTranscript, configMaxDuration);
	}
}

function scheduleErrorReset() {
	clearErrorResetTimer();
	errorResetTimer = setTimeout(() => {
		errorResetTimer = null;
		if (state === 'error') {
			state = 'idle';
			errorMessage = null;
			duration = 0;
		}
	}, 4000);
}

let limit = $state<number | null>(null);
let revision = 0;
async function refresh() {
	const current = ++revision;
	try {
		const settings = await api.get<{ enabled: boolean; maxDurationSeconds: number }>(
			'/api/stt/settings'
		);
		if (current === revision)
			limit =
				settings.enabled === true && settings.maxDurationSeconds > 0
					? settings.maxDurationSeconds
					: null;
	} catch {
		if (current === revision) limit = null;
	}
}
function clearOnLogout(): void {
	revision++;
	limit = null;
	cancel();
	onTranscriptCallback = null;
}

registerSessionStore(clearOnLogout);

export const sttStore = {
	get state() {
		return state;
	},
	get duration() {
		return duration;
	},
	get errorMessage() {
		return errorMessage;
	},
	get analyserNode() {
		return analyserNode;
	},
	get silenceProgress() {
		return silenceProgress;
	},
	refresh,
	get recordingLimit() {
		return limit;
	},
	get isSupported() {
		return _isSupported;
	},
	startListening,
	stopAndTranscribe,
	cancel,
	toggle,
	clearOnLogout
};
