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
import { highlightSnippet } from '../types.ts';

describe('highlightSnippet', () => {
	it('returns escaped text when query is empty', () => {
		expect(highlightSnippet('hello world', '')).toBe('hello world');
	});

	it('returns escaped text when query is whitespace only', () => {
		expect(highlightSnippet('hello world', '   ')).toBe('hello world');
	});

	it('returns empty string for empty snippet', () => {
		expect(highlightSnippet('', 'test')).toBe('');
	});

	it('wraps single matching term with mark tags', () => {
		expect(highlightSnippet('hello world', 'world')).toBe('hello <mark>world</mark>');
	});

	it('wraps multiple matching terms', () => {
		expect(highlightSnippet('hello world foo', 'hello foo')).toBe(
			'<mark>hello</mark> world <mark>foo</mark>'
		);
	});

	it('is case insensitive', () => {
		expect(highlightSnippet('Hello World', 'hello')).toBe('<mark>Hello</mark> World');
	});

	it('escapes HTML entities in snippet before highlighting', () => {
		expect(highlightSnippet('<script>alert("xss")</script>', 'alert')).toBe(
			'&lt;script&gt;<mark>alert</mark>(&quot;xss&quot;)&lt;/script&gt;'
		);
	});

	it('ignores single-character terms', () => {
		expect(highlightSnippet('a big cat', 'a cat')).toBe('a big <mark>cat</mark>');
	});

	it('escapes regex special characters in terms', () => {
		expect(highlightSnippet('file.txt is here', 'file.txt')).toBe('<mark>file.txt</mark> is here');
	});

	it('handles snippet with ellipsis from backend', () => {
		const snippet = '\u2026some content with keyword here\u2026';
		const result = highlightSnippet(snippet, 'keyword');
		expect(result).toContain('<mark>keyword</mark>');
		expect(result).toContain('\u2026');
	});

	it('handles null snippet gracefully', () => {
		expect(highlightSnippet(null as unknown as string, 'test')).toBe('');
	});

	it('highlights all occurrences of a term', () => {
		expect(highlightSnippet('foo bar foo baz foo', 'foo')).toBe(
			'<mark>foo</mark> bar <mark>foo</mark> baz <mark>foo</mark>'
		);
	});
});
