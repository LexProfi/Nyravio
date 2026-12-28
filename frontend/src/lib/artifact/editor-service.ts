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

import { Compartment, type Extension } from '@codemirror/state';
import { EditorView, lineNumbers, highlightActiveLine, keymap } from '@codemirror/view';
import {
	bracketMatching,
	foldGutter,
	indentOnInput,
	type LanguageSupport
} from '@codemirror/language';
import { closeBrackets, closeBracketsKeymap } from '@codemirror/autocomplete';
import { defaultKeymap, historyKeymap, history, indentWithTab } from '@codemirror/commands';
import { searchKeymap, highlightSelectionMatches } from '@codemirror/search';

// Lazy-loaded language promise cache
const languageCache = new Map<string, Promise<LanguageSupport | null>>();

// Reconfigurable compartments — one set shared across all editor instances
// Each EditorView gets its own Compartment instances via createCompartments()
export function createCompartments() {
	return {
		theme: new Compartment(),
		language: new Compartment(),
		wordWrap: new Compartment()
	};
}

export type EditorCompartments = ReturnType<typeof createCompartments>;

/**
 * Language map: maps language identifier → dynamic import that returns LanguageSupport.
 * Aliases (typescript, jsx, tsx, etc.) resolve to the same underlying package.
 */
type LanguageLoader = () => Promise<LanguageSupport>;

const LANGUAGE_MAP: Record<string, LanguageLoader> = {
	javascript: () => import('@codemirror/lang-javascript').then((m) => m.javascript()),
	typescript: () =>
		import('@codemirror/lang-javascript').then((m) => m.javascript({ typescript: true })),
	jsx: () => import('@codemirror/lang-javascript').then((m) => m.javascript({ jsx: true })),
	tsx: () =>
		import('@codemirror/lang-javascript').then((m) =>
			m.javascript({ jsx: true, typescript: true })
		),
	python: () => import('@codemirror/lang-python').then((m) => m.python()),
	html: () => import('@codemirror/lang-html').then((m) => m.html()),
	svelte: () => import('@codemirror/lang-html').then((m) => m.html()),
	vue: () => import('@codemirror/lang-html').then((m) => m.html()),
	css: () => import('@codemirror/lang-css').then((m) => m.css()),
	scss: () => import('@codemirror/lang-css').then((m) => m.css()),
	less: () => import('@codemirror/lang-css').then((m) => m.css()),
	json: () => import('@codemirror/lang-json').then((m) => m.json()),
	markdown: () => import('@codemirror/lang-markdown').then((m) => m.markdown()),
	sql: () => import('@codemirror/lang-sql').then((m) => m.sql()),
	java: () => import('@codemirror/lang-java').then((m) => m.java()),
	kotlin: () => import('@codemirror/lang-java').then((m) => m.java()),
	rust: () => import('@codemirror/lang-rust').then((m) => m.rust()),
	cpp: () => import('@codemirror/lang-cpp').then((m) => m.cpp()),
	c: () => import('@codemirror/lang-cpp').then((m) => m.cpp()),
	csharp: () => import('@codemirror/lang-cpp').then((m) => m.cpp()),
	xml: () => import('@codemirror/lang-xml').then((m) => m.xml()),
	go: () => import('@codemirror/lang-go').then((m) => m.go()),
	yaml: () => import('@codemirror/lang-markdown').then((m) => m.markdown()),
	toml: () => import('@codemirror/lang-markdown').then((m) => m.markdown()),
	bash: () => import('@codemirror/lang-python').then((m) => m.python()),
	shell: () => import('@codemirror/lang-python').then((m) => m.python()),
	sh: () => import('@codemirror/lang-python').then((m) => m.python())
};

/**
 * Loads a language extension by name. Returns null for unknown languages.
 * Results are cached so repeated calls for the same language don't re-import.
 */
export function getLanguageExtension(lang: string | null): Promise<LanguageSupport | null> {
	if (!lang) return Promise.resolve(null);
	const key = lang.toLowerCase();
	const cached = languageCache.get(key);
	if (cached) return cached;

	const loader = LANGUAGE_MAP[key];
	if (!loader) return Promise.resolve(null);

	const promise = loader().catch(() => null);
	languageCache.set(key, promise);
	return promise;
}

/**
 * Creates a CodeMirror theme extension using CSS custom properties from the design token system.
 * The theme reads `var(--color-*)` tokens so it stays in sync with light/dark mode automatically.
 */
export function createNyravioTheme(dark: boolean): Extension {
	return EditorView.theme(
		{
			'&': {
				backgroundColor: 'var(--color-surface)',
				color: 'var(--color-text-primary)',
				fontSize: 'var(--font-size-sm)',
				fontFamily: 'var(--font-mono)'
			},
			'.cm-content': {
				caretColor: 'var(--color-accent-base)',
				fontFamily: 'var(--font-mono)',
				padding: 'var(--space-2) 0'
			},
			'.cm-cursor, .cm-dropCursor': {
				borderLeftColor: 'var(--color-accent-base)'
			},
			'&.cm-focused .cm-selectionBackground, .cm-selectionBackground': {
				backgroundColor: 'var(--color-accent-subtle-bg)'
			},
			'.cm-activeLine': {
				backgroundColor: 'var(--color-state-hover-bg)'
			},
			'.cm-gutters': {
				backgroundColor: 'var(--color-surface-sunken)',
				color: 'var(--color-text-disabled)',
				borderRight: '1px solid var(--color-border-subtle)',
				fontFamily: 'var(--font-mono)',
				fontSize: 'var(--font-size-xs)'
			},
			'.cm-activeLineGutter': {
				backgroundColor: 'var(--color-state-hover-bg)',
				color: 'var(--color-text-secondary)'
			},
			'.cm-foldPlaceholder': {
				backgroundColor: 'var(--color-surface-sunken)',
				border: '1px solid var(--color-border-subtle)',
				color: 'var(--color-text-tertiary)'
			},
			'.cm-matchingBracket': {
				backgroundColor: 'var(--color-accent-subtle-bg)',
				outline: '1px solid var(--color-accent-base)'
			},
			'.cm-searchMatch': {
				backgroundColor: 'var(--color-feedback-warning-bg)',
				outline: '1px solid var(--color-feedback-warning-border)'
			},
			'.cm-searchMatch.cm-searchMatch-selected': {
				backgroundColor: 'var(--color-accent-subtle-bg)'
			},
			'.cm-selectionMatch': {
				backgroundColor: 'var(--color-accent-subtle-bg)'
			},
			'.cm-tooltip': {
				backgroundColor: 'var(--color-surface-elevated)',
				border: '1px solid var(--color-border-subtle)',
				color: 'var(--color-text-primary)'
			}
		},
		{ dark }
	);
}

/**
 * Builds the base (non-reconfigurable) extensions shared by all editor instances.
 */
function baseExtensions(): Extension[] {
	return [
		lineNumbers(),
		highlightActiveLine(),
		bracketMatching(),
		closeBrackets(),
		foldGutter(),
		indentOnInput(),
		highlightSelectionMatches(),
		history(),
		keymap.of([
			...closeBracketsKeymap,
			...defaultKeymap,
			...historyKeymap,
			...searchKeymap,
			indentWithTab
		])
	];
}

export interface CreateEditorOptions {
	dark?: boolean;
	wordWrap?: boolean;
	onchange?: (content: string) => void;
}

/**
 * Creates an EditorState with all extensions pre-configured.
 * Returns the state and compartment references for later reconfiguration.
 */
export async function createEditorState(
	doc: string,
	language: string | null,
	compartments: EditorCompartments,
	options: CreateEditorOptions = {}
) {
	const { dark = false, wordWrap = false, onchange } = options;
	const { EditorState } = await import('@codemirror/state');

	const langExt = await getLanguageExtension(language);

	const extensions: Extension[] = [
		EditorState.lineSeparator.of(
			doc.includes('\r\n') && !doc.replaceAll('\r\n', '').includes('\n') ? '\r\n' : '\n'
		),
		...baseExtensions(),
		compartments.theme.of(createNyravioTheme(dark)),
		compartments.language.of(langExt ?? []),
		compartments.wordWrap.of(wordWrap ? EditorView.lineWrapping : [])
	];

	if (onchange) {
		extensions.push(
			EditorView.updateListener.of((update) => {
				if (update.docChanged) {
					onchange(update.state.sliceDoc());
				}
			})
		);
	}

	return EditorState.create({ doc, extensions });
}

/**
 * Pre-warms the editor by triggering the core CM6 imports.
 * Call once when the canvas opens so the first edit doesn't pay the full init cost.
 */
export function preloadEditor(): void {
	import('@codemirror/state').catch(() => {});
	import('@codemirror/view').catch(() => {});
	import('@codemirror/language').catch(() => {});
}
