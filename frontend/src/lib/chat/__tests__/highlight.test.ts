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
	escapeRegExp,
	countTextMatches,
	countHtmlTextMatches,
	highlightHtmlText,
	highlightCode,
	MIN_QUERY_LENGTH
} from '../highlight';

describe('MIN_QUERY_LENGTH', () => {
	it('is exported and equals 2', () => {
		expect(MIN_QUERY_LENGTH).toBe(2);
	});
});

describe('escapeRegExp', () => {
	it('escapes special regex characters', () => {
		expect(escapeRegExp('a.b*c+d')).toBe('a\\.b\\*c\\+d');
	});

	it('escapes brackets and parentheses', () => {
		expect(escapeRegExp('(a)[b]{c}')).toBe('\\(a\\)\\[b\\]\\{c\\}');
	});

	it('returns plain string unchanged', () => {
		expect(escapeRegExp('hello')).toBe('hello');
	});
});

describe('countTextMatches', () => {
	it('returns 0 for empty query', () => {
		expect(countTextMatches('hello world', '')).toBe(0);
	});

	it('returns 0 for query shorter than 2 characters', () => {
		expect(countTextMatches('hello world', 'h')).toBe(0);
	});

	it('returns 0 for empty text', () => {
		expect(countTextMatches('', 'hello')).toBe(0);
	});

	it('counts single match', () => {
		expect(countTextMatches('hello world', 'hello')).toBe(1);
	});

	it('counts multiple matches', () => {
		expect(countTextMatches('ab ab ab', 'ab')).toBe(3);
	});

	it('is case-insensitive', () => {
		expect(countTextMatches('Hello HELLO hello', 'hello')).toBe(3);
	});

	it('handles regex special characters in query', () => {
		expect(countTextMatches('price is $10.00', '$10')).toBe(1);
	});

	it('returns 0 when no matches', () => {
		expect(countTextMatches('hello world', 'xyz')).toBe(0);
	});
});

describe('highlightHtmlText', () => {
	it('returns unchanged html for empty query', () => {
		const { html, matchCount } = highlightHtmlText('<p>hello</p>', '', 0, -1);
		expect(html).toBe('<p>hello</p>');
		expect(matchCount).toBe(0);
	});

	it('returns unchanged html for short query', () => {
		const { html, matchCount } = highlightHtmlText('<p>hello</p>', 'h', 0, -1);
		expect(html).toBe('<p>hello</p>');
		expect(matchCount).toBe(0);
	});

	it('highlights text outside tags', () => {
		const { html, matchCount } = highlightHtmlText('<p>hello world</p>', 'hello', 0, -1);
		expect(html).toContain('<mark class="chat-search-match"');
		expect(html).toContain('data-match-global="0"');
		expect(html).toContain('>hello</mark>');
		expect(matchCount).toBe(1);
	});

	it('does not highlight inside HTML tags', () => {
		const { html } = highlightHtmlText('<a href="hello">click</a>', 'hello', 0, -1);
		expect(html).toBe('<a href="hello">click</a>');
	});

	it('highlights case-insensitively', () => {
		const { html, matchCount } = highlightHtmlText('<p>Hello HELLO</p>', 'hello', 0, -1);
		expect(matchCount).toBe(2);
		expect(html).toContain('data-match-global="0"');
		expect(html).toContain('data-match-global="1"');
	});

	it('marks active match with active class', () => {
		const { html } = highlightHtmlText('<p>hello hello</p>', 'hello', 0, 1);
		expect(html).toContain('class="chat-search-match" data-match-global="0"');
		expect(html).toContain(
			'class="chat-search-match chat-search-match-active" data-match-global="1"'
		);
	});

	it('uses globalStartIndex for match numbering', () => {
		const { html, matchCount } = highlightHtmlText('<p>hello</p>', 'hello', 5, -1);
		expect(html).toContain('data-match-global="5"');
		expect(matchCount).toBe(1);
	});

	it('handles multiple segments with tags', () => {
		const { html, matchCount } = highlightHtmlText(
			'<p>first hello</p><p>second hello</p>',
			'hello',
			0,
			-1
		);
		expect(matchCount).toBe(2);
		expect(html).toContain('data-match-global="0"');
		expect(html).toContain('data-match-global="1"');
	});

	it('handles regex special characters in query', () => {
		const { html, matchCount } = highlightHtmlText('<p>price $10.00</p>', '$10', 0, -1);
		expect(matchCount).toBe(1);
		expect(html).toContain('>$10</mark>');
	});

	it('HTML-escapes match text to prevent XSS', () => {
		// DOMParser decodes &lt; to <, so we search for the decoded text.
		// DOM serialization re-encodes it safely in the output.
		const input = '<p>&lt;img onerror=alert(1)&gt; test</p>';
		const { html } = highlightHtmlText(input, '<img', 0, -1);
		expect(html).toContain('&lt;img</mark>');
		expect(html).not.toContain('<img onerror');
	});

	it('does not match entity source text in decoded content', () => {
		// DOMParser decodes &amp; to &. Searching for literal "am" finds
		// no match because the decoded text is "hello & world".
		const { html, matchCount } = highlightHtmlText('<p>hello &amp; world</p>', 'am', 0, -1);
		expect(matchCount).toBe(0);
		expect(html).toContain('&amp;');
		expect(html).not.toContain('<mark');
	});

	it('matches decoded entity characters', () => {
		// With DOM-based processing, search operates on decoded visible text.
		// &amp; decodes to &, so searching for "& w" finds it.
		const { html, matchCount } = highlightHtmlText('<p>hello &amp; world</p>', '& w', 0, -1);
		expect(matchCount).toBe(1);
		expect(html).toContain('<mark');
	});

	it('does not count cross-tag boundary matches', () => {
		const { matchCount } = highlightHtmlText('<p>hel<strong>lo</strong> world</p>', 'hello', 0, -1);
		expect(matchCount).toBe(0);
	});
});

describe('countHtmlTextMatches', () => {
	it('returns 0 for empty query', () => {
		expect(countHtmlTextMatches('<p>hello</p>', '')).toBe(0);
	});

	it('returns 0 for short query', () => {
		expect(countHtmlTextMatches('<p>hello</p>', 'h')).toBe(0);
	});

	it('counts matches in text outside tags', () => {
		expect(countHtmlTextMatches('<p>hello world hello</p>', 'hello')).toBe(2);
	});

	it('does not count matches inside tag attributes', () => {
		expect(countHtmlTextMatches('<a href="hello">click</a>', 'hello')).toBe(0);
	});

	it('does not count cross-tag boundary matches', () => {
		expect(countHtmlTextMatches('<p>hel<strong>lo</strong></p>', 'hello')).toBe(0);
	});

	it('does not match entity source text in decoded content', () => {
		// &amp; decodes to &, so "am" does not appear in visible text
		expect(countHtmlTextMatches('<p>test &amp; foo</p>', 'am')).toBe(0);
	});

	it('matches decoded entity characters', () => {
		// &amp; decodes to &, so searching for "& f" finds it
		expect(countHtmlTextMatches('<p>test &amp; foo</p>', '& f')).toBe(1);
	});

	it('matches text across multiple tag segments', () => {
		expect(countHtmlTextMatches('<p>hello</p><p>hello again</p>', 'hello')).toBe(2);
	});
});

describe('highlightCode', () => {
	it('returns single segment for empty query', () => {
		const { segments, matchCount } = highlightCode('const x = 1;', '', 0, -1);
		expect(segments).toHaveLength(1);
		expect(segments[0].text).toBe('const x = 1;');
		expect(segments[0].isMatch).toBe(false);
		expect(matchCount).toBe(0);
	});

	it('returns single segment for short query', () => {
		const { segments, matchCount } = highlightCode('const x = 1;', 'c', 0, -1);
		expect(segments).toHaveLength(1);
		expect(matchCount).toBe(0);
	});

	it('splits code into match and non-match segments', () => {
		const { segments, matchCount } = highlightCode('hello world hello', 'hello', 0, -1);
		expect(matchCount).toBe(2);
		expect(segments).toHaveLength(3);
		expect(segments[0].isMatch).toBe(true);
		expect(segments[0].text).toBe('hello');
		expect(segments[1].isMatch).toBe(false);
		expect(segments[1].text).toBe(' world ');
		expect(segments[2].isMatch).toBe(true);
		expect(segments[2].text).toBe('hello');
	});

	it('marks active segment', () => {
		const { segments } = highlightCode('hello world hello', 'hello', 0, 1);
		expect(segments[0].isActive).toBe(false);
		expect(segments[2].isActive).toBe(true);
	});

	it('uses globalStartIndex', () => {
		const { segments } = highlightCode('hello', 'hello', 10, -1);
		expect(segments[0].globalIndex).toBe(10);
	});

	it('is case-insensitive', () => {
		const { matchCount } = highlightCode('Hello HELLO hello', 'hello', 0, -1);
		expect(matchCount).toBe(3);
	});

	it('handles no matches', () => {
		const { segments, matchCount } = highlightCode('const x = 1;', 'xyz', 0, -1);
		expect(matchCount).toBe(0);
		expect(segments).toHaveLength(1);
		expect(segments[0].text).toBe('const x = 1;');
	});

	it('handles regex special characters', () => {
		const { matchCount } = highlightCode('a.b c.d', 'a.b', 0, -1);
		expect(matchCount).toBe(1);
	});

	it('handles match at end of code', () => {
		const { segments, matchCount } = highlightCode('prefix hello', 'hello', 0, -1);
		expect(matchCount).toBe(1);
		expect(segments).toHaveLength(2);
		expect(segments[0].text).toBe('prefix ');
		expect(segments[1].text).toBe('hello');
	});

	it('handles match at start of code', () => {
		const { segments, matchCount } = highlightCode('hello suffix', 'hello', 0, -1);
		expect(matchCount).toBe(1);
		expect(segments).toHaveLength(2);
		expect(segments[0].text).toBe('hello');
		expect(segments[1].text).toBe(' suffix');
	});

	it('handles entire code being a match', () => {
		const { segments, matchCount } = highlightCode('hello', 'hello', 0, -1);
		expect(matchCount).toBe(1);
		expect(segments).toHaveLength(1);
		expect(segments[0].isMatch).toBe(true);
	});
});

describe('XSS safety', () => {
	/** Parse HTML fragment into a DOM document for structural assertions. */
	function parseHtml(html: string): Document {
		return new DOMParser().parseFromString(html, 'text/html');
	}

	it('malicious query string does not break out of mark attributes', () => {
		// The malicious string must actually appear in the text AND be used as the query
		// to verify that query content never enters attribute values.
		const malicious = '" onmouseover="alert(1)';
		const html = `<p>prefix ${malicious} suffix</p>`;
		const { html: result, matchCount } = highlightHtmlText(html, malicious, 0, -1);
		expect(matchCount).toBe(1);
		const doc = parseHtml(result);
		expect(doc.querySelector('mark')).not.toBeNull();
		// No event handler attribute should appear on any mark element.
		const marks = doc.querySelectorAll('mark');
		for (const mark of marks) {
			expect(mark.getAttribute('onmouseover')).toBeNull();
		}
	});

	it('query string only selects text runs, never enters markup', () => {
		const html = '<p>test &amp; value</p>';
		const { html: result } = highlightHtmlText(html, 'test', 0, 0);
		const doc = parseHtml(result);
		const mark = doc.querySelector('mark');
		expect(mark).not.toBeNull();
		expect(mark!.textContent).toBe('test');
		expect(result).not.toContain('class="test"');
	});

	it('script-like text in content is safely serialized', () => {
		const html = '<p>&lt;script&gt;alert(1)&lt;/script&gt;</p>';
		const { html: result } = highlightHtmlText(html, 'alert', 0, -1);
		const doc = parseHtml(result);
		expect(doc.querySelector('mark')).not.toBeNull();
		// DOM-based assertion: no script elements should exist in the parsed output.
		expect(doc.querySelector('script')).toBeNull();
		// The highlight text is preserved.
		expect(doc.querySelector('mark')!.textContent).toContain('alert');
	});
});
