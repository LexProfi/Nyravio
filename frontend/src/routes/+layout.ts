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
import { authService } from '#lib/auth/service.svelte.ts';
import type { LayoutLoad } from './$types';

export const prerender = false;
export const ssr = false;

let initPromise: Promise<void> | null = null;

export const load: LayoutLoad = async () => {
	if (!initPromise) {
		initPromise = authService.initialize();
	}
	await initPromise;
};
