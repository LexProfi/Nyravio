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
import ThreadContextMenu from '../ThreadContextMenu.svelte';

afterEach(() => {
	cleanup();
});

const baseThread = {
	id: 't1',
	title: 'Test thread',
	createdAt: '2026-01-01T00:00:00Z',
	updatedAt: '2026-01-01T01:00:00Z',
	pinned: false,
	archived: false,
	projectId: null,
	systemPromptOverride: null
};

const baseProps = {
	thread: baseThread,
	position: { x: 100, y: 200 },
	onclose: vi.fn(),
	onrename: vi.fn(),
	ontogglepin: vi.fn(),
	onshare: vi.fn(),
	onexport: vi.fn(),
	onsysteminstructions: vi.fn(),
	onarchive: vi.fn(),
	ondelete: vi.fn()
};

describe('ThreadContextMenu', () => {
	it('handles Escape on the focused item immediately after opening', async () => {
		const onclose = vi.fn();
		render(ThreadContextMenu, { ...baseProps, onclose });
		const first = screen.getByRole('menuitem', { name: 'Rename' });
		expect(document.activeElement).toBe(first);
		await fireEvent.keyDown(first, { key: 'Escape' });
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('renders all menu items', () => {
		render(ThreadContextMenu, baseProps);
		expect(screen.getByText('Rename')).toBeTruthy();
		expect(screen.getByText('Pin')).toBeTruthy();
		expect(screen.getByText('Share')).toBeTruthy();
		expect(screen.getByText('Export')).toBeTruthy();
		expect(screen.getByText('System instructions')).toBeTruthy();
		expect(screen.getByText('Archive')).toBeTruthy();
		expect(screen.getByText('Delete')).toBeTruthy();
	});

	it('shows Unpin when thread is pinned', () => {
		render(ThreadContextMenu, { ...baseProps, thread: { ...baseThread, pinned: true } });
		expect(screen.getByText('Unpin')).toBeTruthy();
	});

	it('calls onrename and onclose when Rename is clicked', async () => {
		const onrename = vi.fn();
		const onclose = vi.fn();
		render(ThreadContextMenu, { ...baseProps, onrename, onclose });
		await fireEvent.click(screen.getByText('Rename'));
		expect(onrename).toHaveBeenCalledOnce();
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('calls ontogglepin and onclose when Pin is clicked', async () => {
		const ontogglepin = vi.fn();
		const onclose = vi.fn();
		render(ThreadContextMenu, { ...baseProps, ontogglepin, onclose });
		await fireEvent.click(screen.getByText('Pin'));
		expect(ontogglepin).toHaveBeenCalledOnce();
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('calls onexport and onclose when Export is clicked', async () => {
		const onexport = vi.fn();
		const onclose = vi.fn();
		render(ThreadContextMenu, { ...baseProps, onexport, onclose });
		await fireEvent.click(screen.getByText('Export'));
		expect(onexport).toHaveBeenCalledOnce();
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('calls ondelete and onclose when Delete is clicked', async () => {
		const ondelete = vi.fn();
		const onclose = vi.fn();
		render(ThreadContextMenu, { ...baseProps, ondelete, onclose });
		await fireEvent.click(screen.getByText('Delete'));
		expect(ondelete).toHaveBeenCalledOnce();
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('calls onsysteminstructions and onclose when System instructions is clicked', async () => {
		const onsysteminstructions = vi.fn();
		const onclose = vi.fn();
		render(ThreadContextMenu, { ...baseProps, onsysteminstructions, onclose });
		await fireEvent.click(screen.getByText('System instructions'));
		expect(onsysteminstructions).toHaveBeenCalledOnce();
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('calls onclose on Escape key', async () => {
		const onclose = vi.fn();
		const { container } = render(ThreadContextMenu, { ...baseProps, onclose });
		const menu = container.querySelector('[role="menu"]')!;
		await fireEvent.keyDown(menu, { key: 'Escape' });
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('has menu role', () => {
		render(ThreadContextMenu, baseProps);
		expect(screen.getByRole('menu')).toBeTruthy();
	});

	it('positions menu at given coordinates', () => {
		const { container } = render(ThreadContextMenu, baseProps);
		const menu = container.querySelector('.context-menu') as HTMLElement;
		expect(menu.style.left).toBe('100px');
		expect(menu.style.top).toBe('200px');
	});
});
