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

const STORAGE_KEY = 'theme';
const TRANSITION_CLASS = 'theme-transitioning';
const TRANSITION_DURATION = 220;

export type ThemePreference = 'light' | 'dark' | 'system';
type ResolvedTheme = 'light' | 'dark';

let preference: ThemePreference = $state('system');
let systemTheme: ResolvedTheme = $state('light');

const resolved: ResolvedTheme = $derived(preference === 'system' ? systemTheme : preference);

function readSystemTheme(): ResolvedTheme {
	if (typeof window === 'undefined') return 'light';
	return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

const THEME_COLORS: Record<ResolvedTheme, string> = {
	light: '#f5f5f7',
	dark: '#2b2b36'
};

function applyToDocument(theme: ResolvedTheme): void {
	if (typeof document === 'undefined') return;
	const root = document.documentElement;
	root.classList.remove('light', 'dark');
	root.classList.add(theme);
	const meta = document.querySelector('meta[name="theme-color"]');
	if (meta) meta.setAttribute('content', THEME_COLORS[theme]);
}

function persistPreference(pref: ThemePreference): void {
	if (typeof localStorage === 'undefined') return;
	if (pref === 'system') {
		localStorage.removeItem(STORAGE_KEY);
	} else {
		localStorage.setItem(STORAGE_KEY, pref);
	}
}

function loadPreference(): ThemePreference {
	if (typeof localStorage === 'undefined') return 'system';
	const stored = localStorage.getItem(STORAGE_KEY);
	if (stored === 'light' || stored === 'dark') return stored;
	return 'system';
}

function setTheme(pref: ThemePreference): void {
	const prev = resolved;
	preference = pref;
	persistPreference(pref);

	const next = pref === 'system' ? systemTheme : pref;
	if (prev !== next && typeof document !== 'undefined') {
		document.documentElement.classList.add(TRANSITION_CLASS);
		applyToDocument(next);
		setTimeout(() => {
			document.documentElement.classList.remove(TRANSITION_CLASS);
		}, TRANSITION_DURATION);
	} else {
		applyToDocument(next);
	}
}

function initialize(): void {
	preference = loadPreference();
	systemTheme = readSystemTheme();
	applyToDocument(resolved);

	if (typeof window === 'undefined') return;
	const mql = window.matchMedia('(prefers-color-scheme: dark)');
	mql.addEventListener('change', (e) => {
		systemTheme = e.matches ? 'dark' : 'light';
		if (preference === 'system') {
			applyToDocument(systemTheme);
		}
	});
}

export const themeStore = {
	get preference(): ThemePreference {
		return preference;
	},
	get resolved(): ResolvedTheme {
		return resolved;
	},
	setTheme,
	initialize
};
