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
import { browserPreferences } from '#lib/stores/browser-preferences.ts';

import { registerSessionStore } from '#lib/session/registry.ts';

export type MotionPreference = 'auto' | 'reduce' | 'no-preference';

const STORAGE_KEY = 'nyravio:reduced-motion';
const DATA_ATTR = 'data-reduced-motion';

const VALID_PREFS: ReadonlySet<string> = new Set(['auto', 'reduce', 'no-preference']);

let osPrefers = $state(false);
let userPreference: MotionPreference = $state('auto');
let initialized = false;

const active: boolean = $derived(
	userPreference === 'auto' ? osPrefers : userPreference === 'reduce'
);

function applyDataAttribute(): void {
	if (typeof document === 'undefined') return;
	if (userPreference === 'reduce') {
		document.documentElement.setAttribute(DATA_ATTR, 'true');
	} else if (userPreference === 'no-preference') {
		document.documentElement.setAttribute(DATA_ATTR, 'false');
	} else {
		document.documentElement.removeAttribute(DATA_ATTR);
	}
}

function initialize(): void {
	if (initialized || typeof window === 'undefined') return;
	initialized = true;

	const mql = window.matchMedia('(prefers-reduced-motion: reduce)');
	osPrefers = mql.matches;
	mql.addEventListener('change', (e: MediaQueryListEvent) => {
		osPrefers = e.matches;
	});

	const stored = browserPreferences.getItem(STORAGE_KEY);
	if (stored !== null && VALID_PREFS.has(stored)) {
		userPreference = stored as MotionPreference;
	}
	applyDataAttribute();
}

function setPreference(pref: MotionPreference): void {
	userPreference = pref;
	if (typeof window !== 'undefined') {
		if (pref === 'auto') {
			browserPreferences.removeItem(STORAGE_KEY);
		} else {
			browserPreferences.setItem(STORAGE_KEY, pref);
		}
	}
	applyDataAttribute();
}

function clearOnLogout(): void {
	userPreference = 'auto';
	initialized = false;
	if (typeof window !== 'undefined') {
		browserPreferences.removeItem(STORAGE_KEY);
	}
	applyDataAttribute();
}

registerSessionStore(clearOnLogout);

export const reducedMotionStore = {
	get active() {
		return active;
	},
	get preference(): MotionPreference {
		return userPreference;
	},
	get osPrefers(): boolean {
		return osPrefers;
	},
	initialize,
	setPreference,
	clearOnLogout
};
