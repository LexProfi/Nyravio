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

export type RecorderState = 'idle' | 'recording' | 'stopping';

export interface RecorderHandle {
	stop(): Promise<Blob>;
	cancel(): void;
	getAnalyserNode(): AnalyserNode;
	getState(): RecorderState;
}

export class RecorderError extends Error {
	constructor(
		public readonly code: 'PERMISSION_DENIED' | 'NO_DEVICE' | 'NOT_SUPPORTED' | 'RECORDER_ERROR',
		message: string
	) {
		super(message);
		this.name = 'RecorderError';
	}
}

function selectMimeType(formats?: string[]): string {
	const candidates = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4', 'audio/ogg;codecs=opus'];
	for (const mime of candidates) {
		const ext = mime.split(';')[0]!.slice(6);
		if (
			(!formats || formats.some((f) => f.toLowerCase() === ext)) &&
			MediaRecorder.isTypeSupported(mime)
		) {
			return mime;
		}
	}
	return '';
}

export function isRecordingSupported(): boolean {
	return (
		typeof navigator !== 'undefined' &&
		!!navigator.mediaDevices?.getUserMedia &&
		typeof MediaRecorder !== 'undefined'
	);
}

export async function startRecording(
	maxDurationSeconds: number,
	onMaxDuration?: () => void,
	signal?: AbortSignal,
	formats?: string[],
	onInterrupted?: () => void
): Promise<RecorderHandle> {
	if (!isRecordingSupported()) {
		throw new RecorderError('NOT_SUPPORTED', 'Audio recording is not supported in this browser');
	}

	const mimeType = selectMimeType(formats);
	if (!mimeType) throw new RecorderError('NOT_SUPPORTED', 'No supported recording format');
	let stream: MediaStream;
	try {
		stream = await navigator.mediaDevices.getUserMedia({
			audio: {
				echoCancellation: true,
				noiseSuppression: true,
				sampleRate: 16000
			}
		});
	} catch (err: unknown) {
		if (err instanceof DOMException) {
			if (err.name === 'NotAllowedError' || err.name === 'PermissionDeniedError') {
				throw new RecorderError('PERMISSION_DENIED', 'Microphone access denied');
			}
			if (err.name === 'NotFoundError' || err.name === 'DevicesNotFoundError') {
				throw new RecorderError('NO_DEVICE', 'No microphone found');
			}
		}
		throw new RecorderError('RECORDER_ERROR', 'Failed to access microphone');
	}

	let audioContext: AudioContext | undefined;
	let source: MediaStreamAudioSourceNode | undefined;
	let analyser: AnalyserNode;
	let recorder: MediaRecorder;
	let cleaned = false;
	let maxDurationTimer: ReturnType<typeof setTimeout> | null = null;
	function cleanup() {
		if (cleaned) return;
		cleaned = true;
		signal?.removeEventListener('abort', cleanup);
		if (maxDurationTimer) clearTimeout(maxDurationTimer);
		for (const track of stream.getTracks()) track.stop();
		source?.disconnect();
		void audioContext?.close().catch(() => {});
	}
	try {
		signal?.throwIfAborted();
		signal?.addEventListener('abort', cleanup, { once: true });
		audioContext = new AudioContext();
		if (audioContext.state === 'suspended') await audioContext.resume();
		signal?.throwIfAborted();
		source = audioContext.createMediaStreamSource(stream);
		analyser = audioContext.createAnalyser();
		analyser.fftSize = 2048;
		analyser.smoothingTimeConstant = 0.4;
		source.connect(analyser);
		recorder = new MediaRecorder(stream, { mimeType });
	} catch (error) {
		cleanup();
		throw error;
	}
	const chunks: Blob[] = [];
	let state: RecorderState = 'recording';
	let pendingStopReject: ((reason: Error) => void) | null = null;
	let pendingStopPromise: Promise<Blob> | null = null;

	recorder.ondataavailable = (e) => {
		if (e.data.size > 0) {
			chunks.push(e.data);
		}
	};

	function interrupt() {
		if (cleaned || state === 'idle') return;
		state = 'idle';
		recorder.onstop = null;
		cleanup();
		pendingStopReject?.(new Error('Recording interrupted.'));
		onInterrupted?.();
	}
	recorder.onerror = interrupt;
	recorder.onstop = interrupt;
	for (const track of stream.getAudioTracks())
		track.addEventListener('ended', interrupt, { once: true });
	try {
		recorder.start(250);
	} catch (error) {
		cleanup();
		throw error;
	}

	if (maxDurationSeconds > 0) {
		maxDurationTimer = setTimeout(() => {
			if (state === 'recording') {
				onMaxDuration?.();
			}
		}, maxDurationSeconds * 1000);
	}

	return {
		stop(): Promise<Blob> {
			if (state === 'idle') {
				return Promise.resolve(new Blob(chunks, { type: recorder.mimeType || 'audio/webm' }));
			}
			if (state === 'stopping' && pendingStopPromise) {
				return pendingStopPromise;
			}
			state = 'stopping';
			pendingStopPromise = new Promise((resolve, reject) => {
				pendingStopReject = reject;
				recorder.onstop = () => {
					state = 'idle';
					pendingStopReject = null;
					pendingStopPromise = null;
					cleanup();
					resolve(new Blob(chunks, { type: recorder.mimeType || 'audio/webm' }));
				};
				try {
					recorder.stop();
				} catch (err) {
					state = 'idle';
					pendingStopReject = null;
					pendingStopPromise = null;
					cleanup();
					reject(err);
				}
			});
			return pendingStopPromise;
		},

		cancel() {
			if (state === 'idle') return;
			state = 'idle';
			if (pendingStopReject) {
				pendingStopReject(new Error('Recording cancelled'));
				pendingStopReject = null;
				pendingStopPromise = null;
			}
			if (recorder.state !== 'inactive') {
				recorder.onstop = null;
				try {
					recorder.stop();
				} catch {
					// already inactive
				}
			}
			cleanup();
		},

		getAnalyserNode() {
			return analyser;
		},

		getState() {
			return state;
		}
	};
}
