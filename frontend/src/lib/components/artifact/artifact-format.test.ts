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

import { expect, it } from 'vitest';
import {
	artifactDownload,
	artifactPresentation,
	progressiveSource,
	getArtifactTypeLabel
} from './artifact-format';

it.each([
	['formatted_document', 'document', '.md', 'text/markdown;charset=utf-8'],
	['plain_document', 'document', '.txt', 'text/plain;charset=utf-8'],
	['document', 'document', '.html', 'text/html;charset=utf-8'],
	['chart', 'chart', '.json', 'application/json'],
	['spreadsheet', 'spreadsheet', '.json', 'application/json'],
	['data_table', 'data table', '.json', 'application/json'],
	['diagram', 'diagram', '.mmd', 'text/plain;charset=utf-8'],
	['interactive_component', 'component', '.html', 'text/html;charset=utf-8'],
	['image', 'image', '.txt', 'text/plain;charset=utf-8'],
	['vector_graphic', 'graphic', '.svg', 'image/svg+xml;charset=utf-8'],
	['rich_document', 'document', '.md', 'text/markdown;charset=utf-8'],
	[null, 'artifact', '.txt', 'text/plain;charset=utf-8']
])(
	'resolves %s display and download metadata independently of code language',
	(type, label, extension, mime) => {
		expect(getArtifactTypeLabel(type)).toBe(label);
		expect(artifactDownload('a/b c', type, 'typescript')).toEqual({
			filename: 'a_b_c' + extension,
			mime
		});
	}
);

it('preserves language aliases, literal suffixes and unknown language fallback', () => {
	expect(artifactDownload(null, 'code', 'TypeScript').filename).toBe('artifact.ts');
	expect(artifactDownload('Build', 'code', 'makefile').filename).toBe('BuildMakefile');
	expect(artifactDownload('main', 'code', 'Zig').filename).toBe('main.zig');
});

it.each([
	['ru', '# Заголовок\n\n1. **Проверка**', 'formatted_document'],
	['HTML', '## Heading', 'formatted_document'],
	[null, '- one\n- two', 'formatted_document'],
	[' MD ', 'Plain prose', 'formatted_document'],
	['text/markdown', 'Plain prose', 'formatted_document'],
	['en', 'Plain prose', 'plain_document'],
	['markdown', '<main>Conflict</main>', 'plain_document'],
	['ru', '<p>Привет</p>', 'document'],
	['unknown', '<html><body>Page</body></html>', 'document'],
	['text/html', '<H1>Page</H1>', 'document'],
	[null, '<!DOCTYPE html><html></html>', 'document'],
	[null, '<main>Page</main>\n# Other', 'plain_document'],
	['html', '# Notes\n<script>alert(1)</script>', 'plain_document'],
	['html', 'const s = "<p>hello</p>"', 'plain_document'],
	['html', '```html\n<h1>Demo</h1>\n```', 'plain_document'],
	['html', '<script>alert(1)</script>', 'plain_document']
])('resolves document %s with %s', (language, source, expected) => {
	expect(artifactPresentation('document', language, source)).toBe(expected);
});

it('never promotes pending or unrelated sources to web pages', () => {
	expect(
		artifactPresentation('interactive_component', 'html', '```html\n<script>test()</script>\n```')
	).toBe('plain_document');
	expect(artifactPresentation('interactive_component', 'md', '<main>Example</main>')).toBe(
		'plain_document'
	);
	expect(artifactPresentation('document', 'html', '<main>', true)).toBe('plain_document');
	for (const type of [
		'code',
		'formatted_document',
		'rich_document',
		'interactive_component',
		'vector_graphic',
		'diagram',
		'chart',
		'data_table',
		'spreadsheet',
		'image',
		'text',
		'text/html'
	]) {
		expect(artifactPresentation(type, 'html', '<main>Test</main>')).toBe(type);
	}
});

it('only streams readable documents and standalone code progressively', () => {
	for (const type of [
		null,
		'interactive_component',
		'vector_graphic',
		'diagram',
		'image',
		'chart',
		'data_table',
		'spreadsheet'
	])
		expect(progressiveSource(type, null, 'partial')).toBe(false);
	for (const partial of ['<', '  <!do', '<style>', '<main>'])
		expect(progressiveSource('document', null, partial)).toBe(false);
	expect(progressiveSource('document', 'html', 'body {')).toBe(false);
	expect(progressiveSource('document', null, 'A regular paragraph')).toBe(true);
	for (const type of ['code', 'rich_document', 'formatted_document'])
		expect(progressiveSource(type, 'html', '<main>')).toBe(true);
});
