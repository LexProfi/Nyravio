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

import type { UserPreferences } from '#lib/stores/preferences.svelte.ts';

const EXPORT_VERSION = 1;

export interface SettingsExport {
	version: number;
	exportedAt: string;
	preferences: Partial<UserPreferences>;
	display: {
		timestampFormat: string | null;
		sidebarDefault: string | null;
	};
}

export function buildExportData(
	preferences: UserPreferences,
	displaySettings: { timestampFormat: string; sidebarDefault: string }
): SettingsExport {
	const prefs: Partial<UserPreferences> = { ...preferences };
	delete prefs.maxCustomInstructionsLength;
	return {
		version: EXPORT_VERSION,
		exportedAt: new Date().toISOString(),
		preferences: prefs,
		display: {
			timestampFormat: displaySettings.timestampFormat,
			sidebarDefault: displaySettings.sidebarDefault
		}
	};
}

export function downloadSettingsFile(data: SettingsExport): void {
	const json = JSON.stringify(data, null, 2);
	const blob = new Blob([json], { type: 'application/json' });
	const url = URL.createObjectURL(blob);
	const anchor = document.createElement('a');
	anchor.href = url;
	anchor.download = `nyravio-settings-${new Date().toISOString().slice(0, 10)}.json`;
	document.body.appendChild(anchor);
	anchor.click();
	document.body.removeChild(anchor);
	URL.revokeObjectURL(url);
}

export interface ValidationResult {
	valid: boolean;
	error?: string;
	data?: SettingsExport;
}

export function validateImportFile(content: string): ValidationResult {
	let parsed: unknown;
	try {
		parsed = JSON.parse(content);
	} catch {
		return { valid: false, error: 'Invalid JSON file' };
	}

	if (typeof parsed !== 'object' || parsed === null) {
		return { valid: false, error: 'Invalid settings file format' };
	}

	const data = parsed as Record<string, unknown>;

	if (typeof data.version !== 'number' || data.version < 1) {
		return { valid: false, error: 'Missing or invalid version' };
	}

	if (data.version > EXPORT_VERSION) {
		return {
			valid: false,
			error: `Settings file version ${data.version} is newer than supported (${EXPORT_VERSION})`
		};
	}

	if (!data.preferences || typeof data.preferences !== 'object') {
		return { valid: false, error: 'Missing preferences data' };
	}

	return { valid: true, data: data as unknown as SettingsExport };
}
