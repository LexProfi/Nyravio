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
import ConfirmDialog from '../ConfirmDialog.svelte';

afterEach(() => {
	cleanup();
});

const baseProps = {
	open: true,
	title: 'Delete item',
	message: 'Are you sure?',
	onconfirm: vi.fn(),
	oncancel: vi.fn()
};

describe('ConfirmDialog', () => {
	it('renders nothing when closed', () => {
		const { container } = render(ConfirmDialog, { ...baseProps, open: false });
		expect(container.querySelector('[role="alertdialog"]')).toBeNull();
	});

	it('renders title and message when open', () => {
		render(ConfirmDialog, baseProps);
		expect(screen.getByText('Delete item')).toBeTruthy();
		expect(screen.getByText('Are you sure?')).toBeTruthy();
	});

	it('renders Cancel and Confirm buttons', () => {
		render(ConfirmDialog, baseProps);
		expect(screen.getByText('Cancel')).toBeTruthy();
		expect(screen.getByText('Confirm')).toBeTruthy();
	});

	it('calls onconfirm when confirm button is clicked', async () => {
		const onconfirm = vi.fn();
		render(ConfirmDialog, { ...baseProps, onconfirm });
		await fireEvent.click(screen.getByText('Confirm'));
		expect(onconfirm).toHaveBeenCalledOnce();
	});

	it('calls oncancel when cancel button is clicked', async () => {
		const oncancel = vi.fn();
		render(ConfirmDialog, { ...baseProps, oncancel });
		await fireEvent.click(screen.getByText('Cancel'));
		expect(oncancel).toHaveBeenCalledOnce();
	});

	it('uses custom confirmLabel', () => {
		render(ConfirmDialog, { ...baseProps, confirmLabel: 'Delete' });
		expect(screen.getByText('Delete')).toBeTruthy();
	});

	it('calls oncancel on Escape keydown', async () => {
		const oncancel = vi.fn();
		render(ConfirmDialog, { ...baseProps, oncancel });
		await fireEvent.keyDown(document, { key: 'Escape' });
		expect(oncancel).toHaveBeenCalledOnce();
	});

	it('has alertdialog role with aria-modal', () => {
		const { container } = render(ConfirmDialog, baseProps);
		const dialog = container.querySelector('[role="alertdialog"]');
		expect(dialog).toBeTruthy();
		expect(dialog?.getAttribute('aria-modal')).toBe('true');
	});
});
