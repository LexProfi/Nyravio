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
import { getHeadings, countWords } from '../tiptap-service.ts';
import { createEditor } from '../tiptap-modules.ts';

function makeEditor(markdown: string) {
	const el = document.createElement('div');
	return createEditor({ element: el, content: markdown, editable: false });
}

describe('tiptap-service', () => {
	describe('countWords', () => {
		it('returns 0 for empty string', () => {
			expect(countWords('')).toBe(0);
		});

		it('returns 0 for whitespace-only string', () => {
			expect(countWords('   \n\t  ')).toBe(0);
		});

		it('counts a single word', () => {
			expect(countWords('hello')).toBe(1);
		});

		it('counts multiple words', () => {
			expect(countWords('hello world foo bar')).toBe(4);
		});

		it('handles multiple spaces between words', () => {
			expect(countWords('hello   world')).toBe(2);
		});

		it('handles leading and trailing whitespace', () => {
			expect(countWords('  hello world  ')).toBe(2);
		});

		it('handles newlines as separators', () => {
			expect(countWords('hello\nworld\nfoo')).toBe(3);
		});

		it('handles tabs as separators', () => {
			expect(countWords('hello\tworld')).toBe(2);
		});

		it('handles mixed whitespace', () => {
			expect(countWords('  hello \n world \t foo  ')).toBe(3);
		});
	});

	describe('getHeadings', () => {
		it('returns empty array for plain text', () => {
			const editor = makeEditor('Just a paragraph with no headings.');
			const headings = getHeadings(editor);
			expect(headings).toEqual([]);
			editor.destroy();
		});

		it('extracts a single heading', () => {
			const editor = makeEditor('# Title');
			const headings = getHeadings(editor);
			expect(headings).toHaveLength(1);
			expect(headings[0].level).toBe(1);
			expect(headings[0].text).toBe('Title');
			expect(typeof headings[0].pos).toBe('number');
			editor.destroy();
		});

		it('extracts multiple headings at different levels', () => {
			const editor = makeEditor('# H1\n\n## H2\n\n### H3');
			const headings = getHeadings(editor);
			expect(headings).toHaveLength(3);
			expect(headings[0]).toMatchObject({ level: 1, text: 'H1' });
			expect(headings[1]).toMatchObject({ level: 2, text: 'H2' });
			expect(headings[2]).toMatchObject({ level: 3, text: 'H3' });
			editor.destroy();
		});

		it('extracts headings from mixed content', () => {
			const editor = makeEditor(
				'# Intro\n\nSome text here.\n\n## Details\n\nMore text.\n\n### Subsection'
			);
			const headings = getHeadings(editor);
			expect(headings).toHaveLength(3);
			expect(headings[0].text).toBe('Intro');
			expect(headings[1].text).toBe('Details');
			expect(headings[2].text).toBe('Subsection');
			editor.destroy();
		});

		it('returns headings with ascending positions', () => {
			const editor = makeEditor('# First\n\n## Second\n\n## Third');
			const headings = getHeadings(editor);
			expect(headings).toHaveLength(3);
			for (let i = 1; i < headings.length; i++) {
				expect(headings[i].pos).toBeGreaterThan(headings[i - 1].pos);
			}
			editor.destroy();
		});

		it('handles heading levels 4-6', () => {
			const editor = makeEditor('#### H4\n\n##### H5\n\n###### H6');
			const headings = getHeadings(editor);
			expect(headings).toHaveLength(3);
			expect(headings[0].level).toBe(4);
			expect(headings[1].level).toBe(5);
			expect(headings[2].level).toBe(6);
			editor.destroy();
		});
	});

	describe('createEditor (via tiptap-modules)', () => {
		it('creates an editor that is not editable by default', () => {
			const editor = makeEditor('Test content');
			expect(editor.isEditable).toBe(false);
			editor.destroy();
		});

		it('creates an editable editor when requested', () => {
			const el = document.createElement('div');
			const editor = createEditor({ element: el, content: 'Test', editable: true });
			expect(editor.isEditable).toBe(true);
			editor.destroy();
		});

		it('loads markdown content correctly', () => {
			const editor = makeEditor('**bold** and *italic*');
			const html = editor.getHTML();
			expect(html).toContain('<strong>bold</strong>');
			expect(html).toContain('<em>italic</em>');
			editor.destroy();
		});

		it('roundtrips markdown through getMarkdown', () => {
			const editor = makeEditor('# Hello\n\nA paragraph.\n\n- item 1\n- item 2');
			const storage = editor.storage as unknown as Record<string, Record<string, unknown>>;
			const md = (storage.markdown.getMarkdown as () => string)();
			expect(md).toContain('# Hello');
			expect(md).toContain('A paragraph.');
			expect(md).toContain('item 1');
			expect(md).toContain('item 2');
			editor.destroy();
		});

		it('registers each link and underline extension once', () => {
			const editor = makeEditor('Example');
			for (const name of ['link', 'underline']) {
				expect(
					editor.extensionManager.extensions.filter((extension) => extension.name === name)
				).toHaveLength(1);
			}
			editor.commands.selectAll();
			editor.commands.toggleUnderline();
			expect(editor.getHTML()).toContain('<u>');
			editor.destroy();
		});

		it('supports link markup', () => {
			const editor = makeEditor('[click here](https://example.com)');
			const html = editor.getHTML();
			expect(html).toContain('href="https://example.com"');
			expect(html).toContain('click here');
			editor.destroy();
		});

		it('supports code blocks', () => {
			const editor = makeEditor('```\nconst x = 1;\n```');
			const html = editor.getHTML();
			expect(html).toContain('rich-doc-code-block');
			editor.destroy();
		});

		it('supports blockquotes', () => {
			const editor = makeEditor('> a quote');
			const html = editor.getHTML();
			expect(html).toContain('<blockquote>');
			editor.destroy();
		});

		it('supports horizontal rules', () => {
			const editor = makeEditor('above\n\n---\n\nbelow');
			const html = editor.getHTML();
			expect(html).toContain('<hr>');
			editor.destroy();
		});

		it('calls onUpdate with markdown when content changes', () => {
			const el = document.createElement('div');
			let received = '';
			const editor = createEditor({
				element: el,
				content: 'initial',
				editable: true,
				onUpdate: (md) => {
					received = md;
				}
			});
			editor.commands.setContent('**updated**');
			expect(received).toContain('**updated**');
			editor.destroy();
		});

		it('accepts onFocus and onBlur callbacks without error', () => {
			const el = document.createElement('div');
			const editor = createEditor({
				element: el,
				content: '',
				editable: true,
				onFocus: () => {},
				onBlur: () => {}
			});
			// In jsdom, ProseMirror focus/blur events don't fire reliably.
			// Verify the editor was created with the callbacks wired (no error).
			expect(editor).toBeDefined();
			expect(editor.isEditable).toBe(true);
			editor.destroy();
		});
	});
});
