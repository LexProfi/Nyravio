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

export type FontScale = 'small' | 'medium' | 'large' | 'extra-large';

const STORAGE_KEY = 'nyravio:font-scale';
const DEFAULT_SCALE: FontScale = 'medium';

const SCALE_PERCENTAGES: Record<FontScale, string | null> = {
	small: '87.5%',
	medium: null,
	large: '125%',
	'extra-large': '150%'
};

const SCALE_FACTORS: Record<FontScale, number> = {
	small: 0.875,
	medium: 1.0,
	large: 1.25,
	'extra-large': 1.5
};

const VALID_SCALES: ReadonlySet<string> = new Set(['small', 'medium', 'large', 'extra-large']);

let scale: FontScale = $state(DEFAULT_SCALE);
let initialized = false;

function applyToDocument(): void {
	if (typeof document === 'undefined') return;
	const percentage = SCALE_PERCENTAGES[scale];
	if (percentage === null) {
		document.documentElement.style.removeProperty('font-size');
	} else {
		document.documentElement.style.fontSize = percentage;
	}
}

function initialize(): void {
	if (initialized || typeof window === 'undefined') return;
	initialized = true;

	const stored = browserPreferences.getItem(STORAGE_KEY);
	if (stored !== null && VALID_SCALES.has(stored)) {
		scale = stored as FontScale;
	}
	applyToDocument();
}

function setScale(value: FontScale): void {
	scale = value;
	if (typeof window !== 'undefined') {
		browserPreferences.setItem(STORAGE_KEY, value);
	}
	applyToDocument();
}

function clearOnLogout(): void {
	scale = DEFAULT_SCALE;
	initialized = false;
	if (typeof window !== 'undefined') {
		browserPreferences.removeItem(STORAGE_KEY);
	}
	applyToDocument();
}

registerSessionStore(clearOnLogout);

export const fontScaleStore = {
	get scale(): FontScale {
		return scale;
	},
	get factor(): number {
		return SCALE_FACTORS[scale];
	},
	initialize,
	setScale,
	clearOnLogout
};
