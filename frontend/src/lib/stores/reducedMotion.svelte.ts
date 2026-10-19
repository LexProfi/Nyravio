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

let active = $state(false);
let initialized = false;

function initialize(): void {
	if (initialized || typeof window === 'undefined') return;
	initialized = true;

	const mql = window.matchMedia('(prefers-reduced-motion: reduce)');
	active = mql.matches;
	mql.addEventListener('change', (e: MediaQueryListEvent) => {
		active = e.matches;
	});
}

export const reducedMotionStore = {
	get active() {
		return active;
	},
	initialize
};
