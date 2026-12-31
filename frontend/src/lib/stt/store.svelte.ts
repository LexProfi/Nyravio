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

export type SttState = 'requesting' | 'idle' | 'listening' | 'processing' | 'error';

const INITIAL_WAIT_MS = 8000;
let destination = '';
let captureDestination = '';
let receivedSignal = false;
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
let timeoutMs = TRANSCRIPTION_TIMEOUT_MS;
let formats: string[] | undefined;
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
}

function clearErrorResetTimer() {
	if (errorResetTimer) {
		clearTimeout(errorResetTimer);
		errorResetTimer = null;
	}
}

function noSignal() {
	cancel();
	state = 'error';
	errorMessage = 'No microphone signal. Check your input device and try again.';
	scheduleErrorReset();
}

function startSilenceDetection(analyser: AnalyserNode) {
	// Measure waveform energy rather than averaging mostly empty frequency bins.
	// A quiet, steady floor alone shouldn't open the gate.
	const samples = new Float32Array(analyser.fftSize);
	let floor = Infinity;
	let hits = 0;
	silenceTimer = setInterval(() => {
		if (state !== 'listening') return;
		analyser.getFloatTimeDomainData(samples);
		let energy = 0;
		for (const sample of samples) energy += sample * sample;
		const level = Math.sqrt(energy / samples.length);
		floor = Math.min(floor, level);
		if (level >= 0.015 || level >= Math.max(0.0015, floor * 2.5)) {
			hits++;
			if (hits >= 2) receivedSignal = true;
			silenceStart = null;
			silenceProgress = 0;
		} else if (receivedSignal) {
			silenceStart ??= Date.now();
			const elapsed = Date.now() - silenceStart;
			silenceProgress = Math.min(elapsed / SILENCE_DURATION_MS, 1);
			if (elapsed >= SILENCE_DURATION_MS) void stopAndTranscribe();
		}
		if (!receivedSignal && Date.now() - recordingStartTime >= INITIAL_WAIT_MS) noSignal();
	}, 50);
}

async function startListening(
	onTranscript: (text: string) => void,
	configMaxDuration?: number
): Promise<void> {
	if (state !== 'idle' && state !== 'error') return;
	state = 'requesting';
	receivedSignal = false;
	captureDestination = destination;
	const controller = new AbortController();
	abortController = controller;

	clearErrorResetTimer();
	onTranscriptCallback = onTranscript;
	maxDurationSeconds = configMaxDuration ?? MAX_DURATION_DEFAULT;
	errorMessage = null;

	try {
		const handle = await startRecording(
			maxDurationSeconds,
			() => {
				if (!controller.signal.aborted) void stopAndTranscribe();
			},
			controller.signal,
			formats,
			() => {
				if (controller.signal.aborted) return;
				cancel();
				state = 'error';
				errorMessage = 'Recording interrupted. Check your microphone and try again.';
				scheduleErrorReset();
			}
		);
		if (controller.signal.aborted) {
			handle.cancel();
			return;
		}
		recorderHandle = handle;
		analyserNode = recorderHandle.getAnalyserNode();
		state = 'listening';
		duration = 0;
		recordingStartTime = Date.now();

		durationTimer = setInterval(() => {
			duration = (Date.now() - recordingStartTime) / 1000;
		}, DURATION_UPDATE_INTERVAL);

		startSilenceDetection(analyserNode);
	} catch (err: unknown) {
		if (controller.signal.aborted) return;
		abortController = null;
		onTranscriptCallback = null;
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
	if (state !== 'listening' || !recorderHandle || !abortController) return;

	if (!receivedSignal) {
		noSignal();
		return;
	}
	const target = captureDestination;
	// Immediately transition to prevent concurrent calls
	state = 'processing';
	resetTimers();
	const handle = recorderHandle;
	const controller = abortController;
	const onTranscript = onTranscriptCallback;
	const timeout = setTimeout(() => {
		if (abortController !== controller) return;
		cancel();
		state = 'error';
		errorMessage = 'Transcription timed out. Try a shorter recording.';
		scheduleErrorReset();
	}, timeoutMs);
	try {
		const blob = await handle.stop();
		if (controller.signal.aborted) return;
		recorderHandle = null;
		analyserNode = null;
		if (!blob.size) throw new Error('No audio recorded. Try again.');
		const result = await transcribe(blob, undefined, controller.signal, target);
		if (controller.signal.aborted) return;
		const text = result.text?.trim();
		if (!text) throw new Error('No speech detected. Try again.');
		onTranscript?.(text);
		state = 'idle';
		duration = 0;
	} catch (err: unknown) {
		if (controller.signal.aborted) return;
		state = 'error';
		errorMessage =
			err instanceof Error && !(err instanceof TypeError)
				? err.message
				: 'Transcription failed. Check your connection and try again.';
		scheduleErrorReset();
	} finally {
		clearTimeout(timeout);
		if (abortController === controller) {
			abortController = null;
			onTranscriptCallback = null;
			recorderHandle = null;
			analyserNode = null;
		}
	}
}

function cancel(): void {
	onTranscriptCallback = null;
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
	} else if (state === 'idle' || state === 'error') {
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
		const settings = await api.get<{
			enabled: boolean;
			destination: string;
			maxDurationSeconds: number;
			allowedFormats?: string[];
			callTimeoutSeconds?: number;
		}>('/api/stt/settings');
		if (current !== revision) return;
		destination = settings.destination;
		formats = settings.allowedFormats;
		timeoutMs = Math.max(
			TRANSCRIPTION_TIMEOUT_MS,
			((settings.callTimeoutSeconds ?? 60) + 30) * 1000
		);
		limit =
			settings.enabled === true && destination && settings.maxDurationSeconds > 0
				? settings.maxDurationSeconds
				: null;
	} catch {
		if (current === revision) limit = null;
	}
}
function clearOnLogout(): void {
	revision++;
	destination = '';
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
