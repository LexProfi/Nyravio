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
import ShortcutsPanel from '../ShortcutsPanel.svelte';
import { tick } from 'svelte';
import { shortcutStore } from '#lib/shortcuts/registry.svelte.ts';

vi.mock('#lib/shortcuts/platform.ts', () => ({
	formatKeyCombo: (combo: { key: string; modifiers: string[] }) => {
		const mods = combo.modifiers.map((m: string) =>
			m === 'primary' ? 'Ctrl' : m === 'shift' ? 'Shift' : m
		);
		return [...mods, combo.key.toUpperCase()].join('+');
	},
	isMac: () => false,
	detectMacPlatform: () => false,
	resetPlatformCache: () => {}
}));

if (typeof Element.prototype.animate === 'undefined') {
	Element.prototype.animate = vi
		.fn()
		.mockReturnValue({ finished: Promise.resolve(), cancel: vi.fn() });
}

describe('ShortcutsPanel', () => {
	const closeMock = vi.fn();

	beforeEach(() => {
		closeMock.mockReset();
	});

	afterEach(() => {
		cleanup();
	});

	it('does not render when open is false', () => {
		render(ShortcutsPanel, { props: { open: false, onclose: closeMock } });
		expect(screen.queryByRole('dialog')).toBeNull();
	});

	it('renders dialog when open is true', () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		expect(screen.getByRole('dialog')).toBeDefined();
	});

	it('displays the title', () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		expect(screen.getByText('Keyboard shortcuts')).toBeDefined();
	});

	it('displays shortcuts grouped by context', () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		expect(screen.getByText('Global')).toBeDefined();
		expect(screen.getByText('Chat')).toBeDefined();
	});

	it('displays shortcut labels', () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		expect(screen.getByText('New conversation')).toBeDefined();
		expect(screen.getByText('Toggle sidebar')).toBeDefined();
		expect(screen.getByText('Stop generation')).toBeDefined();
	});

	it('displays formatted key bindings', () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		expect(screen.getByText('Ctrl+N')).toBeDefined();
		expect(screen.getByText('Ctrl+B')).toBeDefined();
		expect(screen.getByText('Ctrl+Shift+S')).toBeDefined();
	});

	it('has a search input', () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		expect(screen.getByPlaceholderText('Search shortcuts...')).toBeDefined();
	});

	it('filters shortcuts by label when searching', async () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		const input = screen.getByPlaceholderText('Search shortcuts...');
		await fireEvent.input(input, { target: { value: 'sidebar' } });
		expect(screen.getByText('Toggle sidebar')).toBeDefined();
		expect(screen.queryByText('New conversation')).toBeNull();
		expect(screen.queryByText('Stop generation')).toBeNull();
	});

	it('filters shortcuts by key combo when searching', async () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		const input = screen.getByPlaceholderText('Search shortcuts...');
		await fireEvent.input(input, { target: { value: 'Shift' } });
		expect(screen.getByText('Stop generation')).toBeDefined();
		expect(screen.queryByText('New conversation')).toBeNull();
	});

	it('shows empty state when search has no results', async () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		const input = screen.getByPlaceholderText('Search shortcuts...');
		await fireEvent.input(input, { target: { value: 'zzzznotfound' } });
		expect(screen.getByText('No shortcuts match your search.')).toBeDefined();
	});

	it('calls onclose when close button is clicked', async () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		const closeBtn = screen.getByLabelText('Close shortcuts panel');
		await fireEvent.click(closeBtn);
		expect(closeMock).toHaveBeenCalledOnce();
	});

	it('calls onclose when backdrop is clicked', async () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		const backdrop = document.querySelector('.shortcuts-backdrop');
		expect(backdrop).not.toBeNull();
		await fireEvent.click(backdrop!);
		expect(closeMock).toHaveBeenCalledOnce();
	});

	it('calls onclose when Escape is pressed', async () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		await fireEvent.keyDown(document, { key: 'Escape' });
		expect(closeMock).toHaveBeenCalledOnce();
	});

	it('has aria-modal attribute', () => {
		render(ShortcutsPanel, { props: { open: true, onclose: closeMock } });
		expect(screen.getByRole('dialog').getAttribute('aria-modal')).toBe('true');
	});
});

it('updates the displayed and searchable shortcut after rebinding and resetting', async () => {
	const id = 'new-conversation';
	const command = 'New conversation';

	try {
		render(ShortcutsPanel, { props: { open: true, onclose: vi.fn() } });
		const input = screen.getByPlaceholderText('Search shortcuts...');
		const displayedKeys = () =>
			screen.getByText(command).closest('[role="listitem"]')?.querySelector('kbd')?.textContent;

		expect(displayedKeys()).toBe('Ctrl+N');

		shortcutStore.setCustomBinding(id, { key: 'F8', modifiers: ['primary'] });
		await tick();
		expect(displayedKeys()).toBe('Ctrl+F8');

		await fireEvent.input(input, { target: { value: 'Ctrl+N' } });
		expect(screen.queryByText(command)).toBeNull();

		await fireEvent.input(input, { target: { value: 'Ctrl+F8' } });
		expect(displayedKeys()).toBe('Ctrl+F8');

		shortcutStore.resetBinding(id);
		await tick();
		expect(screen.queryByText(command)).toBeNull();

		await fireEvent.input(input, { target: { value: 'Ctrl+N' } });
		expect(displayedKeys()).toBe('Ctrl+N');
	} finally {
		shortcutStore.resetBinding(id);
		cleanup();
	}
});
