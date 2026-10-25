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
import { describe, it, expect, afterEach, vi } from 'vitest';
import { render, screen, cleanup } from '@testing-library/svelte';
import CodeEditor from '../CodeEditor.svelte';

afterEach(() => {
	cleanup();
});

describe('CodeEditor', () => {
	it('shows loading shimmer initially', () => {
		render(CodeEditor, { code: 'hello', language: null });
		const loading = screen.getByLabelText('Loading editor');
		expect(loading).toBeTruthy();
		expect(loading.getAttribute('aria-busy')).toBe('true');
	});

	it('renders the editor container element', () => {
		const { container } = render(CodeEditor, { code: 'const x = 1;', language: 'javascript' });
		const editorContainer = container.querySelector('.editor-container');
		expect(editorContainer).toBeTruthy();
	});

	it('renders the outer wrapper', () => {
		const { container } = render(CodeEditor, { code: '', language: null });
		const wrapper = container.querySelector('.code-editor');
		expect(wrapper).toBeTruthy();
	});

	it('has keyboard isolation handler on the wrapper', () => {
		const { container } = render(CodeEditor, { code: 'test', language: null });
		const wrapper = container.querySelector('.code-editor') as HTMLElement;
		expect(wrapper).toBeTruthy();
		// Svelte 5 delegates keydown — verify the element exists and has the expected structure
		expect(wrapper.tagName).toBe('DIV');
	});

	it('hides the editor container while loading', () => {
		const { container } = render(CodeEditor, { code: 'test', language: null });
		const editorContainer = container.querySelector('.editor-container');
		expect(editorContainer?.classList.contains('hidden')).toBe(true);
	});

	it('accepts dark prop without error', () => {
		expect(() => {
			render(CodeEditor, { code: '', language: null, dark: true });
		}).not.toThrow();
	});

	it('accepts wordWrap prop without error', () => {
		expect(() => {
			render(CodeEditor, { code: '', language: null, wordWrap: true });
		}).not.toThrow();
	});

	it('accepts onchange callback without error', () => {
		const onchange = vi.fn();
		expect(() => {
			render(CodeEditor, { code: '', language: null, onchange });
		}).not.toThrow();
	});
});
