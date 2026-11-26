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
import { registerSessionStore } from '#lib/session/registry.ts';

interface ScrollState {
	scrollTop: number;
	wasAtBottom: boolean;
}

const positions = new SvelteMap<string, ScrollState>();

function save(threadId: string, scrollTop: number, wasAtBottom: boolean): void {
	positions.set(threadId, { scrollTop, wasAtBottom });
}

function restore(threadId: string): ScrollState | null {
	return positions.get(threadId) ?? null;
}

function clear(threadId: string): void {
	positions.delete(threadId);
}

function clearAll(): void {
	positions.clear();
}

registerSessionStore(clearAll);

export const scrollPositionStore = {
	save,
	restore,
	clear,
	clearAll
};
