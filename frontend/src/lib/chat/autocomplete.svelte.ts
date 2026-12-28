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

import { checkAutocompleteEnabled, requestAutocomplete } from './autocomplete-api.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const DEBOUNCE_MS = 600;
const MIN_INPUT_LENGTH = 5;

let enabled: boolean | null = $state(null);
let completion: string | null = $state(null);
let loading: boolean = $state(false);

let enabledChecked = false;
let sessionRevision = 0;
let debounceTimer: ReturnType<typeof setTimeout> | null = null;
let abortController: AbortController | null = null;
let generation = 0;

async function checkEnabled(): Promise<void> {
	if (enabledChecked) return;
	enabledChecked = true;
	const revision = sessionRevision;
	try {
		const result = await checkAutocompleteEnabled();
		if (revision === sessionRevision) enabled = result;
	} catch {
		if (revision === sessionRevision) enabled = false;
	}
}

function requestCompletion(input: string): void {
	if (debounceTimer !== null) {
		clearTimeout(debounceTimer);
		debounceTimer = null;
	}

	if (!enabled || input.length < MIN_INPUT_LENGTH) {
		return;
	}

	debounceTimer = setTimeout(async () => {
		if (abortController) {
			abortController.abort();
		}
		abortController = new AbortController();
		const currentGen = ++generation;

		loading = true;
		try {
			const result = await requestAutocomplete(input, abortController.signal);
			if (currentGen !== generation) return;
			completion = result && result.length > 0 ? result : null;
		} catch {
			if (currentGen === generation) {
				completion = null;
			}
		} finally {
			if (currentGen === generation) {
				loading = false;
			}
		}
	}, DEBOUNCE_MS);
}

function acceptCompletion(): string | null {
	const text = completion;
	completion = null;
	generation++;
	if (debounceTimer !== null) {
		clearTimeout(debounceTimer);
		debounceTimer = null;
	}
	if (abortController) {
		abortController.abort();
		abortController = null;
	}
	return text;
}

function clear(): void {
	completion = null;
	loading = false;
	if (debounceTimer !== null) {
		clearTimeout(debounceTimer);
		debounceTimer = null;
	}
	if (abortController) {
		abortController.abort();
		abortController = null;
	}
	generation++;
}

function clearOnLogout(): void {
	sessionRevision++;
	clear();
	enabled = null;
	enabledChecked = false;
}

registerSessionStore(clearOnLogout);

export const autocompleteStore = {
	get enabled() {
		return enabled;
	},
	get completion() {
		return completion;
	},
	get loading() {
		return loading;
	},
	checkEnabled,
	refresh() {
		clearOnLogout();
		void checkEnabled();
	},
	requestCompletion,
	acceptCompletion,
	dismissCompletion: clear,
	clear,
	clearOnLogout
};
