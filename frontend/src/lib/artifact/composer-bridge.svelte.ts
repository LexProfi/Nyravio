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

import { registerSessionStore } from '#lib/session/registry.ts';

let pendingPrefill: string | null = $state(null);

function clearOnLogout(): void {
	pendingPrefill = null;
}

registerSessionStore(clearOnLogout);

export const composerBridge = {
	get pendingPrefill(): string | null {
		return pendingPrefill;
	},

	prefill(text: string): void {
		pendingPrefill = text;
	},

	consume(): string | null {
		const text = pendingPrefill;
		pendingPrefill = null;
		return text;
	},

	clearOnLogout
};
