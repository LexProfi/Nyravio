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

import type { KatexOptions } from 'katex';
import DOMPurify from 'dompurify';

const SAFE_URL_RE = /^(?:https?:\/\/|mailto:)/i;

let katexModule: typeof import('katex') | null = null;
let katexLoadFailed = false;

async function loadKatex(): Promise<typeof import('katex') | null> {
	if (katexModule) return katexModule;
	if (katexLoadFailed) return null;
	try {
		const [mod] = await Promise.all([import('katex'), import('katex/dist/katex.min.css')]);
		katexModule = mod;
		return katexModule;
	} catch {
		katexLoadFailed = true;
		return null;
	}
}

function renderKatexSync(latex: string, displayMode: boolean): string | null {
	if (!katexModule) return null;
	try {
		return katexModule.default.renderToString(latex, {
			displayMode,
			throwOnError: false,
			strict: false
		} satisfies KatexOptions);
	} catch {
		return null;
	}
}

export function ensureKatexLoaded(): Promise<boolean> {
	return loadKatex().then((m) => m !== null);
}

export function escapeHtml(text: string): string {
	return text
		.replace(/&/g, '&amp;')
		.replace(/</g, '&lt;')
		.replace(/>/g, '&gt;')
		.replace(/"/g, '&quot;')
		.replace(/'/g, '&#39;');
}

function escapeAttr(value: string): string {
	return value.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

function renderInlineMath(text: string): string {
	// Match $...$ but not $$, not preceded by \, not $123 (currency), and content must have non-space chars
	return text.replace(/(?<!\$|\\)\$(?!\$)([^\n$]+?)\$(?!\d)/g, (_match: string, latex: string) => {
		if (!latex.trim()) return _match;
		const rendered = renderKatexSync(latex, false);
		if (rendered) return rendered;
		return `<code class="math-fallback">${escapeHtml(latex)}</code>`;
	});
}

/**
 * Escapes HTML and applies citations and inline math to a plain text
 * chunk (text between formatting markers). Never receives raw markdown
 * markers or structural token HTML.
 */
function formatPlainText(raw: string): string {
	let s = escapeHtml(raw);
	s = s.replace(/\[(\d{1,2})\](?!\()/g, '<sup class="citation-marker" data-citation="$1">$1</sup>');
	s = renderInlineMath(s);
	return s;
}

function renderInline(text: string): string {
	// Phase 1: Tokenize code spans (highest priority).
	// Sorted by start position due to left-to-right regex exec order.
	// This array is immutable after construction — the binary search in
	// phase 2 relies on the sort invariant holding.
	const codeTokens: ReadonlyArray<{ start: number; end: number; html: string }> = (() => {
		const result: Array<{ start: number; end: number; html: string }> = [];
		const codeRe = /`([^`]+)`/g;
		let m: RegExpExecArray | null;
		while ((m = codeRe.exec(text)) !== null) {
			result.push({
				start: m.index,
				end: m.index + m[0].length,
				html: `<code>${escapeHtml(m[1])}</code>`
			});
		}
		return result;
	})();

	// Phase 2: Tokenize links, checking overlap against sorted code tokens only.
	function overlapsCodeToken(start: number, end: number): boolean {
		let lo = 0;
		let hi = codeTokens.length - 1;
		while (lo <= hi) {
			const mid = (lo + hi) >>> 1;
			const t = codeTokens[mid];
			if (t.end <= start) {
				lo = mid + 1;
			} else if (t.start >= end) {
				hi = mid - 1;
			} else {
				return true;
			}
		}
		return false;
	}

	const linkTokens: Array<{ start: number; end: number; html: string }> = [];
	const linkRe = /\[([^\]]+)\]\(([^)]+)\)/g;
	let m: RegExpExecArray | null;
	while ((m = linkRe.exec(text)) !== null) {
		const start = m.index;
		const end = m.index + m[0].length;
		if (overlapsCodeToken(start, end)) continue;
		const url = m[2];
		if (SAFE_URL_RE.test(url)) {
			linkTokens.push({
				start,
				end,
				html: `<a href="${escapeAttr(url)}" target="_blank" rel="noopener noreferrer">${escapeHtml(m[1])}</a>`
			});
		} else {
			linkTokens.push({ start, end, html: escapeHtml(m[1]) });
		}
	}

	// Phase 3: Merge and sort all tokens by position.
	const tokens = [...codeTokens, ...linkTokens].sort((a, b) => a.start - b.start);

	// Phase 4: Reassemble with spanning format tracking.
	// Format markers (***,**,*,~~) toggle state flags that carry across
	// token boundaries, allowing bold/italic/strikethrough to wrap around
	// structural tokens like links. Token HTML (URLs, code content) is
	// never modified — only wrapped by surrounding format tags.
	let bold = false;
	let italic = false;
	let del = false;

	function processTextSegment(raw: string): string {
		let out = '';
		const markerRe = /(\*\*\*|\*\*|\*|~~)/g;
		let lastIdx = 0;
		let match: RegExpExecArray | null;

		while ((match = markerRe.exec(raw)) !== null) {
			if (match.index > lastIdx) {
				out += formatPlainText(raw.slice(lastIdx, match.index));
			}

			const marker = match[1];
			if (marker === '***') {
				if (bold || italic) {
					if (italic) {
						out += '</em>';
						italic = false;
					}
					if (bold) {
						out += '</strong>';
						bold = false;
					}
				} else {
					out += '<strong><em>';
					bold = true;
					italic = true;
				}
			} else if (marker === '**') {
				if (bold) {
					out += '</strong>';
					bold = false;
				} else {
					out += '<strong>';
					bold = true;
				}
			} else if (marker === '*') {
				if (italic) {
					out += '</em>';
					italic = false;
				} else {
					out += '<em>';
					italic = true;
				}
			} else if (marker === '~~') {
				if (del) {
					out += '</del>';
					del = false;
				} else {
					out += '<del>';
					del = true;
				}
			}

			lastIdx = match.index + marker.length;
		}

		if (lastIdx < raw.length) {
			out += formatPlainText(raw.slice(lastIdx));
		}

		return out;
	}

	let result = '';
	let pos = 0;
	for (const token of tokens) {
		if (token.start > pos) {
			result += processTextSegment(text.slice(pos, token.start));
		}
		result += token.html;
		pos = token.end;
	}
	if (pos < text.length) {
		result += processTextSegment(text.slice(pos));
	}

	// Close any formatting left open at end of line
	if (italic) result += '</em>';
	if (bold) result += '</strong>';
	if (del) result += '</del>';

	return result;
}

interface CodeBlock {
	language: string;
	code: string;
}

interface ParseResult {
	html: string;
	codeBlocks: CodeBlock[];
}

export function renderMarkdown(source: string): ParseResult {
	const lines = source.split('\n');
	const htmlParts: string[] = [];
	const codeBlocks: CodeBlock[] = [];
	let i = 0;

	while (i < lines.length) {
		const line = lines[i];

		// Block math: $$ on its own line (or $$ with content on same line closing with $$)
		if (line.trimEnd() === '$$') {
			const mathLines: string[] = [];
			i++;
			while (i < lines.length && lines[i].trimEnd() !== '$$') {
				mathLines.push(lines[i]);
				i++;
			}
			if (i < lines.length) i++; // skip closing $$
			const latex = mathLines.join('\n');
			const rendered = renderKatexSync(latex, true);
			if (rendered) {
				htmlParts.push(`<div class="math-block">${rendered}</div>`);
			} else {
				htmlParts.push(
					`<pre class="math-block math-fallback"><code>${escapeHtml(latex)}</code></pre>`
				);
			}
			continue;
		}

		if (line.startsWith('```')) {
			const language = line.slice(3).trim();
			const codeLines: string[] = [];
			i++;
			while (i < lines.length && !lines[i].startsWith('```')) {
				codeLines.push(lines[i]);
				i++;
			}
			if (i < lines.length) i++;
			const code = codeLines.join('\n');
			const blockIndex = codeBlocks.length;
			codeBlocks.push({ language, code });
			htmlParts.push(`<div data-code-block="${blockIndex}"></div>`);
			continue;
		}

		if (line.startsWith('###### ')) {
			htmlParts.push(`<h6>${renderInline(line.slice(7))}</h6>`);
			i++;
			continue;
		}
		if (line.startsWith('##### ')) {
			htmlParts.push(`<h5>${renderInline(line.slice(6))}</h5>`);
			i++;
			continue;
		}
		if (line.startsWith('#### ')) {
			htmlParts.push(`<h4>${renderInline(line.slice(5))}</h4>`);
			i++;
			continue;
		}
		if (line.startsWith('### ')) {
			htmlParts.push(`<h3>${renderInline(line.slice(4))}</h3>`);
			i++;
			continue;
		}
		if (line.startsWith('## ')) {
			htmlParts.push(`<h2>${renderInline(line.slice(3))}</h2>`);
			i++;
			continue;
		}
		if (line.startsWith('# ')) {
			htmlParts.push(`<h1>${renderInline(line.slice(2))}</h1>`);
			i++;
			continue;
		}

		if (/^---$|^\*\*\*$|^___$/.test(line.trim())) {
			htmlParts.push('<hr>');
			i++;
			continue;
		}

		if (line.startsWith('> ') || line === '>') {
			const quoteLines: string[] = [];
			while (i < lines.length && (lines[i].startsWith('> ') || lines[i] === '>')) {
				quoteLines.push(lines[i].startsWith('> ') ? lines[i].slice(2) : '');
				i++;
			}
			const inner = renderMarkdown(quoteLines.join('\n'));
			const baseIndex = codeBlocks.length;
			let reindexedHtml = inner.html;
			for (let ci = inner.codeBlocks.length - 1; ci >= 0; ci--) {
				reindexedHtml = reindexedHtml.replaceAll(
					`data-code-block="${ci}"`,
					`data-code-block="${baseIndex + ci}"`
				);
			}
			codeBlocks.push(...inner.codeBlocks);
			htmlParts.push(`<blockquote>${reindexedHtml}</blockquote>`);
			continue;
		}

		// GFM tables: detect header | separator | body rows
		if (isTableHeaderLine(line) && i + 1 < lines.length && isTableSeparatorLine(lines[i + 1])) {
			const tableResult = parseTable(lines, i);
			htmlParts.push(tableResult.html);
			i = tableResult.nextIndex;
			continue;
		}

		const ulMatch = line.match(/^(\s*)[*-]\s+(.*)$/);
		if (ulMatch) {
			const listResult = parseList(lines, i, false, codeBlocks.length);
			htmlParts.push(listResult.html);
			codeBlocks.push(...listResult.codeBlocks);
			i = listResult.nextIndex;
			continue;
		}

		const olMatch = line.match(/^(\s*)\d+\.\s+(.*)$/);
		if (olMatch) {
			const listResult = parseList(lines, i, true, codeBlocks.length);
			htmlParts.push(listResult.html);
			codeBlocks.push(...listResult.codeBlocks);
			i = listResult.nextIndex;
			continue;
		}

		if (line.trim() === '') {
			i++;
			continue;
		}

		const paraLines: string[] = [];
		while (
			i < lines.length &&
			lines[i].trim() !== '' &&
			!/^#{1,6}\s/.test(lines[i]) &&
			!lines[i].startsWith('```') &&
			lines[i].trimEnd() !== '$$' &&
			!lines[i].startsWith('> ') &&
			lines[i] !== '>' &&
			!/^(\s*)[*-]\s+/.test(lines[i]) &&
			!/^(\s*)\d+\.\s+/.test(lines[i]) &&
			!/^---$|^\*\*\*$|^___$/.test(lines[i].trim())
		) {
			paraLines.push(lines[i]);
			i++;
		}
		htmlParts.push(`<p>${renderInline(paraLines.join('\n'))}</p>`);
	}

	const rawHtml = htmlParts.join('\n');
	// Defense-in-depth: sanitize the assembled HTML to strip any residual
	// dangerous elements (e.g. <script>, event handlers) that might survive
	// the escaping pipeline above. Post-sanitization highlighting
	// (highlightHtmlText) is safe because it only injects constant <mark>
	// tags around text nodes — no user content enters attributes.
	const html = DOMPurify.sanitize(rawHtml, {
		USE_PROFILES: { html: true, mathMl: true },
		ADD_ATTR: ['target']
	});
	return { html, codeBlocks };
}

interface ListParseResult {
	html: string;
	codeBlocks: CodeBlock[];
	nextIndex: number;
}

function parseList(
	lines: string[],
	startIndex: number,
	ordered: boolean,
	baseCodeBlockIndex: number = 0
): ListParseResult {
	const tag = ordered ? 'ol' : 'ul';
	const itemPattern = ordered ? /^(\s*)\d+\.\s+(.*)$/ : /^(\s*)[*-]\s+(.*)$/;
	const items: string[] = [];
	const codeBlocks: CodeBlock[] = [];
	let i = startIndex;

	const firstMatch = lines[i].match(itemPattern);
	const baseIndent = firstMatch ? firstMatch[1].length : 0;

	while (i < lines.length) {
		const match = lines[i].match(itemPattern);
		if (!match) break;

		const indent = match[1].length;
		if (indent < baseIndent) break;

		if (indent > baseIndent) {
			const nested = parseList(
				lines,
				i,
				/^\s*\d+\.\s+/.test(lines[i]),
				baseCodeBlockIndex + codeBlocks.length
			);
			const lastItem = items.length - 1;
			if (lastItem >= 0) {
				items[lastItem] += nested.html;
			}
			codeBlocks.push(...nested.codeBlocks);
			i = nested.nextIndex;
			continue;
		}

		items.push(renderInline(match[2]));
		i++;
	}

	const html = `<${tag}>${items.map((item) => `<li>${item}</li>`).join('')}</${tag}>`;
	return { html, codeBlocks, nextIndex: i };
}

function splitTableCells(line: string): string[] {
	const trimmed = line.trim();
	const inner = trimmed.startsWith('|') ? trimmed.slice(1) : trimmed;
	const withoutTrailing = inner.endsWith('|') ? inner.slice(0, -1) : inner;
	return withoutTrailing.split('|').map((cell) => cell.trim());
}

function isTableHeaderLine(line: string): boolean {
	const trimmed = line.trim();
	if (!trimmed.includes('|')) return false;
	const cells = splitTableCells(trimmed);
	return cells.length >= 1 && cells.some((c) => c.length > 0);
}

function isTableSeparatorLine(line: string): boolean {
	const trimmed = line.trim();
	if (!trimmed.includes('|')) return false;
	const cells = splitTableCells(trimmed);
	return cells.length >= 1 && cells.every((c) => /^:?-{1,}:?$/.test(c));
}

type TableAlignment = 'left' | 'center' | 'right';

function parseAlignments(separatorLine: string): TableAlignment[] {
	const cells = splitTableCells(separatorLine);
	return cells.map((cell) => {
		const left = cell.startsWith(':');
		const right = cell.endsWith(':');
		if (left && right) return 'center';
		if (right) return 'right';
		return 'left';
	});
}

interface TableParseResult {
	html: string;
	nextIndex: number;
}

function parseTable(lines: string[], startIndex: number): TableParseResult {
	const headers = splitTableCells(lines[startIndex]);
	const alignments = parseAlignments(lines[startIndex + 1]);
	const bodyRows: string[][] = [];

	let i = startIndex + 2;
	while (i < lines.length) {
		const line = lines[i].trim();
		if (!line.includes('|')) break;
		bodyRows.push(splitTableCells(line));
		i++;
	}

	const alignAttr = (colIdx: number): string => {
		const align = alignments[colIdx];
		if (!align || align === 'left') return '';
		return ` style="text-align: ${align}"`;
	};

	const thead = `<thead><tr>${headers
		.map((h, idx) => `<th${alignAttr(idx)}>${renderInline(h)}</th>`)
		.join('')}</tr></thead>`;

	const tbody =
		bodyRows.length > 0
			? `<tbody>${bodyRows
					.map(
						(row) =>
							`<tr>${headers
								.map((_, idx) => {
									const cell = idx < row.length ? row[idx] : '';
									return `<td${alignAttr(idx)}>${renderInline(cell)}</td>`;
								})
								.join('')}</tr>`
					)
					.join('')}</tbody>`
			: '';

	return { html: `<table>${thead}${tbody}</table>`, nextIndex: i };
}
