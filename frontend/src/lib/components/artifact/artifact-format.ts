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

const LANGUAGE_EXTENSIONS: Record<string, string> = {
	javascript: '.js',
	typescript: '.ts',
	python: '.py',
	java: '.java',
	kotlin: '.kt',
	go: '.go',
	rust: '.rs',
	c: '.c',
	cpp: '.cpp',
	csharp: '.cs',
	swift: '.swift',
	ruby: '.rb',
	php: '.php',
	html: '.html',
	css: '.css',
	scss: '.scss',
	less: '.less',
	json: '.json',
	yaml: '.yaml',
	yml: '.yml',
	xml: '.xml',
	sql: '.sql',
	bash: '.sh',
	shell: '.sh',
	sh: '.sh',
	zsh: '.zsh',
	powershell: '.ps1',
	dockerfile: '.dockerfile',
	markdown: '.md',
	toml: '.toml',
	lua: '.lua',
	perl: '.pl',
	r: '.r',
	scala: '.scala',
	haskell: '.hs',
	elixir: '.ex',
	clojure: '.clj',
	dart: '.dart',
	vue: '.vue',
	svelte: '.svelte',
	jsx: '.jsx',
	tsx: '.tsx',
	graphql: '.graphql',
	proto: '.proto',
	terraform: '.tf',
	groovy: '.groovy',
	makefile: 'Makefile'
};

const formats: Record<string, { label: string; extension: string; mime?: string }> = {
	code: { label: 'code', extension: '.txt' },
	document: { label: 'document', extension: '.html', mime: 'text/html;charset=utf-8' },
	plain_document: { label: 'document', extension: '.txt' },
	formatted_document: { label: 'document', extension: '.md', mime: 'text/markdown;charset=utf-8' },
	rich_document: { label: 'document', extension: '.md', mime: 'text/markdown;charset=utf-8' },
	data_table: { label: 'data table', extension: '.json', mime: 'application/json' },
	image: { label: 'image', extension: '.txt' },
	diagram: { label: 'diagram', extension: '.mmd' },
	chart: { label: 'chart', extension: '.json', mime: 'application/json' },
	spreadsheet: { label: 'spreadsheet', extension: '.json', mime: 'application/json' },
	interactive_component: {
		label: 'component',
		extension: '.html',
		mime: 'text/html;charset=utf-8'
	},
	vector_graphic: { label: 'graphic', extension: '.svg', mime: 'image/svg+xml;charset=utf-8' }
};

// This only controls progressive display. It never authorizes an active preview.
export function progressiveSource(type: string | null, language: string | null, source: string) {
	if (!source.trimStart()) return false;
	if (type === 'code' || type === 'formatted_document' || type === 'rich_document') return true;
	if (type !== 'document') return false;
	return !/^(?:html|text\/html|xhtml)$/i.test(language?.trim() ?? '') && !/^\s*</.test(source);
}

// A page or app may fall back to a less powerful renderer.
// Never interpret a code sample or a Markdown artifact as a web page.
export function artifactPresentation(
	type: string | null,
	language: string | null,
	source: string,
	pending = false
) {
	if (type !== 'document' && type !== 'interactive_component') return type;
	if (pending) return 'plain_document';

	const hint = language?.trim().toLowerCase();
	const markdown = hint === 'markdown' || hint === 'md' || hint === 'text/markdown';
	// A fenced example inside an application envelope is still source.
	if (type === 'interactive_component') {
		return markdown || !/^\s*</.test(source) ? 'plain_document' : type;
	}
	const prose =
		/^ {0,3}(?:#{1,6}[ \t]|[-*+>][ \t]|\d+[.)][ \t]|```|~~~)/m.test(source) ||
		/\*\*[^*\n]+\*\*|\[[^[\]\n]+\]\(/.test(source);
	if (/<\/?[a-z][^<>\n]*>|<!doctype\b/i.test(source)) {
		if (markdown || prose) return 'plain_document';
		const page =
			/^\s*<(?:!doctype\s+html\b|(?:html|head|body|main|article|section|div|header|h[1-6]|p|table|ul|ol|style)(?:\s|>))/i;
		return page.test(source) ? 'document' : 'plain_document';
	}
	return markdown || prose ? 'formatted_document' : 'plain_document';
}

export function getArtifactTypeLabel(type: string | null): string {
	return formats[type ?? '']?.label ?? 'artifact';
}

export function artifactDownload(
	title: string | null,
	type: string | null,
	language: string | null
) {
	const format = formats[type ?? ''];
	const key = type === 'code' ? language?.trim().toLowerCase() : null;
	const extension =
		key && /^[a-z0-9_+-]+$/.test(key)
			? Object.hasOwn(LANGUAGE_EXTENSIONS, key)
				? LANGUAGE_EXTENSIONS[key]
				: '.' + key
			: (format?.extension ?? '.txt');
	const safeTitle = (title ?? 'artifact').replace(/[^a-zA-Z0-9_-]/g, '_');
	return { filename: safeTitle + extension, mime: format?.mime ?? 'text/plain;charset=utf-8' };
}

export function downloadSource(
	source: string,
	title: string | null,
	type: string | null,
	language: string | null,
	pending = false
) {
	const presentation = artifactPresentation(type, language, source, pending);
	const { filename, mime } = artifactDownload(title, presentation, language);
	const url = URL.createObjectURL(new Blob([source], { type: mime }));
	const a = document.createElement('a');
	a.href = url;
	a.download = filename;
	document.body.appendChild(a);
	a.click();
	a.remove();
	URL.revokeObjectURL(url);
}

export const MAX_DISPLAY_SIZE = 512_000;

export function artifactPreview(source: string): string {
	if (source.length <= MAX_DISPLAY_SIZE) return source;
	const lineEnd = source.lastIndexOf('\n', MAX_DISPLAY_SIZE - 1) + 1;
	let end = lineEnd > MAX_DISPLAY_SIZE * 0.9 ? lineEnd : MAX_DISPLAY_SIZE;
	const last = source.charCodeAt(end - 1);
	if (last >= 0xd800 && last <= 0xdbff) end--;
	return source.slice(0, end);
}
