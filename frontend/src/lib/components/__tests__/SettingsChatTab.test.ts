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

// @vitest-environment jsdom
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, cleanup } from '@testing-library/svelte';
import SettingsChatTab from '../SettingsChatTab.svelte';

const { loadMock, updateMock, resetMock } = vi.hoisted(() => ({
	loadMock: vi.fn(),
	updateMock: vi.fn(),
	resetMock: vi.fn()
}));

const MOCK_PREFS = {
	customInstructions: 'Be helpful',
	verbosity: 'BALANCED' as 'BALANCED' | 'CONCISE' | 'DETAILED' | null,
	formality: 'NEUTRAL' as 'CASUAL' | 'NEUTRAL' | 'FORMAL' | null,
	codeStyle: 'STANDARD' as 'MINIMAL' | 'STANDARD' | 'VERBOSE' | null,
	preferredResponseLanguage: null,
	maxCustomInstructionsLength: 2000
};

vi.mock('#lib/stores/preferences.svelte.ts', () => ({
	preferencesStore: {
		get preferences() {
			return MOCK_PREFS;
		},
		get isLoading() {
			return false;
		},
		get isSaving() {
			return false;
		},
		get saveError() {
			return null;
		},
		get lastSavedAt() {
			return null;
		},
		get loaded() {
			return false;
		},
		load: loadMock,
		update: updateMock,
		reset: resetMock
	}
}));

beforeEach(() => {
	MOCK_PREFS.verbosity = 'BALANCED';
	MOCK_PREFS.formality = 'NEUTRAL';
	MOCK_PREFS.codeStyle = 'STANDARD';
	vi.clearAllMocks();
});

afterEach(() => {
	cleanup();
});

describe('SettingsChatTab', () => {
	it('renders custom instructions textarea', () => {
		render(SettingsChatTab);
		expect(screen.getByLabelText('Custom instructions')).toBeTruthy();
	});

	it('renders verbosity radio group', () => {
		render(SettingsChatTab);
		expect(screen.getByText('Concise')).toBeTruthy();
		expect(screen.getByText('Balanced')).toBeTruthy();
		expect(screen.getByText('Detailed')).toBeTruthy();
	});

	it('renders formality radio group', () => {
		render(SettingsChatTab);
		expect(screen.getByText('Casual')).toBeTruthy();
		expect(screen.getByText('Neutral')).toBeTruthy();
		expect(screen.getByText('Formal')).toBeTruthy();
	});

	it('renders code style radio group', () => {
		render(SettingsChatTab);
		expect(screen.getByText('Minimal')).toBeTruthy();
		expect(screen.getByText('Standard')).toBeTruthy();
		expect(screen.getByText('Verbose')).toBeTruthy();
	});

	it('shows effective defaults when nullable preferences are unset', () => {
		MOCK_PREFS.verbosity = null;
		MOCK_PREFS.formality = null;
		MOCK_PREFS.codeStyle = null;
		render(SettingsChatTab);
		const selected = (screen.getAllByRole('radio') as HTMLInputElement[])
			.filter((radio) => radio.checked)
			.map((radio) => radio.value);
		expect(selected).toEqual([
			'BALANCED',
			'NEUTRAL',
			'STANDARD',
			'ENTER_SENDS',
			'MEDIUM',
			'AUTO',
			'AUTO_COLLAPSE'
		]);
	});

	it('renders response language input', () => {
		render(SettingsChatTab);
		expect(screen.getByLabelText('Response language')).toBeTruthy();
	});

	it('shows character counter for custom instructions', () => {
		render(SettingsChatTab);
		expect(screen.getByText(/\/ 2000/)).toBeTruthy();
	});

	it('renders reset to defaults link', () => {
		render(SettingsChatTab);
		expect(screen.getByText('Reset to defaults')).toBeTruthy();
	});

	it('renders send behavior radio group', () => {
		render(SettingsChatTab);
		expect(screen.getByText('Enter sends')).toBeTruthy();
		expect(screen.getByText('Modifier sends')).toBeTruthy();
	});

	it('renders message font size radio group', () => {
		render(SettingsChatTab);
		expect(screen.getByText('Message font size')).toBeTruthy();
	});

	it('renders code block theme radio group', () => {
		render(SettingsChatTab);
		expect(screen.getByText('Code block theme')).toBeTruthy();
	});

	it('renders thinking block default radio group', () => {
		render(SettingsChatTab);
		expect(screen.getByText('Thinking block display')).toBeTruthy();
		expect(screen.getByText('Auto-collapse')).toBeTruthy();
		expect(screen.getByText('Always expanded')).toBeTruthy();
		expect(screen.getByText('Always collapsed')).toBeTruthy();
	});

	it('renders chat behavior toggles', () => {
		render(SettingsChatTab);
		expect(screen.getByText('Auto-title conversations')).toBeTruthy();
		expect(screen.getByText('Auto-scroll to new messages')).toBeTruthy();
		expect(screen.getByText('Notification sound')).toBeTruthy();
	});

	it('loads preferences on mount', () => {
		render(SettingsChatTab);
		expect(loadMock).toHaveBeenCalled();
	});
});
