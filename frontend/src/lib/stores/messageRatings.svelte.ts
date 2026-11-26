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

import { SvelteMap } from 'svelte/reactivity';
import type { MessageRating } from '#lib/chat/types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const ratings = new SvelteMap<string, 'good' | 'bad'>();

function get(messageId: string): MessageRating {
	return ratings.get(messageId) ?? null;
}

function set(messageId: string, rating: MessageRating): void {
	if (rating === null) {
		ratings.delete(messageId);
		return;
	}
	const current = ratings.get(messageId);
	if (current === rating) {
		ratings.delete(messageId);
	} else {
		ratings.set(messageId, rating);
	}
}

function clearAll(): void {
	ratings.clear();
}

registerSessionStore(clearAll);

export const messageRatingsStore = {
	get,
	set,
	clearAll
};
