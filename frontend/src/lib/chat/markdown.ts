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

export const DOCUMENT_CITATION_URL =
	/^\/api\/corpora\/citations\/[A-Za-z0-9_-]{1,2048}\.[A-Za-z0-9_-]{43}$/;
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

/**
 * Escapes HTML, strips escape backslashes before formatting-significant
 * characters, and applies citation markers to a plain text chunk.
 * Inline math is handled as a structural token at a higher level,
 * so it is NOT processed here.
 */
type CitationLookup = { has(index: number): boolean };

function formatPlainText(raw: string, citations?: CitationLookup): string {
	// Strip escape backslashes: \* → *, \~ → ~, \\ → \, \$ → $
	// Process from raw text BEFORE HTML escaping so entity refs aren't mangled.
	const stripped = raw.replace(/\\([\\*~$])/g, '$1');
	const escaped = escapeHtml(stripped);
	if (!citations) return escaped;
	return escaped.replace(/(?<![\p{L}\p{N}_$)\\])\[([1-9]\d*)\](?!\()/gu, (literal, digits) => {
		const index = Number(digits);
		if (!Number.isSafeInteger(index) || !citations.has(index)) return literal;
		return `<sup class="citation-marker" data-citation="${digits}" role="button" tabindex="0" aria-label="Source ${digits}">${digits}</sup>`;
	});
}

/** Binary search for overlap against a sorted token array. */
function overlapsAny(
	start: number,
	end: number,
	sorted: ReadonlyArray<{ start: number; end: number }>
): boolean {
	let lo = 0;
	let hi = sorted.length - 1;
	while (lo <= hi) {
		const mid = (lo + hi) >>> 1;
		const t = sorted[mid];
		if (t.end <= start) lo = mid + 1;
		else if (t.start >= end) hi = mid - 1;
		else return true;
	}
	return false;
}

interface StructToken {
	start: number;
	end: number;
	html: string;
}

interface FmtDelim {
	pos: number;
	len: number;
	char: string;
	canOpen: boolean;
	canClose: boolean;
	role: 'none' | 'open' | 'close';
}

function renderInline(text: string, citations?: CitationLookup): string {
	// === Phase 1: Structural tokens (content protected from formatting) ===

	// 1a: Code spans — highest priority, content is literal.
	const codeTokens: StructToken[] = [];
	{
		const re = /`([^`]+)`/g;
		let m: RegExpExecArray | null;
		while ((m = re.exec(text)) !== null) {
			codeTokens.push({
				start: m.index,
				end: m.index + m[0].length,
				html: `<code>${escapeHtml(m[1])}</code>`
			});
		}
	}

	// 1b: Inline math $...$ — protects content (e.g. $a*b$) from formatting.
	// Backslash escaping uses parity check (same as formatting delimiters):
	// odd preceding backslashes = escaped $, even = literal backslash(es) + math.
	const mathTokens: StructToken[] = [];
	{
		// Examine adjacent delimiters once. A rejected closing delimiter can
		// still start the next formula, as in "$5 and $x$".
		let start = -1;
		const lastCodeEnd = codeTokens.at(-1)?.end ?? 0;
		const pendingCode = text.indexOf('`', lastCodeEnd);
		for (let pos = 0; pos < text.length; pos++) {
			if (pos === pendingCode) break;
			if (text[pos] !== '$') continue;
			let slash = pos;
			while (slash > 0 && text[slash - 1] === '\\') slash--;
			if (
				(pos - slash) % 2 ||
				text[pos - 1] === '$' ||
				text[pos + 1] === '$' ||
				overlapsAny(pos, pos + 1, codeTokens)
			) {
				start = -1;
				continue;
			}
			const opens = /[^\s,;:!?)\]]/.test(text[pos + 1] ?? '');
			const latex = start < 0 ? '' : text.slice(start + 1, pos);
			if (
				!latex ||
				overlapsAny(start, pos + 1, codeTokens) ||
				/\s$/.test(latex) ||
				(/^\d/.test(latex) && /\*\*|__/.test(latex)) ||
				/\d/.test(text[pos + 1] ?? '') ||
				(/^\d/.test(latex) && !/[+*/^_=<>\\]|-\s*\d/.test(latex) && /[\s–—-]/.test(latex))
			) {
				start = opens ? pos : -1;
				continue;
			}
			const end = pos + 1;
			const rendered = renderKatexSync(latex, false);
			mathTokens.push({
				start,
				end,
				html: rendered || `<code class="math-fallback">${escapeHtml(latex)}</code>`
			});
			start = -1;
		}
	}

	// Phase 2: Tokenize links, checking overlap against code AND math.
	const protectedTokens = [...codeTokens, ...mathTokens].sort((a, b) => a.start - b.start);
	const linkTokens: StructToken[] = [];
	{
		const re = /\[([^\]]+)\]\(([^)]+)\)/g;
		let m: RegExpExecArray | null;
		while ((m = re.exec(text)) !== null) {
			const start = m.index;
			const end = start + m[0].length;
			if (overlapsAny(start, end, protectedTokens)) continue;
			const url = m[2];
			if (DOCUMENT_CITATION_URL.test(url)) {
				linkTokens.push({
					start,
					end,
					html: `<a href="${escapeAttr(url)}">${escapeHtml(m[1])}</a>`
				});
			} else if (SAFE_URL_RE.test(url)) {
				linkTokens.push({
					start,
					end,
					html: `<a href="${escapeAttr(url)}" target="_blank" rel="noopener noreferrer">${escapeHtml(m[1])}</a>`
				});
			} else {
				linkTokens.push({ start, end, html: escapeHtml(m[1]) });
			}
		}
	}

	// Phase 3: Merge all structural tokens, sorted by position.
	const struct = [...codeTokens, ...mathTokens, ...linkTokens].sort((a, b) => a.start - b.start);

	// === Phase 4: Scan for formatting delimiters in gaps between tokens ===
	// Flanking rules: a run can open emphasis if followed by non-whitespace,
	// can close if preceded by non-whitespace. This prevents `2 * 3` from
	// being treated as emphasis (space on both sides).
	const delims: FmtDelim[] = [];

	function scanGap(from: number, to: number): void {
		const segment = text.slice(from, to);
		const re = /(\*{1,3}|~~)/g;
		let m: RegExpExecArray | null;
		while ((m = re.exec(segment)) !== null) {
			const absPos = from + m.index;
			// Skip escaped delimiters: an odd number of preceding backslashes
			// means the delimiter itself is escaped (\* = literal *).
			let bs = 0;
			let bp = absPos - 1;
			while (bp >= 0 && text[bp] === '\\') {
				bs++;
				bp--;
			}
			if (bs % 2 === 1) continue;

			const len = m[1].length;
			const afterPos = absPos + len;
			const before = absPos > 0 ? text[absPos - 1] : ' ';
			const after = afterPos < text.length ? text[afterPos] : ' ';
			delims.push({
				pos: absPos,
				len,
				char: m[1][0],
				canOpen: /\S/.test(after),
				canClose: /\S/.test(before),
				role: 'none'
			});
		}
	}

	let scanFrom = 0;
	for (const tok of struct) {
		if (scanFrom < tok.start) scanGap(scanFrom, tok.start);
		scanFrom = tok.end;
	}
	if (scanFrom < text.length) scanGap(scanFrom, text.length);

	// === Phase 5: Match delimiters using per-key index map ===
	// For each potential closer, look up matching openers via a Map keyed
	// by "char + len" (e.g. "*1", "~2"). This avoids the O(n²) backward
	// scan of the previous linear open-stack approach. On match, all
	// openers pushed after the matched one are discarded from every
	// per-key stack — this prevents overlapping tags. Total complexity is
	// O(n·k) where k = number of distinct delimiter types (constant ≤ 4).
	const openMap = new Map<string, number[]>();

	for (let i = 0; i < delims.length; i++) {
		const d = delims[i];
		const key = d.char + d.len;
		let matched = false;

		if (d.canClose) {
			const stack = openMap.get(key);
			if (stack && stack.length > 0) {
				const openerIdx = stack.pop()!;
				delims[openerIdx].role = 'open';
				d.role = 'close';
				matched = true;
				// Discard openers pushed after the matched one from ALL
				// per-key stacks to prevent overlapping HTML tags.
				for (const s of openMap.values()) {
					while (s.length > 0 && s[s.length - 1] > openerIdx) s.pop();
				}
			}
		}

		if (!matched && d.canOpen) {
			let stack = openMap.get(key);
			if (!stack) {
				stack = [];
				openMap.set(key, stack);
			}
			stack.push(i);
		}
	}

	// === Phase 6: Build output ===
	// Interleave structural tokens, matched formatting tags, and plain text.
	type Event =
		| { kind: 'struct'; pos: number; end: number; html: string }
		| { kind: 'delim'; pos: number; end: number; d: FmtDelim };

	const events: Event[] = [];
	for (const t of struct) events.push({ kind: 'struct', pos: t.start, end: t.end, html: t.html });
	for (const d of delims) events.push({ kind: 'delim', pos: d.pos, end: d.pos + d.len, d });
	events.sort((a, b) => a.pos - b.pos);

	let result = '';
	let pos = 0;

	for (const ev of events) {
		if (ev.pos > pos) {
			result += formatPlainText(text.slice(pos, ev.pos), citations);
		}

		if (ev.kind === 'struct') {
			result += ev.html;
		} else {
			const { d } = ev;
			if (d.role === 'open') {
				if (d.char === '~') result += '<del>';
				else if (d.len === 3) result += '<strong><em>';
				else if (d.len === 2) result += '<strong>';
				else result += '<em>';
			} else if (d.role === 'close') {
				if (d.char === '~') result += '</del>';
				else if (d.len === 3) result += '</em></strong>';
				else if (d.len === 2) result += '</strong>';
				else result += '</em>';
			} else {
				// Unmatched delimiter — emit as literal text
				result += formatPlainText(text.slice(d.pos, d.pos + d.len));
			}
		}

		pos = ev.end;
	}

	if (pos < text.length) {
		result += formatPlainText(text.slice(pos), citations);
	}

	return result;
}

export type VisualLanguage = 'mermaid' | 'chart';
const fenceStart = /^ {0,3}(`{3,}|~{3,})(.*)$/;
interface CodeBlock {
	visual?: VisualLanguage;
	closed: boolean;
	line: number;
	language: string;
	code: string;
}

interface ParseResult {
	html: string;
	codeBlocks: CodeBlock[];
}

export function renderMarkdown(source: string, citations?: CitationLookup): ParseResult {
	const inline = (text: string) => renderInline(text, citations);
	const lines = source.split(/\r\n?|\n/);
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

		const fence = fenceStart.exec(line);
		if (fence) {
			const opening = i;
			const delimiter = fence[1];
			const language = fence[2].trim();
			const format = language.toLowerCase();
			const visual = format === 'mermaid' || format === 'chart' ? format : undefined;
			const codeLines: string[] = [];
			i++;
			while (i < lines.length) {
				const closing = lines[i].trimEnd();
				if (closing.trimStart().startsWith(delimiter) && /^ {0,3}(`+|~+)$/.test(closing)) break;
				codeLines.push(lines[i]);
				i++;
			}
			const closed = i < lines.length;
			if (closed) i++;
			const code = codeLines.join('\n');
			const blockIndex = codeBlocks.length;
			codeBlocks.push({ language, code, visual, closed, line: opening });
			htmlParts.push(`<div data-code-block="${blockIndex}"></div>`);
			continue;
		}

		if (line.startsWith('###### ')) {
			htmlParts.push(`<h6>${inline(line.slice(7))}</h6>`);
			i++;
			continue;
		}
		if (line.startsWith('##### ')) {
			htmlParts.push(`<h5>${inline(line.slice(6))}</h5>`);
			i++;
			continue;
		}
		if (line.startsWith('#### ')) {
			htmlParts.push(`<h4>${inline(line.slice(5))}</h4>`);
			i++;
			continue;
		}
		if (line.startsWith('### ')) {
			htmlParts.push(`<h3>${inline(line.slice(4))}</h3>`);
			i++;
			continue;
		}
		if (line.startsWith('## ')) {
			htmlParts.push(`<h2>${inline(line.slice(3))}</h2>`);
			i++;
			continue;
		}
		if (line.startsWith('# ')) {
			htmlParts.push(`<h1>${inline(line.slice(2))}</h1>`);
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
			const inner = renderMarkdown(quoteLines.join('\n'), citations);
			const baseIndex = codeBlocks.length;
			let reindexedHtml = inner.html;
			for (let ci = inner.codeBlocks.length - 1; ci >= 0; ci--) {
				reindexedHtml = reindexedHtml.replaceAll(
					`data-code-block="${ci}"`,
					`data-code-block="${baseIndex + ci}"`
				);
			}
			codeBlocks.push(...inner.codeBlocks.map((b) => ({ ...b, visual: undefined })));
			htmlParts.push(`<blockquote>${reindexedHtml}</blockquote>`);
			continue;
		}

		// GFM tables: detect header | separator | body rows
		if (isTableHeaderLine(line) && i + 1 < lines.length && isTableSeparatorLine(lines[i + 1])) {
			const tableResult = parseTable(lines, i, inline);
			htmlParts.push(tableResult.html);
			i = tableResult.nextIndex;
			continue;
		}

		const ulMatch = line.match(/^(\s*)[*-]\s+(.*)$/);
		if (ulMatch) {
			const listResult = parseList(lines, i, inline, false, codeBlocks.length);
			htmlParts.push(listResult.html);
			codeBlocks.push(...listResult.codeBlocks);
			i = listResult.nextIndex;
			continue;
		}

		const olMatch = line.match(/^(\s*)\d+\.\s+(.*)$/);
		if (olMatch) {
			const listResult = parseList(lines, i, inline, true, codeBlocks.length);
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
			!fenceStart.test(lines[i]) &&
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
		htmlParts.push(`<p>${inline(paraLines.join('\n'))}</p>`);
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
	inline: (text: string) => string,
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
				inline,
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

		items.push(inline(match[2]));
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

function parseTable(
	lines: string[],
	startIndex: number,
	inline: (text: string) => string
): TableParseResult {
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
		.map((h, idx) => `<th${alignAttr(idx)}>${inline(h)}</th>`)
		.join('')}</tr></thead>`;

	const tbody =
		bodyRows.length > 0
			? `<tbody>${bodyRows
					.map(
						(row) =>
							`<tr>${headers
								.map((_, idx) => {
									const cell = idx < row.length ? row[idx] : '';
									return `<td${alignAttr(idx)}>${inline(cell)}</td>`;
								})
								.join('')}</tr>`
					)
					.join('')}</tbody>`
			: '';

	return {
		html: `<div class="markdown-table"><table>${thead}${tbody}</table></div>`,
		nextIndex: i
	};
}
