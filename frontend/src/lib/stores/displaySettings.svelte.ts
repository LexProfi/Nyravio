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

import type { TimestampFormat } from '#lib/utils/time.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

export type { TimestampFormat };
export type SidebarDefault = 'expanded' | 'collapsed';

const TIMESTAMP_KEY = 'nyravio:timestamp-format';
const SIDEBAR_KEY = 'nyravio:sidebar-default';

const DEFAULT_TIMESTAMP: TimestampFormat = 'relative';
const DEFAULT_SIDEBAR: SidebarDefault = 'expanded';

const VALID_TIMESTAMPS: ReadonlySet<string> = new Set(['relative', 'absolute']);
const VALID_SIDEBARS: ReadonlySet<string> = new Set(['expanded', 'collapsed']);

let timestampFormat: TimestampFormat = $state(DEFAULT_TIMESTAMP);
let sidebarDefault: SidebarDefault = $state(DEFAULT_SIDEBAR);
let initialized = false;

function readLocalStorage(key: string, validSet: ReadonlySet<string>, fallback: string): string {
	if (typeof window === 'undefined') return fallback;
	const stored = browserPreferences.getItem(key);
	if (stored !== null && validSet.has(stored)) return stored;
	return fallback;
}

function initialize(): void {
	if (initialized || typeof window === 'undefined') return;
	initialized = true;

	timestampFormat = readLocalStorage(
		TIMESTAMP_KEY,
		VALID_TIMESTAMPS,
		DEFAULT_TIMESTAMP
	) as TimestampFormat;
	sidebarDefault = readLocalStorage(SIDEBAR_KEY, VALID_SIDEBARS, DEFAULT_SIDEBAR) as SidebarDefault;
}

function setTimestampFormat(format: TimestampFormat): void {
	timestampFormat = format;
	if (typeof window !== 'undefined') {
		browserPreferences.setItem(TIMESTAMP_KEY, format);
	}
}

function setSidebarDefault(value: SidebarDefault): void {
	sidebarDefault = value;
	if (typeof window !== 'undefined') {
		browserPreferences.setItem(SIDEBAR_KEY, value);
	}
}

function clearOnLogout(): void {
	timestampFormat = DEFAULT_TIMESTAMP;
	sidebarDefault = DEFAULT_SIDEBAR;
	initialized = false;
	if (typeof window !== 'undefined') {
		browserPreferences.removeItem(TIMESTAMP_KEY);
		browserPreferences.removeItem(SIDEBAR_KEY);
	}
}

registerSessionStore(clearOnLogout);

export const displaySettingsStore = {
	get timestampFormat(): TimestampFormat {
		return timestampFormat;
	},
	get sidebarDefault(): SidebarDefault {
		return sidebarDefault;
	},
	initialize,
	setTimestampFormat,
	setSidebarDefault,
	clearOnLogout
};
