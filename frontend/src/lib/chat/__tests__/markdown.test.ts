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

import { describe, it, expect, beforeAll } from 'vitest';
import { renderMarkdown, escapeHtml, ensureKatexLoaded } from '../markdown';

describe('escapeHtml', () => {
	it('escapes angle brackets', () => {
		expect(escapeHtml('<script>alert("xss")</script>')).toBe(
			'&lt;script&gt;alert(&quot;xss&quot;)&lt;/script&gt;'
		);
	});

	it('escapes ampersand', () => {
		expect(escapeHtml('A & B')).toBe('A &amp; B');
	});

	it('escapes quotes', () => {
		expect(escapeHtml('it\'s a "test"')).toBe('it&#39;s a &quot;test&quot;');
	});
});

describe('paragraphs', () => {
	it('wraps plain text in p tags', () => {
		const { html } = renderMarkdown('Hello world');
		expect(html).toBe('<p>Hello world</p>');
	});

	it('splits paragraphs on empty lines', () => {
		const { html } = renderMarkdown('First\n\nSecond');
		expect(html).toContain('<p>First</p>');
		expect(html).toContain('<p>Second</p>');
	});

	it('joins consecutive lines in same paragraph', () => {
		const { html } = renderMarkdown('Line one\nLine two');
		expect(html).toBe('<p>Line one\nLine two</p>');
	});
});

describe('headings', () => {
	it('renders h1 through h6', () => {
		const input = '# H1\n## H2\n### H3\n#### H4\n##### H5\n###### H6';
		const { html } = renderMarkdown(input);
		expect(html).toContain('<h1>H1</h1>');
		expect(html).toContain('<h2>H2</h2>');
		expect(html).toContain('<h3>H3</h3>');
		expect(html).toContain('<h4>H4</h4>');
		expect(html).toContain('<h5>H5</h5>');
		expect(html).toContain('<h6>H6</h6>');
	});

	it('renders inline formatting in headings', () => {
		const { html } = renderMarkdown('## **Bold** heading');
		expect(html).toContain('<h2><strong>Bold</strong> heading</h2>');
	});
});

describe('code blocks', () => {
	it('extracts fenced code blocks', () => {
		const input = '```javascript\nconst x = 1;\n```';
		const { html, codeBlocks } = renderMarkdown(input);
		expect(codeBlocks).toHaveLength(1);
		expect(codeBlocks[0].language).toBe('javascript');
		expect(codeBlocks[0].code).toBe('const x = 1;');
		expect(html).toContain('data-code-block="0"');
	});

	it('handles code blocks without language', () => {
		const input = '```\nplain code\n```';
		const { codeBlocks } = renderMarkdown(input);
		expect(codeBlocks[0].language).toBe('');
		expect(codeBlocks[0].code).toBe('plain code');
	});

	it('handles multiple code blocks', () => {
		const input = '```js\na\n```\nText\n```py\nb\n```';
		const { codeBlocks } = renderMarkdown(input);
		expect(codeBlocks).toHaveLength(2);
		expect(codeBlocks[0].language).toBe('js');
		expect(codeBlocks[1].language).toBe('py');
	});

	it('handles unclosed code blocks', () => {
		const input = '```\ncode without close';
		const { codeBlocks } = renderMarkdown(input);
		expect(codeBlocks).toHaveLength(1);
		expect(codeBlocks[0].code).toBe('code without close');
	});
});

describe('inline formatting', () => {
	it('renders bold', () => {
		const { html } = renderMarkdown('This is **bold** text');
		expect(html).toContain('<strong>bold</strong>');
	});

	it('renders italic', () => {
		const { html } = renderMarkdown('This is *italic* text');
		expect(html).toContain('<em>italic</em>');
	});

	it('renders bold-italic', () => {
		const { html } = renderMarkdown('This is ***bold-italic*** text');
		expect(html).toContain('<strong><em>bold-italic</em></strong>');
	});

	it('renders inline code', () => {
		const { html } = renderMarkdown('Use `npm install` command');
		expect(html).toContain('<code>npm install</code>');
	});

	it('renders links with safe URLs', () => {
		const { html } = renderMarkdown('[Click here](https://example.com)');
		expect(html).toContain(
			'<a href="https://example.com" target="_blank" rel="noopener noreferrer">Click here</a>'
		);
	});

	it('strips unsafe link URLs', () => {
		const { html } = renderMarkdown('[Click](javascript:alert(1))');
		expect(html).not.toContain('href');
		expect(html).toContain('Click');
	});

	it('allows mailto links', () => {
		const { html } = renderMarkdown('[Email](mailto:test@test.com)');
		expect(html).toContain('href="mailto:test@test.com"');
	});
});

describe('blockquotes', () => {
	it('renders blockquote', () => {
		const { html } = renderMarkdown('> This is quoted');
		expect(html).toContain('<blockquote>');
		expect(html).toContain('This is quoted');
	});

	it('renders multi-line blockquote', () => {
		const { html } = renderMarkdown('> Line one\n> Line two');
		expect(html).toContain('<blockquote>');
	});
});

describe('lists', () => {
	it('renders unordered list', () => {
		const { html } = renderMarkdown('- Item one\n- Item two');
		expect(html).toContain('<ul>');
		expect(html).toContain('<li>Item one</li>');
		expect(html).toContain('<li>Item two</li>');
	});

	it('renders ordered list', () => {
		const { html } = renderMarkdown('1. First\n2. Second');
		expect(html).toContain('<ol>');
		expect(html).toContain('<li>First</li>');
		expect(html).toContain('<li>Second</li>');
	});

	it('renders list with asterisks', () => {
		const { html } = renderMarkdown('* Alpha\n* Beta');
		expect(html).toContain('<ul>');
		expect(html).toContain('<li>Alpha</li>');
	});
});

describe('horizontal rules', () => {
	it('renders hr from dashes', () => {
		const { html } = renderMarkdown('---');
		expect(html).toBe('<hr>');
	});

	it('renders hr from asterisks', () => {
		const { html } = renderMarkdown('***');
		expect(html).toBe('<hr>');
	});
});

describe('XSS protection', () => {
	it('escapes HTML in paragraphs', () => {
		const { html } = renderMarkdown('<script>alert("xss")</script>');
		expect(html).not.toContain('<script>');
		expect(html).toContain('&lt;script&gt;');
	});

	it('escapes HTML in headings', () => {
		const { html } = renderMarkdown('# <img src=x onerror=alert(1)>');
		expect(html).not.toContain('<img');
		expect(html).toContain('&lt;img');
	});

	it('escapes HTML in list items', () => {
		const { html } = renderMarkdown('- <div onclick="steal()">click</div>');
		expect(html).not.toContain('<div');
		expect(html).toContain('&lt;div');
	});

	it('escapes HTML in inline code', () => {
		const { html } = renderMarkdown('Use `<script>` tag');
		expect(html).toContain('<code>&lt;script&gt;</code>');
	});
});

describe('headings require space after #', () => {
	it('does not parse #hashtag as heading', () => {
		const { html } = renderMarkdown('#hashtag');
		expect(html).toBe('<p>#hashtag</p>');
	});

	it('does not parse ##no-space as heading', () => {
		const { html } = renderMarkdown('##no-space');
		expect(html).toBe('<p>##no-space</p>');
	});
});

describe('XSS link vectors', () => {
	it('strips data: URI links', () => {
		const { html } = renderMarkdown('[click](data:text/html,<script>alert(1)</script>)');
		expect(html).not.toContain('href');
		expect(html).toContain('click');
	});

	it('prevents attribute breakout via double-quote in URL', () => {
		const { html } = renderMarkdown('[click](https://evil.com" onclick="alert(1))');
		expect(html).toContain('&quot;');
		expect(html).not.toContain('" onclick=');
		expect(html).toContain('href="https://evil.com&quot; onclick=&quot;alert(1"');
	});

	it('handles ampersand in URLs', () => {
		const { html } = renderMarkdown('[link](https://example.com?a=1&b=2)');
		expect(html).toContain('href="https://example.com?a=1&amp;b=2"');
	});

	it('escapes label XSS in links', () => {
		const { html } = renderMarkdown('[<img onerror=alert(1)>](https://safe.com)');
		expect(html).not.toContain('<img');
		expect(html).toContain('&lt;img');
	});
});

describe('underscore does not trigger emphasis', () => {
	it('does not italicize snake_case identifiers', () => {
		const { html } = renderMarkdown('my_variable_name');
		expect(html).not.toContain('<em>');
		expect(html).toContain('my_variable_name');
	});
});

describe('blockquote with code blocks', () => {
	it('correctly indexes code blocks inside blockquotes', () => {
		const input = '```js\nouter\n```\n\n> ```py\n> inner\n> ```';
		const { html, codeBlocks } = renderMarkdown(input);
		expect(codeBlocks).toHaveLength(2);
		expect(codeBlocks[0].language).toBe('js');
		expect(codeBlocks[1].language).toBe('py');
		expect(html).toContain('data-code-block="0"');
		expect(html).toContain('data-code-block="1"');
	});
});

describe('nested lists', () => {
	it('renders nested unordered list', () => {
		const input = '- Parent\n  - Child';
		const { html } = renderMarkdown(input);
		expect(html).toContain('<ul>');
		expect(html).toContain('<li>Parent');
		expect(html).toContain('<li>Child</li>');
	});
});

describe('empty and edge cases', () => {
	it('handles empty string', () => {
		const { html, codeBlocks } = renderMarkdown('');
		expect(html).toBe('');
		expect(codeBlocks).toHaveLength(0);
	});

	it('handles only whitespace', () => {
		const { html } = renderMarkdown('   ');
		expect(html).toBe('');
	});

	it('handles mixed content', () => {
		const input = '# Title\n\nSome **text** with `code`.\n\n```js\nlet x;\n```\n\n- Item';
		const { html, codeBlocks } = renderMarkdown(input);
		expect(html).toContain('<h1>Title</h1>');
		expect(html).toContain('<strong>text</strong>');
		expect(html).toContain('<code>code</code>');
		expect(codeBlocks).toHaveLength(1);
		expect(html).toContain('<li>Item</li>');
	});

	it('handles empty heading', () => {
		const { html } = renderMarkdown('# ');
		expect(html).toContain('<h1></h1>');
	});

	it('treats bare > as blockquote', () => {
		const { html } = renderMarkdown('>\n> text');
		expect(html).toContain('<blockquote>');
	});
});

describe('tables', () => {
	it('renders a basic GFM table', () => {
		const md = '| Name | Age |\n| --- | --- |\n| Alice | 30 |\n| Bob | 25 |';
		const { html } = renderMarkdown(md);
		expect(html).toContain('<table>');
		expect(html).toContain('<th>Name</th>');
		expect(html).toContain('<th>Age</th>');
		expect(html).toContain('<td>Alice</td>');
		expect(html).toContain('<td>30</td>');
		expect(html).toContain('<td>Bob</td>');
		expect(html).toContain('<td>25</td>');
	});

	it('handles alignment markers', () => {
		const md = '| Left | Center | Right |\n| :--- | :---: | ---: |\n| a | b | c |';
		const { html } = renderMarkdown(md);
		expect(html).toContain('<th>Left</th>');
		expect(html).toContain('<th style="text-align: center">Center</th>');
		expect(html).toContain('<th style="text-align: right">Right</th>');
		expect(html).toContain('<td>a</td>');
		expect(html).toContain('<td style="text-align: center">b</td>');
		expect(html).toContain('<td style="text-align: right">c</td>');
	});

	it('supports inline formatting in cells', () => {
		const md = '| Col |\n| --- |\n| **bold** and *italic* |';
		const { html } = renderMarkdown(md);
		expect(html).toContain('<strong>bold</strong>');
		expect(html).toContain('<em>italic</em>');
	});

	it('escapes HTML in table cells', () => {
		const md = '| Col |\n| --- |\n| <script>alert("xss")</script> |';
		const { html } = renderMarkdown(md);
		expect(html).not.toContain('<script>');
		expect(html).toContain('&lt;script&gt;');
	});

	it('handles table without leading/trailing pipes', () => {
		const md = 'A | B\n--- | ---\n1 | 2';
		const { html } = renderMarkdown(md);
		expect(html).toContain('<th>A</th>');
		expect(html).toContain('<td>1</td>');
	});

	it('handles table followed by paragraph', () => {
		const md = '| A |\n| --- |\n| 1 |\n\nSome text after.';
		const { html } = renderMarkdown(md);
		expect(html).toContain('<table>');
		expect(html).toContain('<p>Some text after.</p>');
	});

	it('handles missing cells in body row', () => {
		const md = '| A | B | C |\n| --- | --- | --- |\n| 1 |';
		const { html } = renderMarkdown(md);
		expect(html).toContain('<td>1</td>');
		// Missing cells should render as empty
		const tdCount = (html.match(/<td/g) || []).length;
		expect(tdCount).toBe(3);
	});

	it('handles single-column table', () => {
		const md = '| Col |\n| --- |\n| value |';
		const { html } = renderMarkdown(md);
		expect(html).toContain('<th>Col</th>');
		expect(html).toContain('<td>value</td>');
	});
});

it('renders only well-formed document citation paths as local links', () => {
	const path = `/api/corpora/citations/example.${'a'.repeat(43)}`;
	expect(renderMarkdown(`[Document source](${path})`).html).toContain(`href="${path}"`);
	expect(
		renderMarkdown('[Document source](/api/corpora/citations/example.invalid)').html
	).not.toContain('href=');
});

describe('citation markers', () => {
	it('keeps ordinary references and unmatched numbers literal', () => {
		const text = '[1] [42] array[0] items[12] See section [3].';
		expect(renderMarkdown(text).html).toContain(text);
		const html = renderMarkdown(text, new Set([1, 12])).html;
		expect(html.match(/citation-marker/g)).toHaveLength(1);
		expect(html).toContain('data-citation="1"');
		expect(html).toContain('items[12]');
	});
	it('protects code, math and numeric link labels even with matching sources', () => {
		const text = '`[1]` $a[1]$ [1](https://example.com)\n\n```js\n[1]\n```';
		const parsed = renderMarkdown(text, new Set([1]));
		expect(parsed.html).not.toContain('citation-marker');
		expect(parsed.html).toContain('href="https://example.com"');
		expect(parsed.codeBlocks[0].code).toContain('[1]');
	});
	it('keeps attribution through quotes, tables and nested lists', () => {
		const html = renderMarkdown(
			'> See [3].\n\n- One [3]\n  - Two [3]\n\n| A | B |\n| --- | --- |\n| X | [3] |',
			new Set([3])
		).html;
		expect(html.match(/data-citation="3"/g)).toHaveLength(4);
	});
});

describe('math rendering', () => {
	// Load KaTeX before math tests
	beforeAll(async () => {
		await ensureKatexLoaded();
	});

	describe('block math ($$)', () => {
		it('renders block math between $$ delimiters', () => {
			const input = '$$\nx^2 + y^2 = z^2\n$$';
			const { html } = renderMarkdown(input);
			expect(html).toContain('math-block');
			expect(html).toContain('katex');
		});

		it('renders multi-line block math', () => {
			const input = '$$\n\\frac{a}{b}\n+\n\\frac{c}{d}\n$$';
			const { html } = renderMarkdown(input);
			expect(html).toContain('math-block');
			expect(html).toContain('katex');
		});

		it('handles unclosed block math gracefully', () => {
			const input = '$$\nx^2';
			const { html } = renderMarkdown(input);
			expect(html).toContain('math-block');
		});

		it('block math does not break surrounding content', () => {
			const input = 'Before\n\n$$\nE = mc^2\n$$\n\nAfter';
			const { html } = renderMarkdown(input);
			expect(html).toContain('<p>Before</p>');
			expect(html).toContain('<p>After</p>');
			expect(html).toContain('math-block');
		});
	});

	describe('inline math ($)', () => {
		it('renders inline math with single $ delimiters', () => {
			const input = 'The formula $x^2$ is quadratic.';
			const { html } = renderMarkdown(input);
			expect(html).toContain('katex');
		});

		it('does not match dollar amounts like $100', () => {
			const input = 'It costs $100 and $200.';
			const { html } = renderMarkdown(input);
			expect(html).not.toContain('katex');
		});

		it('does not match empty $ delimiters', () => {
			const input = 'Price is $ $';
			const { html } = renderMarkdown(input);
			expect(html).not.toContain('katex');
		});

		it('renders multiple inline math expressions', () => {
			const input = 'Given $a$ and $b$, compute $a+b$.';
			const { html } = renderMarkdown(input);
			const katexCount = (html.match(/katex/g) || []).length;
			expect(katexCount).toBeGreaterThanOrEqual(3);
		});

		it('does not interfere with code spans', () => {
			const input = 'Use `$variable` in code';
			const { html } = renderMarkdown(input);
			expect(html).toContain('<code>$variable</code>');
		});
	});

	describe('math fallback', () => {
		it('block math contains the source latex', () => {
			const input = '$$\nE = mc^2\n$$';
			const { html } = renderMarkdown(input);
			// Whether KaTeX renders it or falls back, the content should be present
			expect(html).toContain('E');
			expect(html).toContain('mc');
		});
	});

	describe('strikethrough', () => {
		it('renders ~~text~~ as <del>', () => {
			const { html } = renderMarkdown('This is ~~deleted~~ text');
			expect(html).toContain('<del>deleted</del>');
		});

		it('handles strikethrough with bold', () => {
			const { html } = renderMarkdown('~~**bold deleted**~~');
			expect(html).toContain('<del>');
			expect(html).toContain('<strong>');
		});
	});
});

describe('inline token safety (R3-09)', () => {
	it('formatting does not corrupt URLs in links', () => {
		// Mandatory regression case from R3-09: multiple links in sequence.
		// Note: backtick in a link label creates a code span that takes priority
		// over the link regex, preventing link recognition — this is expected.
		const { html } = renderMarkdown('[A](https://a.example) [B](https://b.example) **bold** text');
		expect(html).toContain('href="https://a.example"');
		expect(html).toContain('href="https://b.example"');
		expect(html).toContain('>A</a>');
		expect(html).toContain('>B</a>');
		// Bold formatting must not corrupt link URLs
		expect(html).toContain('<strong>bold</strong>');
		expect(html).not.toMatch(/href="[^"]*<strong>/);
	});

	it('bold spans across link tokens (R4-10)', () => {
		const { html } = renderMarkdown('**before [link](https://url.example) after**');
		// Bold wraps around the link — <a> is nested inside <strong>
		expect(html).toContain('href="https://url.example"');
		expect(html).toContain('<strong>');
		expect(html).toMatch(/<strong>before /);
		expect(html).toMatch(/ after<\/strong>/);
		// URL must not contain formatting tags
		expect(html).not.toMatch(/href="[^"]*<strong>/);
	});

	it('formatting in code spans is not processed', () => {
		const { html } = renderMarkdown('text `**not bold**` more');
		expect(html).toContain('<code>**not bold**</code>');
		expect(html).not.toMatch(/<code>.*<strong>/);
	});

	it('code span inside link label takes priority', () => {
		// Code spans have higher priority than links — a backtick inside a
		// link label creates a code span that prevents link recognition.
		const { html } = renderMarkdown('[see `fn()`](https://doc.example)');
		expect(html).toContain('<code>fn()</code>');
	});

	it('emphasis and links together preserve URL integrity', () => {
		const { html } = renderMarkdown('*italic* then [link](https://x.example/path?a=1&b=2)');
		expect(html).toContain('<em>italic</em>');
		expect(html).toContain('href="https://x.example/path?a=1&amp;b=2"');
	});

	it('citation markers do not appear inside code spans', () => {
		const { html } = renderMarkdown('See `array[1]` for details [2]', new Set([1, 2]));
		// [1] inside code should NOT become a citation
		expect(html).toContain('<code>array[1]</code>');
		// [2] outside code SHOULD become a citation
		expect(html).toContain('data-citation="2"');
	});

	it('entities in text segments are not corrupted', () => {
		const { html } = renderMarkdown('A & B **bold** C');
		expect(html).toContain('A &amp; B');
		expect(html).toContain('<strong>bold</strong>');
	});

	it('italic spans across link tokens (R4-10)', () => {
		const { html } = renderMarkdown('*italic [link](https://x.example) text*');
		expect(html).toContain('<em>italic ');
		expect(html).toContain('href="https://x.example"');
		expect(html).toMatch(/ text<\/em>/);
	});

	it('strikethrough spans across link tokens (R4-10)', () => {
		const { html } = renderMarkdown('~~deleted [link](https://x.example) text~~');
		expect(html).toContain('<del>deleted ');
		expect(html).toContain('href="https://x.example"');
		expect(html).toMatch(/ text<\/del>/);
	});

	it('bold-italic spans across link tokens (R4-10)', () => {
		const { html } = renderMarkdown('***bold-italic [link](https://x.example) text***');
		expect(html).toContain('<strong><em>bold-italic ');
		expect(html).toContain('href="https://x.example"');
		expect(html).toMatch(/ text<\/em><\/strong>/);
	});
});

describe('escaped delimiters', () => {
	it('backslash-escaped asterisks are literal', () => {
		const { html } = renderMarkdown('\\*not italic\\*');
		expect(html).not.toContain('<em>');
		expect(html).toContain('*not italic*');
	});

	it('backslash-escaped double asterisks are literal', () => {
		const { html } = renderMarkdown('\\**not bold\\**');
		expect(html).not.toContain('<strong>');
		expect(html).toContain('**not bold**');
	});

	it('backslash-escaped strikethrough is literal', () => {
		const { html } = renderMarkdown('\\~~not deleted\\~~');
		expect(html).not.toContain('<del>');
		expect(html).toContain('~~not deleted~~');
	});

	it('double backslash + asterisk = literal backslash + italic', () => {
		const { html } = renderMarkdown('\\\\*italic*');
		expect(html).toContain('\\');
		expect(html).toContain('<em>italic</em>');
	});

	it('escaped dollar sign is literal', () => {
		const { html } = renderMarkdown('Price is \\$100');
		expect(html).toContain('$100');
		expect(html).not.toContain('katex');
	});

	it('escaped math delimiters are literal', () => {
		const { html } = renderMarkdown('\\$x^2\\$ is not math');
		expect(html).not.toContain('katex');
		expect(html).toContain('$x^2$');
	});

	it('double backslash before math delimiter = literal backslash + math', async () => {
		await ensureKatexLoaded();
		const { html } = renderMarkdown('\\\\$x^2$');
		expect(html).toContain('\\');
		expect(html).toContain('katex');
	});

	it('escaped dollar does not consume subsequent valid math token', async () => {
		await ensureKatexLoaded();
		const { html } = renderMarkdown('\\$5 and $x$');
		// \$5 — escaped, rendered as literal $5
		expect(html).toContain('$5');
		// $x$ — valid math, must be tokenized (not consumed by the skipped match)
		expect(html).toContain('katex');
	});

	it('unescaped formatting after escaped delimiter works', () => {
		const { html } = renderMarkdown('\\*literal* **bold**');
		expect(html).toContain('<strong>bold</strong>');
	});
});

describe('delimiter matching correctness', () => {
	it('bold inside italic', () => {
		const { html } = renderMarkdown('*italic **bold** end*');
		expect(html).toContain('<em>');
		expect(html).toContain('<strong>bold</strong>');
	});

	it('italic inside bold', () => {
		const { html } = renderMarkdown('**bold *italic* end**');
		expect(html).toContain('<strong>');
		expect(html).toContain('<em>italic</em>');
	});

	it('no overlapping tags from mismatched lengths', () => {
		// ***text** — 3 open, 2 close: should NOT produce overlapping tags
		const { html } = renderMarkdown('***text**');
		const strongOpens = (html.match(/<strong>/g) || []).length;
		const strongCloses = (html.match(/<\/strong>/g) || []).length;
		expect(strongOpens).toBe(strongCloses);
		const emOpens = (html.match(/<em>/g) || []).length;
		const emCloses = (html.match(/<\/em>/g) || []).length;
		expect(emOpens).toBe(emCloses);
	});

	it('multiple independent formatting runs', () => {
		const { html } = renderMarkdown('**a** *b* ~~c~~ **d**');
		expect(html).toContain('<strong>a</strong>');
		expect(html).toContain('<em>b</em>');
		expect(html).toContain('<del>c</del>');
		expect(html).toContain('<strong>d</strong>');
	});
});

describe('delimiter matching performance', () => {
	it('scales linearly with unmatched openers', () => {
		// Generate inputs with increasing counts of unmatched * delimiters.
		// If the algorithm is O(n²), time ratio T(large)/T(small) ≈ (large/small)².
		// If O(n), ratio ≈ large/small.
		const small = 1000;
		const large = 5000;
		const buildInput = (n: number) => Array.from({ length: n }, (_, i) => `*word${i}`).join(' ');

		const inputSmall = buildInput(small);
		const inputLarge = buildInput(large);

		// Warmup
		renderMarkdown(inputSmall);
		renderMarkdown(inputLarge);

		const t0 = performance.now();
		renderMarkdown(inputSmall);
		const tSmall = performance.now() - t0;

		const t1 = performance.now();
		renderMarkdown(inputLarge);
		const tLarge = performance.now() - t1;

		// Linear: ratio ≈ 5. Quadratic: ratio ≈ 25. Allow generous margin.
		// Guard against near-zero timing by requiring tSmall > 0.
		const ratio = tSmall > 0.01 ? tLarge / tSmall : tLarge;
		expect(ratio).toBeLessThan(15);
	});

	it('scales linearly with matched pairs', () => {
		const small = 500;
		const large = 2500;
		const buildInput = (n: number) => Array.from({ length: n }, (_, i) => `*word${i}*`).join(' ');

		const inputSmall = buildInput(small);
		const inputLarge = buildInput(large);

		// Warmup
		renderMarkdown(inputSmall);
		renderMarkdown(inputLarge);

		const t0 = performance.now();
		renderMarkdown(inputSmall);
		const tSmall = performance.now() - t0;

		const t1 = performance.now();
		renderMarkdown(inputLarge);
		const tLarge = performance.now() - t1;

		const ratio = tSmall > 0.01 ? tLarge / tSmall : tLarge;
		expect(ratio).toBeLessThan(15);
	});
});

describe('delimiter pairing and flanking (R4-10)', () => {
	it('literal asterisk in arithmetic is not emphasis', () => {
		const { html } = renderMarkdown('2 * 3');
		expect(html).not.toContain('<em>');
		expect(html).toContain('2 * 3');
	});

	it('unclosed bold delimiter is literal text', () => {
		const { html } = renderMarkdown('**unfinished');
		expect(html).not.toContain('<strong>');
		expect(html).toContain('**unfinished');
	});

	it('unclosed italic delimiter is literal text', () => {
		const { html } = renderMarkdown('*unfinished');
		expect(html).not.toContain('<em>');
		expect(html).toContain('*unfinished');
	});

	it('unclosed strikethrough delimiter is literal text', () => {
		const { html } = renderMarkdown('~~unfinished');
		expect(html).not.toContain('<del>');
		expect(html).toContain('~~unfinished');
	});

	it('math expression protected from formatting tokenizer', async () => {
		await ensureKatexLoaded();
		const { html } = renderMarkdown('$a*b$');
		expect(html).not.toContain('<em>');
		expect(html).toContain('katex');
	});

	it('math with multiple asterisks is not split', async () => {
		await ensureKatexLoaded();
		const { html } = renderMarkdown('$a**b**c$');
		expect(html).not.toContain('<strong>');
		expect(html).toContain('katex');
	});

	it('mixed closed and unclosed delimiters', () => {
		const { html } = renderMarkdown('**bold** then **unclosed');
		expect(html).toContain('<strong>bold</strong>');
		expect(html).toContain('**unclosed');
		// Ensure the unclosed ** doesn't create a stray <strong>
		const strongOpens = (html.match(/<strong>/g) || []).length;
		const strongCloses = (html.match(/<\/strong>/g) || []).length;
		expect(strongOpens).toBe(strongCloses);
	});

	it('asterisk surrounded by spaces is literal', () => {
		const { html } = renderMarkdown('a * b * c');
		expect(html).not.toContain('<em>');
		expect(html).toContain('a * b * c');
	});

	it('properly paired bold inside italic', () => {
		const { html } = renderMarkdown('*italic **bold** text*');
		expect(html).toContain('<em>');
		expect(html).toContain('<strong>bold</strong>');
	});

	it('no overlapping tags from ambiguous delimiters', () => {
		// All strong tags must be properly nested (DOMPurify would fix
		// overlapping, but we should not produce them in the first place).
		const { html } = renderMarkdown('**x** y **z**');
		const strongOpens = (html.match(/<strong>/g) || []).length;
		const strongCloses = (html.match(/<\/strong>/g) || []).length;
		expect(strongOpens).toBe(strongCloses);
	});
});

it('keeps visual fences pending up to the matching delimiter and preserves exact source order', () => {
	const source = [
		'Text',
		'````mermaid',
		'A-->B',
		'```',
		'````',
		'~~~chart',
		'{}',
		'~~~',
		'```js',
		'0',
		'```'
	].join('\r\n');
	const blocks = renderMarkdown(source).codeBlocks;
	expect(blocks.map((b) => [b.visual, b.closed, b.line])).toEqual([
		['mermaid', true, 1],
		['chart', true, 5],
		[undefined, true, 8]
	]);
	expect(blocks[0].code).toBe('A-->B\n```');
	for (const suffix of ['', '`', '``', '```x', '~~~']) {
		expect(renderMarkdown('```chart\n{}\n' + suffix).codeBlocks[0].closed).toBe(false);
	}
});

describe('prices and equations in the same message', () => {
	it.each([
		'$5, $5.99, $1,000, $75 000',
		'$120–$260',
		'от $100 до $200',
		'$100 и $ 200',
		'120 тыс. $, то есть на 140 тыс. $',
		'**$75 000** и **$ 200**',
		'- $5 и $ 50',
		'| A | B |\n|---|---|\n| $5 | $ 200 |',
		'`$x$` и $ 50',
		'```text\n$5 $x$\n```'
	])('keeps %s literal while streaming', async (input) => {
		await ensureKatexLoaded();
		for (let end = 1; end <= input.length; end++)
			expect(renderMarkdown(input.slice(0, end)).html).not.toMatch(
				/class="(?:katex|math-fallback)/
			);
	});
	it.each(['x', 'x^2 + y^2', 'E = mc^2', '2 + 2 = 4'])(
		'keeps %s next to prices',
		async (formula) => {
			await ensureKatexLoaded();
			const input = '$5.99 и $' + formula + '$ за $ 200';
			const { html } = renderMarkdown(input);
			expect(html).toContain('$5.99 и ');
			expect(html).toContain('katex');
			expect(html).toContain(' за $ 200');
		}
	);
});
