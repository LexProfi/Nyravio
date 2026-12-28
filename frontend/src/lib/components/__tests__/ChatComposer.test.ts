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
import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/svelte';
import { uploadStore } from '#lib/upload/store.svelte.ts';
import ChatComposer from '../ChatComposer.svelte';

describe('ChatComposer', () => {
	it('renders textarea with placeholder', () => {
		render(ChatComposer, { onsend: vi.fn() });
		expect(screen.getByPlaceholderText('Send a message...')).toBeTruthy();
	});

	it('renders custom placeholder', () => {
		render(ChatComposer, { onsend: vi.fn(), placeholder: 'Ask anything...' });
		expect(screen.getByPlaceholderText('Ask anything...')).toBeTruthy();
	});

	it('send button is disabled when textarea is empty', () => {
		render(ChatComposer, { onsend: vi.fn() });
		const sendBtn = screen.getByLabelText('Send message');
		expect(sendBtn).toHaveProperty('disabled', true);
	});

	it('sends a ready file without text and rejects whitespace alone', async () => {
		const onsend = vi.fn();
		const ready = vi.spyOn(uploadStore, 'getReadyFileIds').mockReturnValue([]);
		try {
			render(ChatComposer, { onsend });
			const textarea = screen.getByLabelText('Message input');
			await fireEvent.input(textarea, { target: { value: ' ' } });
			await fireEvent.keyDown(textarea, { key: 'Enter' });
			expect(onsend).not.toHaveBeenCalled();
			ready.mockReturnValue(['file-id']);
			await fireEvent.input(textarea, { target: { value: '  ' } });
			const button = screen.getByLabelText('Send message');
			expect(button).toHaveProperty('disabled', false);
			await fireEvent.click(button);
			expect(onsend).toHaveBeenCalledWith('', ['file-id'], undefined, undefined);
		} finally {
			ready.mockRestore();
		}
	});

	it('send button enables when text is entered', async () => {
		render(ChatComposer, { onsend: vi.fn() });
		const textarea = screen.getByLabelText('Message input');
		await fireEvent.input(textarea, { target: { value: 'hello' } });
		const sendBtn = screen.getByLabelText('Send message');
		expect(sendBtn).toHaveProperty('disabled', false);
	});

	it('calls onsend with trimmed content on send button click', async () => {
		const onsend = vi.fn();
		render(ChatComposer, { onsend });
		const textarea = screen.getByLabelText('Message input');
		await fireEvent.input(textarea, { target: { value: '  hello world  ' } });
		await fireEvent.click(screen.getByLabelText('Send message'));
		expect(onsend).toHaveBeenCalledWith('hello world', undefined, undefined, undefined);
	});

	it('calls onsend on Enter keypress', async () => {
		const onsend = vi.fn();
		render(ChatComposer, { onsend });
		const textarea = screen.getByLabelText('Message input');
		await fireEvent.input(textarea, { target: { value: 'message' } });
		await fireEvent.keyDown(textarea, { key: 'Enter', shiftKey: false });
		expect(onsend).toHaveBeenCalledWith('message', undefined, undefined, undefined);
	});

	it('does not send on Shift+Enter', async () => {
		const onsend = vi.fn();
		render(ChatComposer, { onsend });
		const textarea = screen.getByLabelText('Message input');
		await fireEvent.input(textarea, { target: { value: 'message' } });
		await fireEvent.keyDown(textarea, { key: 'Enter', shiftKey: true });
		expect(onsend).not.toHaveBeenCalled();
	});

	it('shows stop button during streaming', () => {
		render(ChatComposer, { onsend: vi.fn(), onstop: vi.fn(), isStreaming: true });
		expect(screen.getByLabelText('Stop generating')).toBeTruthy();
		expect(screen.queryByLabelText('Send message')).toBeNull();
	});

	it('calls onstop when stop button is clicked', async () => {
		const onstop = vi.fn();
		render(ChatComposer, { onsend: vi.fn(), onstop, isStreaming: true });
		await fireEvent.click(screen.getByLabelText('Stop generating'));
		expect(onstop).toHaveBeenCalled();
	});

	it('disables textarea when disabled prop is true', () => {
		render(ChatComposer, { onsend: vi.fn(), disabled: true });
		const textarea = screen.getByLabelText('Message input');
		expect(textarea).toHaveProperty('disabled', true);
	});

	it('prefill sets textarea value', async () => {
		render(ChatComposer, { onsend: vi.fn(), prefill: 'prefilled text' });
		await new Promise((r) => setTimeout(r, 10));
		const textarea = screen.getByLabelText('Message input') as HTMLTextAreaElement;
		expect(textarea.value).toBe('prefilled text');
	});

	it('prefill focuses the textarea', async () => {
		render(ChatComposer, { onsend: vi.fn(), prefill: 'focus me' });
		await new Promise((r) => setTimeout(r, 10));
		const textarea = screen.getByLabelText('Message input');
		expect(document.activeElement).toBe(textarea);
	});

	it('renders web search toggle button', () => {
		render(ChatComposer, { onsend: vi.fn() });
		expect(screen.getByLabelText('Enable web search')).toBeTruthy();
	});

	it('toggles web search state on click', async () => {
		render(ChatComposer, { onsend: vi.fn() });
		const btn = screen.getByLabelText('Enable web search');
		expect(btn.getAttribute('aria-pressed')).toBe('false');
		await fireEvent.click(btn);
		const toggled = screen.getByLabelText('Disable web search');
		expect(toggled.getAttribute('aria-pressed')).toBe('true');
	});

	it('passes webSearchEnabled=true in onsend when toggle is active', async () => {
		const onsend = vi.fn();
		render(ChatComposer, { onsend });
		await fireEvent.click(screen.getByLabelText('Enable web search'));
		const textarea = screen.getByLabelText('Message input');
		await fireEvent.input(textarea, { target: { value: 'search this' } });
		await fireEvent.click(screen.getByLabelText('Send message'));
		expect(onsend).toHaveBeenCalledWith('search this', undefined, undefined, true);
	});

	it('passes undefined when web search toggle is off', async () => {
		const onsend = vi.fn();
		render(ChatComposer, { onsend });
		const textarea = screen.getByLabelText('Message input');
		await fireEvent.input(textarea, { target: { value: 'no search' } });
		await fireEvent.click(screen.getByLabelText('Send message'));
		expect(onsend).toHaveBeenCalledWith('no search', undefined, undefined, undefined);
	});

	it('web search toggle persists after send', async () => {
		const onsend = vi.fn();
		render(ChatComposer, { onsend });
		await fireEvent.click(screen.getByLabelText('Enable web search'));
		const textarea = screen.getByLabelText('Message input');
		await fireEvent.input(textarea, { target: { value: 'msg1' } });
		await fireEvent.click(screen.getByLabelText('Send message'));
		const toggleAfter = screen.getByLabelText('Disable web search');
		expect(toggleAfter.getAttribute('aria-pressed')).toBe('true');
	});

	it('passes webSearchEnabled=true on Enter when toggle is active', async () => {
		const onsend = vi.fn();
		render(ChatComposer, { onsend });
		await fireEvent.click(screen.getByLabelText('Enable web search'));
		const textarea = screen.getByLabelText('Message input');
		await fireEvent.input(textarea, { target: { value: 'search via enter' } });
		await fireEvent.keyDown(textarea, { key: 'Enter', shiftKey: false });
		expect(onsend).toHaveBeenCalledWith('search via enter', undefined, undefined, true);
	});

	it('web search toggle is disabled during streaming', () => {
		render(ChatComposer, { onsend: vi.fn(), onstop: vi.fn(), isStreaming: true });
		const buttons = screen.getAllByRole('button');
		const webSearchBtn = buttons.find((b) => b.getAttribute('aria-label')?.includes('web search'));
		expect(webSearchBtn).toBeTruthy();
		expect(webSearchBtn).toHaveProperty('disabled', true);
	});
});
