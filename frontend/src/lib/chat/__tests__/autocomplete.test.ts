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

import { describe, it, expect, vi, beforeEach, afterEach, type Mock } from 'vitest';

let mockCheckEnabled: Mock;
let mockRequestAutocomplete: Mock;

vi.mock('../autocomplete-api.ts', () => ({
	checkAutocompleteEnabled: (...args: unknown[]) => mockCheckEnabled(...args),
	requestAutocomplete: (...args: unknown[]) => mockRequestAutocomplete(...args)
}));

let autocompleteStore: typeof import('../autocomplete.svelte.ts').autocompleteStore;

describe('autocompleteStore', () => {
	beforeEach(async () => {
		vi.useFakeTimers();
		mockCheckEnabled = vi.fn().mockResolvedValue(true);
		mockRequestAutocomplete = vi.fn().mockResolvedValue('completion text');

		vi.resetModules();
		const mod = await import('../autocomplete.svelte.ts');
		autocompleteStore = mod.autocompleteStore;
	});

	afterEach(() => {
		vi.useRealTimers();
	});

	it('starts with null enabled state', () => {
		expect(autocompleteStore.enabled).toBeNull();
	});

	it('checkEnabled caches result', async () => {
		await autocompleteStore.checkEnabled();
		expect(autocompleteStore.enabled).toBe(true);
		expect(mockCheckEnabled).toHaveBeenCalledTimes(1);

		await autocompleteStore.checkEnabled();
		expect(mockCheckEnabled).toHaveBeenCalledTimes(1);
	});

	it('checkEnabled handles failure as false', async () => {
		mockCheckEnabled.mockRejectedValueOnce(new Error('network'));
		await autocompleteStore.checkEnabled();
		expect(autocompleteStore.enabled).toBe(false);
	});

	it('requestCompletion debounces', async () => {
		await autocompleteStore.checkEnabled();

		autocompleteStore.requestCompletion('hello world');
		expect(mockRequestAutocomplete).not.toHaveBeenCalled();

		await vi.advanceTimersByTimeAsync(600);
		expect(mockRequestAutocomplete).toHaveBeenCalledTimes(1);
	});

	it('requestCompletion skips short input', async () => {
		await autocompleteStore.checkEnabled();

		autocompleteStore.requestCompletion('hi');
		await vi.advanceTimersByTimeAsync(600);

		expect(mockRequestAutocomplete).not.toHaveBeenCalled();
	});

	it('requestCompletion aborts previous in-flight', async () => {
		await autocompleteStore.checkEnabled();

		const abortedSignals: AbortSignal[] = [];
		mockRequestAutocomplete.mockImplementation((_input: string, signal?: AbortSignal) => {
			if (signal) abortedSignals.push(signal);
			return new Promise((resolve) => setTimeout(() => resolve('result'), 1000));
		});

		autocompleteStore.requestCompletion('first input text');
		await vi.advanceTimersByTimeAsync(600);
		expect(mockRequestAutocomplete).toHaveBeenCalledTimes(1);

		autocompleteStore.requestCompletion('second input text');
		await vi.advanceTimersByTimeAsync(600);

		expect(abortedSignals[0].aborted).toBe(true);
		expect(mockRequestAutocomplete).toHaveBeenCalledTimes(2);
	});

	it('acceptCompletion returns and clears', async () => {
		await autocompleteStore.checkEnabled();

		mockRequestAutocomplete.mockResolvedValueOnce('suggestion');
		autocompleteStore.requestCompletion('hello world');
		await vi.advanceTimersByTimeAsync(600);
		await vi.advanceTimersByTimeAsync(0);

		expect(autocompleteStore.completion).toBe('suggestion');

		const result = autocompleteStore.acceptCompletion();
		expect(result).toBe('suggestion');
		expect(autocompleteStore.completion).toBeNull();
	});

	it('dismissCompletion clears and aborts', async () => {
		await autocompleteStore.checkEnabled();

		mockRequestAutocomplete.mockResolvedValueOnce('suggestion');
		autocompleteStore.requestCompletion('hello world');
		await vi.advanceTimersByTimeAsync(600);
		await vi.advanceTimersByTimeAsync(0);

		autocompleteStore.dismissCompletion();
		expect(autocompleteStore.completion).toBeNull();
	});

	it('clear resets everything', async () => {
		await autocompleteStore.checkEnabled();

		mockRequestAutocomplete.mockResolvedValueOnce('suggestion');
		autocompleteStore.requestCompletion('hello world');
		await vi.advanceTimersByTimeAsync(600);
		await vi.advanceTimersByTimeAsync(0);

		autocompleteStore.clear();
		expect(autocompleteStore.completion).toBeNull();
		expect(autocompleteStore.loading).toBe(false);
	});

	it('requestCompletion does nothing when disabled', async () => {
		mockCheckEnabled.mockResolvedValueOnce(false);
		await autocompleteStore.checkEnabled();
		expect(autocompleteStore.enabled).toBe(false);

		autocompleteStore.requestCompletion('hello world');
		await vi.advanceTimersByTimeAsync(600);
		expect(mockRequestAutocomplete).not.toHaveBeenCalled();
	});

	it('loading is true during request', async () => {
		await autocompleteStore.checkEnabled();

		let resolveReq: ((value: string) => void) | undefined;
		mockRequestAutocomplete.mockImplementationOnce(
			() =>
				new Promise<string>((resolve) => {
					resolveReq = resolve;
				})
		);

		autocompleteStore.requestCompletion('hello world');
		await vi.advanceTimersByTimeAsync(600);
		expect(autocompleteStore.loading).toBe(true);

		if (resolveReq) resolveReq('result');
		await vi.advanceTimersByTimeAsync(0);
		expect(autocompleteStore.loading).toBe(false);
	});

	it('empty string completion coerced to null', async () => {
		await autocompleteStore.checkEnabled();

		mockRequestAutocomplete.mockResolvedValueOnce('');
		autocompleteStore.requestCompletion('hello world');
		await vi.advanceTimersByTimeAsync(600);
		await vi.advanceTimersByTimeAsync(0);

		expect(autocompleteStore.completion).toBeNull();
	});

	it('acceptCompletion prevents stale overwrite', async () => {
		await autocompleteStore.checkEnabled();

		let resolveReq: ((value: string) => void) | undefined;
		mockRequestAutocomplete.mockImplementationOnce(
			() =>
				new Promise<string>((resolve) => {
					resolveReq = resolve;
				})
		);

		autocompleteStore.requestCompletion('hello world');
		await vi.advanceTimersByTimeAsync(600);

		autocompleteStore.requestCompletion('second input text');
		const accepted = autocompleteStore.acceptCompletion();
		expect(accepted).toBeNull();

		if (resolveReq) resolveReq('late result');
		await vi.advanceTimersByTimeAsync(600);
		await vi.advanceTimersByTimeAsync(0);

		expect(autocompleteStore.completion).toBeNull();
	});

	it('dismissCompletion during debounce cancels pending', async () => {
		await autocompleteStore.checkEnabled();

		autocompleteStore.requestCompletion('hello world');
		autocompleteStore.dismissCompletion();
		await vi.advanceTimersByTimeAsync(600);

		expect(mockRequestAutocomplete).not.toHaveBeenCalled();
	});

	it('ignores a dismissed completion even if the request resolves after abort', async () => {
		await autocompleteStore.checkEnabled();
		const pending = Promise.withResolvers<string>();
		mockRequestAutocomplete.mockReturnValueOnce(pending.promise);
		autocompleteStore.requestCompletion('original draft');
		await vi.advanceTimersByTimeAsync(600);
		expect(autocompleteStore.loading).toBe(true);
		autocompleteStore.dismissCompletion();
		pending.resolve('stale');
		await vi.advanceTimersByTimeAsync(0);
		expect(autocompleteStore.completion).toBeNull();
		expect(autocompleteStore.loading).toBe(false);
	});

	it('ignores an enablement check from a previous session', async () => {
		const pending = Promise.withResolvers<boolean>();
		mockCheckEnabled.mockReturnValueOnce(pending.promise).mockResolvedValueOnce(false);
		const previous = autocompleteStore.checkEnabled();
		autocompleteStore.clearOnLogout();
		await autocompleteStore.checkEnabled();
		pending.resolve(true);
		await previous;
		expect(autocompleteStore.enabled).toBe(false);
	});

	it('stale response discarded', async () => {
		await autocompleteStore.checkEnabled();

		let resolveFirst: ((value: string) => void) | undefined;
		mockRequestAutocomplete
			.mockImplementationOnce(
				() =>
					new Promise<string>((resolve) => {
						resolveFirst = resolve;
					})
			)
			.mockResolvedValueOnce('second');

		autocompleteStore.requestCompletion('first request');
		await vi.advanceTimersByTimeAsync(600);

		autocompleteStore.requestCompletion('second request');
		await vi.advanceTimersByTimeAsync(600);
		await vi.advanceTimersByTimeAsync(0);

		if (resolveFirst) resolveFirst('first');
		await vi.advanceTimersByTimeAsync(0);

		expect(autocompleteStore.completion).toBe('second');
	});
});
