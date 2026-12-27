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

import { modelStore } from '#lib/model/store.svelte.ts';
import { getApiBaseUrl, getAuthHeaders, getSessionSignal } from '#lib/api/client.ts';

const AUTOCOMPLETE_TIMEOUT_MS = 10_000;

export async function checkAutocompleteEnabled(): Promise<boolean> {
	const res = await fetch(`${getApiBaseUrl()}/api/tasks/autocomplete/enabled`, {
		method: 'GET',
		headers: getAuthHeaders(),
		signal: AbortSignal.any([getSessionSignal(), AbortSignal.timeout(AUTOCOMPLETE_TIMEOUT_MS)])
	});
	if (!res.ok) return false;
	const data: { enabled: boolean } = await res.json();
	return data.enabled;
}

export async function requestAutocomplete(
	input: string,
	signal?: AbortSignal
): Promise<string | null> {
	const res = await fetch(`${getApiBaseUrl()}/api/tasks/autocomplete`, {
		method: 'POST',
		headers: getAuthHeaders(),
		body: JSON.stringify({ input, modelId: modelStore.resolveEffectiveModelInfo()?.id }),
		signal: AbortSignal.any([
			getSessionSignal(),
			signal ?? AbortSignal.timeout(AUTOCOMPLETE_TIMEOUT_MS)
		])
	});
	if (!res.ok) return null;
	const data: { continuation: string | null } = await res.json();
	return data.continuation;
}
