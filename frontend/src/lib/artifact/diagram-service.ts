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

import DOMPurify from 'dompurify';

const strictConfig = {
	startOnLoad: false,
	securityLevel: 'strict' as const,
	suppressErrorRendering: true,
	htmlLabels: false,
	flowchart: { htmlLabels: false },
	maxEdges: 200,
	maxTextSize: 16000
};

function config(dark: boolean) {
	const background = dark ? '#101419' : '#f5f7fa';
	const surface = dark ? '#1b3045' : '#e7f1fc';
	const border = dark ? '#76b6ee' : '#3979b1';
	const text = dark ? '#e0ecfa' : '#162f46';
	return {
		...strictConfig,
		theme: dark ? ('dark' as const) : ('default' as const),
		themeVariables: {
			primaryColor: surface,
			primaryBorderColor: border,
			primaryTextColor: text,
			edgeLabelBackground: background
		},
		themeCSS: `.edgeLabel rect, .edgeLabel .label rect {opacity:1!important;fill:${background}!important;}
  .edgeLabel text {paint-order:stroke;stroke:${background};stroke-width:3px;stroke-linejoin:round;}
  .node rect, .node polygon, rect.actor {fill:${surface};stroke:${border};}
  .node text, text.actor {fill:${text};}`
	};
}

interface MermaidAPI {
	initialize(config: Record<string, unknown>): void;
	render(id: string, definition: string): Promise<{ svg: string }>;
}

let mermaidPromise: Promise<MermaidAPI> | null = null;
let currentThemeDark = false;

function getMermaid(): Promise<MermaidAPI> {
	if (!mermaidPromise) {
		mermaidPromise = import('mermaid')
			.then((mod) => {
				const mermaid = mod.default;
				mermaid.initialize(config(currentThemeDark));
				return mermaid as unknown as MermaidAPI;
			})
			.catch((err) => {
				mermaidPromise = null;
				throw err;
			});
	}
	return mermaidPromise;
}

let renderCounter = 0;

export interface DiagramRenderResult {
	svg: string | null;
	width?: number;
	error: string | null;
}

const RENDER_TIMEOUT_MS = 5000;

// SVG images cannot inherit the page's KaTeX fonts or embed HTML. Use KaTeX's
// semantic tree to lay out portable single-line labels before Mermaid measures them.
async function mathLabels(source: string) {
	if (!source.includes('$$')) return source;
	const { default: katex } = await import('katex');
	let count = 0;
	function linear(node: Element): string {
		if (node.localName === 'annotation') return '';
		const parts = Array.from(node.children, linear);
		switch (node.localName) {
			case 'msqrt':
				return '√(' + parts.join('') + ')';
			case 'mfrac':
				return '(' + parts[0] + ')/(' + parts[1] + ')';
			case 'msup':
			case 'msub': {
				const digits = node.localName === 'msup' ? '⁰¹²³⁴⁵⁶⁷⁸⁹' : '₀₁₂₃₄₅₆₇₈₉';
				return (
					parts[0] +
					(/^\d+$/.test(parts[1])
						? parts[1].replace(/\d/g, (d) => digits[Number(d)])
						: (node.localName === 'msup' ? '^(' : '_(') + parts[1] + ')')
				);
			}
			case 'mi':
			case 'mn':
			case 'mo':
			case 'mtext':
				return node.textContent ?? '';
			case 'mrow':
			case 'math':
			case 'semantics':
			case 'mstyle':
				return parts.join('');
			default:
				throw new Error('Unsupported math layout');
		}
	}
	const result = source.replace(/\$\$([^\n]*?)\$\$/g, (_, tex: string) => {
		if (++count > 64 || tex.length > 512) throw new Error('Math label too complex');
		const doc = new DOMParser().parseFromString(
			katex.renderToString(tex, { output: 'mathml', trust: false, maxExpand: 100, maxSize: 10 }),
			'text/html'
		);
		const label = linear(doc.querySelector('math')!);
		// Never let TeX output introduce new diagram syntax.
		if (!label || /["'\x60<>;&{}[\]\\|\r\n@#]/.test(label))
			throw new Error('Unsupported math label');
		return label;
	});
	if (result.length > strictConfig.maxTextSize || result.includes('$$'))
		throw new Error('Invalid math label');
	return result;
}

function hasParallelEdges(source: string) {
	if (!source.includes('&')) return false;
	if (!/^\s*(graph|flowchart)\b/im.test(source)) return false;
	source = source.replace(/^[ \t]*%%[^\n]*/gm, '');
	// Mermaid expands bare node lists into a Cartesian product. Scan label
	// delimiters before layout, including nested node shapes and edge text.
	const close: Record<string, string> = { '[': ']', '(': ')', '{': '}' };
	const stack: string[] = [];
	let quoted = false;
	let edge = '';
	for (let i = 0; i < source.length; i++) {
		const c = source[i];
		if (c === '"') {
			quoted = !quoted;
			continue;
		}
		if (quoted) continue;
		if (edge) {
			if (c === '\n' || c === ';') return true;
			if (source.startsWith(edge, i)) {
				i += edge.length - 1;
				edge = '';
			}
			continue;
		}
		if (close[c]) stack.push(close[c]);
		else if (stack.length && c === stack.at(-1)) stack.pop();
		else if (!stack.length) {
			if (c === '&') return true;
			if (c === '|') edge = '|';
			else if (!'-=.'.includes(source[i - 1]) && /\s/.test(source[i + 2])) {
				const opener = source.slice(i, i + 2);
				if (opener === '--' || opener === '==') edge = opener;
				if (opener === '-.') edge = '.-';
			}
		}
	}
	return quoted || stack.length > 0 || !!edge;
}

export async function renderDiagram(source: string, id?: string): Promise<DiagramRenderResult> {
	if (/<\/?[a-z][\w:-]*(?:\s[^<>\n]*)?\/?>/i.test(source))
		return { svg: null, error: 'HTML tags are not supported. Use plain, single-line labels.' };
	// Bound work before loading the synchronous parser/layout engine. Directives
	// could change the rendering policy. Reject multiplicative flow edges as well.
	if (
		!source.trim() ||
		source.length > strictConfig.maxTextSize ||
		source.split(/[\n;]/).length > 300 ||
		hasParallelEdges(source) ||
		/%%\s*\{|^\s*---|^\s*(?:click|linkStyle|style|classDef|cssClass)\s|@\{/im.test(source) ||
		(source.match(/--|==|->|\b(?:subgraph|loop|state|alt|opt|par)\b/g)?.length ?? 0) > 400
	)
		return { svg: null, error: 'Unsupported markup or diagram too complex' };
	const renderId = id ?? `mermaid-${++renderCounter}`;
	try {
		const definition = await mathLabels(source);
		const mermaid = await getMermaid();
		let timeout: ReturnType<typeof setTimeout> | undefined;
		const result = await Promise.race([
			mermaid.render(renderId, definition),
			new Promise<never>(
				(_, reject) =>
					(timeout = setTimeout(
						() => reject(new Error('Diagram render timed out')),
						RENDER_TIMEOUT_MS
					))
			)
		]).finally(() => clearTimeout(timeout));
		const body = DOMPurify.sanitize(result.svg, {
			RETURN_DOM: true,
			USE_PROFILES: { svg: true, svgFilters: true },
			FORBID_TAGS: [
				'foreignObject',
				'image',
				'a',
				'use',
				'animate',
				'set',
				'animateTransform',
				'script'
			],
			FORBID_ATTR: ['href', 'xlink:href']
		});
		if (!body) return { svg: null, error: 'Invalid diagram' };
		const svg = body.innerHTML;
		if (
			!svg.startsWith('<svg') ||
			/@import|url\(/i.test(svg.replace(/url\(\s*['"]?#[\w:.-]+['"]?\s*\)/gi, ''))
		)
			return { svg: null, error: 'Unsafe diagram resource' };
		const box = body.firstElementChild?.getAttribute('viewBox')?.trim().split(/[ ,]+/);
		const width = Number(box?.[2]);
		return { svg, width: Number.isFinite(width) && width > 0 ? width : undefined, error: null };
	} catch (e) {
		return {
			svg: null,
			error:
				e instanceof Error && e.message === 'Diagram render timed out' ? e.message : 'Parse error'
		};
	}
}

export async function updateMermaidTheme(dark: boolean): Promise<void> {
	currentThemeDark = dark;
	if (!mermaidPromise) return;
	try {
		const mermaid = await mermaidPromise;
		mermaid.initialize(config(dark));
	} catch {
		// mermaid not yet loaded or failed to load — theme will apply on next successful load
	}
}

export function preloadMermaid(): void {
	getMermaid();
}
