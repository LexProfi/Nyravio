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

import type { BundledLanguage, BundledTheme, HighlighterGeneric } from 'shiki/bundle/full';

type Highlighter = HighlighterGeneric<BundledLanguage, BundledTheme>;

let highlighterPromise: Promise<Highlighter> | null = null;

const PRELOAD_LANGS: BundledLanguage[] = [
	'javascript',
	'typescript',
	'python',
	'html',
	'css',
	'json',
	'markdown',
	'bash',
	'sql',
	'java',
	'jsx',
	'tsx',
	'yaml',
	'xml',
	'svelte',
	'go',
	'rust',
	'kotlin',
	'ruby',
	'cpp'
];

const LIGHT_THEME = 'github-light' satisfies BundledTheme;
const DARK_THEME = 'github-dark' satisfies BundledTheme;

function getHighlighter(): Promise<Highlighter> {
	if (!highlighterPromise) {
		highlighterPromise = import('shiki/bundle/full')
			.then((mod) =>
				mod.createHighlighter({
					themes: [LIGHT_THEME, DARK_THEME],
					langs: PRELOAD_LANGS
				})
			)
			.catch((err) => {
				highlighterPromise = null;
				throw err;
			});
	}
	return highlighterPromise;
}

function extractInnerHtml(html: string): string {
	return html.replace(/^<pre[^>]*><code[^>]*>/, '').replace(/<\/code><\/pre>$/, '');
}

/**
 * Highlights code using shiki with dual-theme support (light + dark via CSS variables).
 * Returns the inner HTML content (without <pre>/<code> wrapper) ready for {@html} rendering.
 * Returns null if the language is not supported.
 */
export async function highlightCode(code: string, language: string | null): Promise<string | null> {
	if (!language) return null;

	const lang = language.toLowerCase();
	const highlighter = await getHighlighter();
	const loaded = highlighter.getLoadedLanguages();

	if (!loaded.includes(lang as BundledLanguage)) {
		try {
			await highlighter.loadLanguage(lang as BundledLanguage);
		} catch {
			return null;
		}
	}

	try {
		const html = highlighter.codeToHtml(code, {
			lang,
			themes: {
				light: LIGHT_THEME,
				dark: DARK_THEME
			},
			defaultColor: false
		});
		return extractInnerHtml(html);
	} catch {
		return null;
	}
}

/**
 * Pre-warms the highlighter. Call once during app initialization
 * so the first code block doesn't pay the full init cost.
 */
export function preloadHighlighter(): void {
	getHighlighter();
}

/**
 * Dispose of the highlighter instance and free resources.
 */
export async function disposeHighlighter(): Promise<void> {
	if (!highlighterPromise) return;
	const highlighter = await highlighterPromise;
	highlighter.dispose();
	highlighterPromise = null;
}
