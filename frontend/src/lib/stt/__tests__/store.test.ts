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

import { afterEach, expect, it, vi } from 'vitest';
import { sttStore } from '../store.svelte.ts';
import { startRecording, type RecorderHandle } from '../recorder.ts';
import { transcribe } from '../api.ts';

vi.mock('../recorder.ts', () => ({
	startRecording: vi.fn(),
	isRecordingSupported: () => true,
	RecorderError: Error
}));
vi.mock('../api.ts', () => ({ transcribe: vi.fn() }));
vi.mock('#lib/session/registry.ts', () => ({ registerSessionStore: vi.fn() }));

function handle(): RecorderHandle {
	return {
		stop: vi.fn().mockResolvedValue(new Blob(['audio'])),
		cancel: vi.fn(),
		getAnalyserNode: () =>
			({
				frequencyBinCount: 2,
				getByteFrequencyData: (a: Uint8Array) => a.fill(100)
			}) as unknown as AnalyserNode,
		getState: () => 'recording'
	};
}
afterEach(() => {
	sttStore.clearOnLogout();
	vi.useRealTimers();
	vi.resetAllMocks();
});

it('releases a late microphone grant after cancellation and ignores repeated starts', async () => {
	const h = handle();
	let grant!: (h: RecorderHandle) => void;
	vi.mocked(startRecording).mockReturnValue(new Promise((r) => (grant = r)));
	const pending = sttStore.startListening(vi.fn());
	await sttStore.startListening(vi.fn());
	expect(startRecording).toHaveBeenCalledTimes(1);
	sttStore.cancel();
	grant(h);
	await pending;
	expect(h.cancel).toHaveBeenCalledOnce();
	expect(sttStore.state).toBe('idle');
});

it('does not upload a late audio blob after cancellation', async () => {
	const h = handle();
	vi.mocked(startRecording).mockResolvedValue(h);
	await sttStore.startListening(vi.fn());
	const promise = sttStore.stopAndTranscribe();
	sttStore.cancel();
	await promise;
	expect(transcribe).not.toHaveBeenCalled();
});

it('isolates late transcripts and timeouts across drafts', async () => {
	vi.useFakeTimers();
	const first = vi.fn(),
		second = vi.fn();
	vi.mocked(startRecording).mockImplementation(async () => handle());
	let finish!: (r: Awaited<ReturnType<typeof transcribe>>) => void;
	vi.mocked(transcribe).mockReturnValueOnce(new Promise((r) => (finish = r)));
	await sttStore.startListening(first);
	const pending = sttStore.stopAndTranscribe();
	await vi.advanceTimersByTimeAsync(0);
	expect(transcribe).toHaveBeenCalledOnce();
	sttStore.clearOnLogout();
	await sttStore.startListening(second);
	finish({ text: 'old', detectedLanguage: null, durationMs: null });
	await pending;
	expect(sttStore.state).toBe('listening');
	expect(first).not.toHaveBeenCalled();
	expect(second).not.toHaveBeenCalled();
	vi.mocked(transcribe).mockResolvedValue({
		text: ' new ',
		detectedLanguage: null,
		durationMs: null
	});
	await Promise.all([sttStore.stopAndTranscribe(), sttStore.stopAndTranscribe()]);
	expect(second).toHaveBeenCalledExactlyOnceWith('new');
});

it('reports a timeout and allows an immediate retry', async () => {
	vi.useFakeTimers();
	vi.mocked(startRecording).mockImplementation(async () => handle());
	vi.mocked(transcribe).mockImplementation(
		(_b, _l, signal) =>
			new Promise((_r, reject) => signal!.addEventListener('abort', () => reject(signal!.reason)))
	);
	await sttStore.startListening(vi.fn());
	const pending = sttStore.stopAndTranscribe();
	await vi.advanceTimersByTimeAsync(90000);
	await pending;
	expect(sttStore.errorMessage).toContain('timed out');
	await sttStore.startListening(vi.fn());
	expect(sttStore.state).toBe('listening');
});

it('discards an entirely silent microphone on automatic stop', async () => {
	vi.useFakeTimers();
	const h = handle();
	h.getAnalyserNode = () =>
		({
			frequencyBinCount: 2,
			getByteFrequencyData: (a: Uint8Array) => a.fill(0)
		}) as unknown as AnalyserNode;
	vi.mocked(startRecording).mockResolvedValue(h);
	await sttStore.startListening(vi.fn());
	await vi.advanceTimersByTimeAsync(3200);
	expect(h.cancel).toHaveBeenCalledOnce();
	expect(sttStore.errorMessage).toContain('No microphone signal');
	expect(transcribe).not.toHaveBeenCalled();
});
