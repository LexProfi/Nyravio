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
	formatted_document: { label: 'document', extension: '.md' },
	rich_document: { label: 'document', extension: '.md' },
	data_table: { label: 'data table', extension: '.json' },
	image: { label: 'image', extension: '.png', mime: 'image/png' },
	diagram: { label: 'diagram', extension: '.mmd' },
	chart: { label: 'chart', extension: '.json' },
	spreadsheet: { label: 'spreadsheet', extension: '.csv' },
	interactive_component: {
		label: 'component',
		extension: '.html',
		mime: 'text/html;charset=utf-8'
	},
	vector_graphic: { label: 'graphic', extension: '.svg', mime: 'image/svg+xml;charset=utf-8' }
};

export function getArtifactTypeLabel(type: string | null): string {
	return formats[type ?? '']?.label ?? 'artifact';
}

export function artifactDownload(
	title: string | null,
	type: string | null,
	language: string | null
) {
	const format = formats[type ?? ''];
	const key = type === 'code' ? language?.toLowerCase() : null;
	const extension = key ? (LANGUAGE_EXTENSIONS[key] ?? '.' + key) : (format?.extension ?? '.txt');
	const safeTitle = (title ?? 'artifact').replace(/[^a-zA-Z0-9_-]/g, '_');
	return { filename: safeTitle + extension, mime: format?.mime ?? 'text/plain;charset=utf-8' };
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
