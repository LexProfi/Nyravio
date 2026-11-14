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

import { describe, it, expect } from 'vitest';
import { buildExportData, validateImportFile } from '../settingsPortability';
import type { UserPreferences } from '#lib/stores/preferences.svelte.ts';

const MOCK_PREFS: UserPreferences = {
	customInstructions: 'Be concise',
	verbosity: null,
	formality: null,
	codeStyle: null,
	preferredResponseLanguage: 'en',
	autoRoutingEnabled: true,
	personalDefaultModelId: null,
	sendBehavior: null,
	messageFontSize: null,
	codeBlockTheme: null,
	autoTitleEnabled: true,
	autoScrollEnabled: true,
	notificationSound: null,
	thinkingBlockDefault: null,
	notifySharedConversation: null,
	notifySystemAnnouncements: null,
	notifyQuotaWarnings: null,
	customKeybindings: null,
	maxCustomInstructionsLength: 4000
};

describe('buildExportData', () => {
	it('builds export data with version and preferences', () => {
		const data = buildExportData(MOCK_PREFS, {
			timestampFormat: 'relative',
			sidebarDefault: 'expanded'
		});

		expect(data.version).toBe(1);
		expect(data.exportedAt).toBeTruthy();
		expect(data.preferences.customInstructions).toBe('Be concise');
		expect(data.preferences.autoTitleEnabled).toBe(true);
		expect(data.display.timestampFormat).toBe('relative');
		expect(data.display.sidebarDefault).toBe('expanded');
	});

	it('excludes maxCustomInstructionsLength from export', () => {
		const data = buildExportData(MOCK_PREFS, {
			timestampFormat: 'relative',
			sidebarDefault: 'expanded'
		});

		expect('maxCustomInstructionsLength' in data.preferences).toBe(false);
	});
});

describe('validateImportFile', () => {
	it('validates correct file', () => {
		const json = JSON.stringify({
			version: 1,
			exportedAt: new Date().toISOString(),
			preferences: { autoTitleEnabled: true },
			display: { timestampFormat: 'relative', sidebarDefault: 'expanded' }
		});

		const result = validateImportFile(json);
		expect(result.valid).toBe(true);
		expect(result.data).toBeTruthy();
	});

	it('rejects invalid JSON', () => {
		const result = validateImportFile('not json');
		expect(result.valid).toBe(false);
		expect(result.error).toContain('Invalid JSON');
	});

	it('rejects missing version', () => {
		const result = validateImportFile(JSON.stringify({ preferences: {} }));
		expect(result.valid).toBe(false);
		expect(result.error).toContain('version');
	});

	it('rejects future version', () => {
		const result = validateImportFile(JSON.stringify({ version: 999, preferences: {} }));
		expect(result.valid).toBe(false);
		expect(result.error).toContain('newer');
	});

	it('rejects missing preferences', () => {
		const result = validateImportFile(JSON.stringify({ version: 1 }));
		expect(result.valid).toBe(false);
		expect(result.error).toContain('preferences');
	});

	it('rejects non-object input', () => {
		const result = validateImportFile('"just a string"');
		expect(result.valid).toBe(false);
	});
});
