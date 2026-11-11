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
import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import SettingsTabs from '../SettingsTabs.svelte';

afterEach(() => {
	cleanup();
});

const baseTabs = [
	{ id: 'chat', label: 'Chat' },
	{ id: 'display', label: 'Display', disabled: true },
	{ id: 'account', label: 'Account' }
];

describe('SettingsTabs', () => {
	it('renders all tab labels', () => {
		render(SettingsTabs, { tabs: baseTabs, activeTab: 'chat', onchange: vi.fn() });
		expect(screen.getByText('Chat')).toBeTruthy();
		expect(screen.getByText('Display')).toBeTruthy();
		expect(screen.getByText('Account')).toBeTruthy();
	});

	it('marks active tab with aria-selected=true', () => {
		render(SettingsTabs, { tabs: baseTabs, activeTab: 'chat', onchange: vi.fn() });
		const chatTab = screen.getByText('Chat');
		expect(chatTab.getAttribute('aria-selected')).toBe('true');
	});

	it('calls onchange when tab is clicked', async () => {
		const onchange = vi.fn();
		render(SettingsTabs, { tabs: baseTabs, activeTab: 'chat', onchange });
		await fireEvent.click(screen.getByText('Account'));
		expect(onchange).toHaveBeenCalledWith('account');
	});

	it('does not call onchange for disabled tab', async () => {
		const onchange = vi.fn();
		render(SettingsTabs, { tabs: baseTabs, activeTab: 'chat', onchange });
		await fireEvent.click(screen.getByText('Display'));
		expect(onchange).not.toHaveBeenCalled();
	});

	it('keeps disabled tabs skipped in keyboard navigation', async () => {
		const onchange = vi.fn();
		render(SettingsTabs, { tabs: baseTabs, activeTab: 'chat', onchange });
		await fireEvent.keyDown(screen.getByRole('tablist'), { key: 'ArrowRight' });
		expect(onchange).toHaveBeenCalledWith('account');
	});

	it('has tablist role', () => {
		render(SettingsTabs, { tabs: baseTabs, activeTab: 'chat', onchange: vi.fn() });
		expect(screen.getByRole('tablist')).toBeTruthy();
	});

	it('sets aria-disabled on disabled tabs', () => {
		render(SettingsTabs, { tabs: baseTabs, activeTab: 'chat', onchange: vi.fn() });
		const displayTab = screen.getByText('Display');
		expect(displayTab.getAttribute('aria-disabled')).toBe('true');
	});
});
