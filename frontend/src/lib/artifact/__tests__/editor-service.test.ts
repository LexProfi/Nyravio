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

import { describe, it, expect } from 'vitest';
import {
	createCompartments,
	getLanguageExtension,
	createNyravioTheme,
	createEditorState,
	preloadEditor
} from '../editor-service.ts';

describe('editor-service', () => {
	describe('createCompartments', () => {
		it('returns three independent compartments', () => {
			const c = createCompartments();
			expect(c.theme).toBeDefined();
			expect(c.language).toBeDefined();
			expect(c.wordWrap).toBeDefined();
			// Each compartment should be a unique instance
			expect(c.theme).not.toBe(c.language);
			expect(c.language).not.toBe(c.wordWrap);
		});

		it('returns new compartments on each call', () => {
			const a = createCompartments();
			const b = createCompartments();
			expect(a.theme).not.toBe(b.theme);
		});
	});

	describe('getLanguageExtension', () => {
		it('returns null for null language', async () => {
			const result = await getLanguageExtension(null);
			expect(result).toBeNull();
		});

		it('returns null for unknown language', async () => {
			const result = await getLanguageExtension('brainfuck');
			expect(result).toBeNull();
		});

		it('loads javascript language support', async () => {
			const result = await getLanguageExtension('javascript');
			expect(result).not.toBeNull();
		});

		it('loads typescript as javascript variant', async () => {
			const result = await getLanguageExtension('typescript');
			expect(result).not.toBeNull();
		});

		it('loads python language support', async () => {
			const result = await getLanguageExtension('python');
			expect(result).not.toBeNull();
		});

		it('loads html language support', async () => {
			const result = await getLanguageExtension('html');
			expect(result).not.toBeNull();
		});

		it('loads json language support', async () => {
			const result = await getLanguageExtension('json');
			expect(result).not.toBeNull();
		});

		it('is case-insensitive', async () => {
			const result = await getLanguageExtension('JavaScript');
			expect(result).not.toBeNull();
		});

		it('caches repeated calls for the same language', async () => {
			const a = getLanguageExtension('go');
			const b = getLanguageExtension('go');
			// Same promise reference
			expect(a).toBe(b);
			const resultA = await a;
			const resultB = await b;
			expect(resultA).toBe(resultB);
		});
	});

	describe('createNyravioTheme', () => {
		it('returns an extension for light mode', () => {
			const theme = createNyravioTheme(false);
			expect(theme).toBeDefined();
		});

		it('returns an extension for dark mode', () => {
			const theme = createNyravioTheme(true);
			expect(theme).toBeDefined();
		});

		it('produces distinct extensions for light and dark', () => {
			const light = createNyravioTheme(false);
			const dark = createNyravioTheme(true);
			expect(light).not.toBe(dark);
		});
	});

	describe('createEditorState', () => {
		it('creates a state with the provided document', async () => {
			const compartments = createCompartments();
			const state = await createEditorState('hello world', null, compartments);
			expect(state.doc.toString()).toBe('hello world');
		});

		it('creates a state with language support', async () => {
			const compartments = createCompartments();
			const state = await createEditorState('const x = 1;', 'javascript', compartments);
			expect(state.doc.toString()).toBe('const x = 1;');
		});

		it('handles unknown language gracefully', async () => {
			const compartments = createCompartments();
			const state = await createEditorState('data', 'unknown_lang_xyz', compartments);
			expect(state.doc.toString()).toBe('data');
		});

		it('respects dark option', async () => {
			const compartments = createCompartments();
			const state = await createEditorState('', null, compartments, { dark: true });
			expect(state).toBeDefined();
		});

		it('respects wordWrap option', async () => {
			const compartments = createCompartments();
			const state = await createEditorState('', null, compartments, { wordWrap: true });
			expect(state).toBeDefined();
		});
	});

	describe('preloadEditor', () => {
		it('does not throw', () => {
			expect(() => preloadEditor()).not.toThrow();
		});
	});
});
