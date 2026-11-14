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
import { render, screen, cleanup, fireEvent } from '@testing-library/svelte';
import InlineEditor from '../InlineEditor.svelte';

afterEach(() => {
	cleanup();
});

describe('InlineEditor', () => {
	it('renders textarea with initial content', () => {
		render(InlineEditor, {
			content: 'Hello world',
			onsave: vi.fn(),
			oncancel: vi.fn()
		});
		const textarea = screen.getByLabelText('Edit response content') as HTMLTextAreaElement;
		expect(textarea.value).toBe('Hello world');
	});

	it('renders save and cancel buttons', () => {
		render(InlineEditor, {
			content: 'Test',
			onsave: vi.fn(),
			oncancel: vi.fn()
		});
		expect(screen.getByText('Save')).toBeTruthy();
		expect(screen.getByText('Cancel')).toBeTruthy();
	});

	it('disables save when content unchanged', () => {
		render(InlineEditor, {
			content: 'Same text',
			onsave: vi.fn(),
			oncancel: vi.fn()
		});
		const saveBtn = screen.getByText('Save') as HTMLButtonElement;
		expect(saveBtn.disabled).toBe(true);
	});

	it('enables save when content changes', async () => {
		render(InlineEditor, {
			content: 'Original',
			onsave: vi.fn(),
			oncancel: vi.fn()
		});
		const textarea = screen.getByLabelText('Edit response content');
		await fireEvent.input(textarea, { target: { value: 'Modified' } });
		const saveBtn = screen.getByText('Save') as HTMLButtonElement;
		expect(saveBtn.disabled).toBe(false);
	});

	it('calls oncancel when cancel clicked', async () => {
		const oncancel = vi.fn();
		render(InlineEditor, {
			content: 'Test',
			onsave: vi.fn(),
			oncancel
		});
		await fireEvent.click(screen.getByText('Cancel'));
		expect(oncancel).toHaveBeenCalledOnce();
	});

	it('calls onsave with new content when save clicked', async () => {
		const onsave = vi.fn();
		render(InlineEditor, {
			content: 'Original',
			onsave,
			oncancel: vi.fn()
		});
		const textarea = screen.getByLabelText('Edit response content');
		await fireEvent.input(textarea, { target: { value: 'Updated' } });
		await fireEvent.click(screen.getByText('Save'));
		expect(onsave).toHaveBeenCalledWith('Updated');
	});

	it('calls oncancel on Escape key', async () => {
		const oncancel = vi.fn();
		render(InlineEditor, {
			content: 'Test',
			onsave: vi.fn(),
			oncancel
		});
		const textarea = screen.getByLabelText('Edit response content');
		await fireEvent.keyDown(textarea, { key: 'Escape' });
		expect(oncancel).toHaveBeenCalledOnce();
	});

	it('shows keyboard hint', () => {
		render(InlineEditor, {
			content: 'Test',
			onsave: vi.fn(),
			oncancel: vi.fn()
		});
		expect(screen.getByText('Ctrl+Enter to save, Escape to cancel')).toBeTruthy();
	});
});
