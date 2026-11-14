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

import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/svelte';
import SettingsNotificationsTab from '../SettingsNotificationsTab.svelte';

const { loadMock, updateMock } = vi.hoisted(() => ({
	loadMock: vi.fn(),
	updateMock: vi.fn()
}));

const mockPrefs = vi.hoisted(() => ({
	current: {
		notifySharedConversation: true,
		notifySystemAnnouncements: true,
		notifyQuotaWarnings: false
	}
}));

vi.mock('#lib/stores/preferences.svelte.ts', () => ({
	preferencesStore: {
		get preferences() {
			return mockPrefs.current;
		},
		isLoading: false,
		isSaving: false,
		saveError: null,
		loaded: true,
		load: loadMock,
		update: updateMock
	}
}));

describe('SettingsNotificationsTab', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		mockPrefs.current = {
			notifySharedConversation: true,
			notifySystemAnnouncements: true,
			notifyQuotaWarnings: false
		};
	});

	it('renders all three toggle rows', () => {
		render(SettingsNotificationsTab);
		expect(screen.getByText('Shared conversations')).toBeTruthy();
		expect(screen.getByText('System announcements')).toBeTruthy();
		expect(screen.getByText('Quota warnings')).toBeTruthy();
	});

	it('renders the section heading', () => {
		render(SettingsNotificationsTab);
		expect(screen.getByText('Notification categories')).toBeTruthy();
	});

	it('reflects initial checked state from preferences', () => {
		render(SettingsNotificationsTab);
		const checkboxes = screen.getAllByRole('checkbox');
		expect(checkboxes).toHaveLength(3);
		expect((checkboxes[0] as HTMLInputElement).checked).toBe(true);
		expect((checkboxes[1] as HTMLInputElement).checked).toBe(true);
		expect((checkboxes[2] as HTMLInputElement).checked).toBe(false);
	});

	it('calls update when shared conversation toggle is clicked', async () => {
		render(SettingsNotificationsTab);
		const checkboxes = screen.getAllByRole('checkbox');
		await fireEvent.click(checkboxes[0]);
		expect(updateMock).toHaveBeenCalledWith({ notifySharedConversation: false });
	});

	it('calls update when system announcements toggle is clicked', async () => {
		render(SettingsNotificationsTab);
		const checkboxes = screen.getAllByRole('checkbox');
		await fireEvent.click(checkboxes[1]);
		expect(updateMock).toHaveBeenCalledWith({ notifySystemAnnouncements: false });
	});

	it('calls update when quota warnings toggle is clicked', async () => {
		render(SettingsNotificationsTab);
		const checkboxes = screen.getAllByRole('checkbox');
		await fireEvent.click(checkboxes[2]);
		expect(updateMock).toHaveBeenCalledWith({ notifyQuotaWarnings: true });
	});

	it('defaults null preferences to true (checked)', () => {
		mockPrefs.current = {
			notifySharedConversation: null as unknown as boolean,
			notifySystemAnnouncements: null as unknown as boolean,
			notifyQuotaWarnings: null as unknown as boolean
		};
		render(SettingsNotificationsTab);
		const checkboxes = screen.getAllByRole('checkbox');
		expect((checkboxes[0] as HTMLInputElement).checked).toBe(true);
		expect((checkboxes[1] as HTMLInputElement).checked).toBe(true);
		expect((checkboxes[2] as HTMLInputElement).checked).toBe(true);
	});

	it('renders description text for each category', () => {
		render(SettingsNotificationsTab);
		expect(screen.getByText(/shares a conversation with you/)).toBeTruthy();
		expect(screen.getByText(/service changes, maintenance/)).toBeTruthy();
		expect(screen.getByText(/approaching or have exceeded/)).toBeTruthy();
	});
});
