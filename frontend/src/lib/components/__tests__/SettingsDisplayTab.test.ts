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
import { render, screen, cleanup, fireEvent } from '@testing-library/svelte';
import SettingsDisplayTab from '../SettingsDisplayTab.svelte';

const { setThemeMock } = vi.hoisted(() => ({
	setThemeMock: vi.fn()
}));

const { setTimestampMock, setSidebarMock } = vi.hoisted(() => ({
	setTimestampMock: vi.fn(),
	setSidebarMock: vi.fn()
}));

vi.mock('#lib/theme/store.svelte.ts', () => ({
	themeStore: {
		get preference() {
			return 'system';
		},
		get resolved() {
			return 'light';
		},
		setTheme: setThemeMock,
		initialize: vi.fn()
	}
}));

vi.mock('#lib/stores/displaySettings.svelte.ts', () => ({
	displaySettingsStore: {
		get timestampFormat() {
			return 'relative';
		},
		get sidebarDefault() {
			return 'expanded';
		},
		setTimestampFormat: setTimestampMock,
		setSidebarDefault: setSidebarMock,
		initialize: vi.fn(),
		clearOnLogout: vi.fn()
	}
}));

vi.mock('#lib/utils/time.ts', () => ({
	formatTimestamp: vi.fn(() => '5 minutes ago')
}));

if (typeof Element.prototype.animate === 'undefined') {
	Element.prototype.animate = vi.fn().mockReturnValue({ onfinish: null, cancel: vi.fn() });
}

beforeEach(() => {
	vi.clearAllMocks();
});

afterEach(() => {
	cleanup();
});

describe('SettingsDisplayTab', () => {
	it('renders theme section with three options', () => {
		render(SettingsDisplayTab);
		expect(screen.getByText('Theme')).toBeTruthy();
		expect(screen.getByText('Light')).toBeTruthy();
		expect(screen.getByText('Dark')).toBeTruthy();
		expect(screen.getByText('System')).toBeTruthy();
	});

	it('renders timestamp format section with two options', () => {
		render(SettingsDisplayTab);
		expect(screen.getByText('Timestamp format')).toBeTruthy();
		expect(screen.getByText('Relative')).toBeTruthy();
		expect(screen.getByText('Absolute')).toBeTruthy();
	});

	it('renders sidebar default section with two options', () => {
		render(SettingsDisplayTab);
		expect(screen.getByText('Sidebar default')).toBeTruthy();
		expect(screen.getByText('Expanded')).toBeTruthy();
		expect(screen.getByText('Collapsed')).toBeTruthy();
	});

	it('marks all three defaults as selected on the very first render', () => {
		render(SettingsDisplayTab);
		const defaults: Record<string, string> = {
			theme: 'system',
			timestampFormat: 'relative',
			sidebarDefault: 'expanded'
		};
		const radios = screen.getAllByRole('radio') as HTMLInputElement[];
		for (const [name, selectedValue] of Object.entries(defaults)) {
			const groupRadios = radios.filter((radio) => radio.name === name);
			expect(groupRadios.length).toBeGreaterThan(1);
			expect(groupRadios.filter((radio) => radio.checked)).toHaveLength(1);
			expect(groupRadios.find((radio) => radio.checked)?.value).toBe(selectedValue);
		}
	});

	it('renders timestamp preview', () => {
		render(SettingsDisplayTab);
		expect(screen.getByText(/Preview:/)).toBeTruthy();
	});

	it('renders sidebar note text', () => {
		render(SettingsDisplayTab);
		expect(screen.getByText('You can always toggle the sidebar during a session.')).toBeTruthy();
	});

	it('renders reset to defaults link', () => {
		render(SettingsDisplayTab);
		expect(screen.getByText('Reset to defaults')).toBeTruthy();
	});

	it('renders all radio groups with proper ARIA roles', () => {
		render(SettingsDisplayTab);
		const groups = screen.getAllByRole('radiogroup');
		expect(groups.length).toBe(3);
	});

	it('renders radio inputs for theme', () => {
		render(SettingsDisplayTab);
		const radios = screen.getAllByRole('radio');
		const themeRadios = radios.filter((r) => (r as HTMLInputElement).name === 'theme');
		expect(themeRadios.length).toBe(3);
	});

	it('renders radio inputs for timestamp format', () => {
		render(SettingsDisplayTab);
		const radios = screen.getAllByRole('radio');
		const tsRadios = radios.filter((r) => (r as HTMLInputElement).name === 'timestampFormat');
		expect(tsRadios.length).toBe(2);
	});

	it('renders radio inputs for sidebar default', () => {
		render(SettingsDisplayTab);
		const radios = screen.getAllByRole('radio');
		const sbRadios = radios.filter((r) => (r as HTMLInputElement).name === 'sidebarDefault');
		expect(sbRadios.length).toBe(2);
	});

	it('renders section descriptions', () => {
		render(SettingsDisplayTab);
		expect(screen.getByText('Choose the visual appearance of the interface.')).toBeTruthy();
		expect(screen.getByText('How timestamps are displayed throughout the interface.')).toBeTruthy();
		expect(
			screen.getByText('Initial sidebar state on desktop when starting a new session.')
		).toBeTruthy();
	});

	it('has a time element in the preview', () => {
		render(SettingsDisplayTab);
		const timeEl = document.querySelector('time');
		expect(timeEl).toBeTruthy();
		expect(timeEl?.getAttribute('datetime')).toBeTruthy();
	});

	it('calls setTheme when a theme radio is changed', async () => {
		render(SettingsDisplayTab);
		const radios = screen.getAllByRole('radio');
		const darkRadio = radios.find(
			(r) => (r as HTMLInputElement).name === 'theme' && (r as HTMLInputElement).value === 'dark'
		)!;
		await fireEvent.click(darkRadio);
		expect(setThemeMock).toHaveBeenCalledWith('dark');
	});

	it('calls setTimestampFormat when a timestamp radio is changed', async () => {
		render(SettingsDisplayTab);
		const radios = screen.getAllByRole('radio');
		const absoluteRadio = radios.find(
			(r) =>
				(r as HTMLInputElement).name === 'timestampFormat' &&
				(r as HTMLInputElement).value === 'absolute'
		)!;
		await fireEvent.click(absoluteRadio);
		expect(setTimestampMock).toHaveBeenCalledWith('absolute');
	});

	it('calls setSidebarDefault when a sidebar radio is changed', async () => {
		render(SettingsDisplayTab);
		const radios = screen.getAllByRole('radio');
		const collapsedRadio = radios.find(
			(r) =>
				(r as HTMLInputElement).name === 'sidebarDefault' &&
				(r as HTMLInputElement).value === 'collapsed'
		)!;
		await fireEvent.click(collapsedRadio);
		expect(setSidebarMock).toHaveBeenCalledWith('collapsed');
		expect((collapsedRadio as HTMLInputElement).checked).toBe(true);
		const expandedRadio = radios.find(
			(r) =>
				(r as HTMLInputElement).name === 'sidebarDefault' &&
				(r as HTMLInputElement).value === 'expanded'
		);
		expect((expandedRadio as HTMLInputElement).checked).toBe(false);
	});

	it('shows confirm dialog when reset is clicked', async () => {
		render(SettingsDisplayTab);
		await fireEvent.click(screen.getByText('Reset to defaults'));
		expect(screen.getByText('Reset display settings')).toBeTruthy();
	});
});
