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
import SystemInstructionsDialog from '../SystemInstructionsDialog.svelte';

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: { active: true }
}));

vi.mock('#lib/chat/store.svelte.ts', () => ({
	chatStore: {
		updateThreadSystemPrompt: vi.fn().mockResolvedValue(undefined)
	}
}));

afterEach(() => {
	cleanup();
	vi.clearAllMocks();
});

const baseThread = {
	id: 't1',
	title: 'Test',
	createdAt: '2026-01-01T00:00:00Z',
	updatedAt: '2026-01-01T01:00:00Z',
	pinned: false,
	archived: false,
	projectId: null,
	systemPromptOverride: null
};

describe('SystemInstructionsDialog', () => {
	it('does not render when closed', () => {
		render(SystemInstructionsDialog, { thread: baseThread, open: false, onclose: vi.fn() });
		expect(screen.queryByRole('dialog')).toBeNull();
	});

	it('renders dialog when open', () => {
		render(SystemInstructionsDialog, { thread: baseThread, open: true, onclose: vi.fn() });
		expect(screen.getByRole('dialog')).toBeTruthy();
		expect(screen.getByText('System instructions')).toBeTruthy();
	});

	it('populates textarea with existing override', () => {
		const thread = { ...baseThread, systemPromptOverride: 'Be concise.' };
		render(SystemInstructionsDialog, { thread, open: true, onclose: vi.fn() });
		const textarea = screen.getByRole('textbox') as HTMLTextAreaElement;
		expect(textarea.value).toBe('Be concise.');
	});

	it('shows empty textarea when no override', () => {
		render(SystemInstructionsDialog, { thread: baseThread, open: true, onclose: vi.fn() });
		const textarea = screen.getByRole('textbox') as HTMLTextAreaElement;
		expect(textarea.value).toBe('');
	});

	it('calls onclose when Cancel is clicked', async () => {
		const onclose = vi.fn();
		render(SystemInstructionsDialog, { thread: baseThread, open: true, onclose });
		await fireEvent.click(screen.getByText('Cancel'));
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('displays character count', () => {
		render(SystemInstructionsDialog, { thread: baseThread, open: true, onclose: vi.fn() });
		expect(screen.getByText('0 / 32,768')).toBeTruthy();
	});

	it('has accessible dialog role and label', () => {
		render(SystemInstructionsDialog, { thread: baseThread, open: true, onclose: vi.fn() });
		const dialog = screen.getByRole('dialog');
		expect(dialog.getAttribute('aria-modal')).toBe('true');
		expect(dialog.getAttribute('aria-labelledby')).toBe('si-dialog-title');
		expect(dialog.getAttribute('aria-describedby')).toBe('si-dialog-desc');
	});

	it('calls updateThreadSystemPrompt on save', async () => {
		const { chatStore } = await import('#lib/chat/store.svelte.ts');
		const onclose = vi.fn();
		render(SystemInstructionsDialog, { thread: baseThread, open: true, onclose });
		const textarea = screen.getByRole('textbox') as HTMLTextAreaElement;
		await fireEvent.input(textarea, { target: { value: 'New prompt' } });
		await fireEvent.click(screen.getByText('Save'));
		expect(chatStore.updateThreadSystemPrompt).toHaveBeenCalledWith('t1', 'New prompt');
		expect(onclose).toHaveBeenCalledOnce();
	});

	it('sends null when saving empty text', async () => {
		const { chatStore } = await import('#lib/chat/store.svelte.ts');
		const thread = { ...baseThread, systemPromptOverride: 'Old' };
		render(SystemInstructionsDialog, { thread, open: true, onclose: vi.fn() });
		const textarea = screen.getByRole('textbox') as HTMLTextAreaElement;
		await fireEvent.input(textarea, { target: { value: '' } });
		await fireEvent.click(screen.getByText('Save'));
		expect(chatStore.updateThreadSystemPrompt).toHaveBeenCalledWith('t1', null);
	});

	it('save button disabled when not dirty', () => {
		render(SystemInstructionsDialog, { thread: baseThread, open: true, onclose: vi.fn() });
		const saveBtn = screen.getByText('Save').closest('button')!;
		expect(saveBtn.disabled).toBe(true);
	});

	it('clears textarea when Clear is clicked', async () => {
		const thread = { ...baseThread, systemPromptOverride: 'Some text' };
		render(SystemInstructionsDialog, { thread, open: true, onclose: vi.fn() });
		await fireEvent.click(screen.getByText('Clear'));
		const textarea = screen.getByRole('textbox') as HTMLTextAreaElement;
		expect(textarea.value).toBe('');
	});
});
