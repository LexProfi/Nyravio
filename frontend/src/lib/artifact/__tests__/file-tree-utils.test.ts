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
import type { ArtifactFile } from '../types.ts';
import {
	buildFileTree,
	resolveLanguageFromPath,
	resolveRendererKind,
	formatFileSize,
	detectEntryPoint,
	getFileExtension,
	isImageFile,
	resolveFileReferences,
	getFileIconKind,
	collectAllPaths
} from '../file-tree-utils.ts';

function makeFile(path: string, content = ''): ArtifactFile {
	return { path, contentType: null, content };
}

describe('getFileExtension', () => {
	it('extracts extension from simple filename', () => {
		expect(getFileExtension('app.js')).toBe('.js');
	});

	it('extracts extension from path', () => {
		expect(getFileExtension('src/components/App.svelte')).toBe('.svelte');
	});

	it('returns empty for no extension', () => {
		expect(getFileExtension('Makefile')).toBe('');
		expect(getFileExtension('src/Dockerfile')).toBe('');
	});

	it('handles dotfiles', () => {
		expect(getFileExtension('.gitignore')).toBe('');
		expect(getFileExtension('.env')).toBe('');
	});

	it('lowercases extension', () => {
		expect(getFileExtension('README.MD')).toBe('.md');
	});

	it('returns last extension for double extensions', () => {
		expect(getFileExtension('archive.tar.gz')).toBe('.gz');
	});
});

describe('resolveLanguageFromPath', () => {
	it('resolves common extensions', () => {
		expect(resolveLanguageFromPath('app.js')).toBe('javascript');
		expect(resolveLanguageFromPath('main.py')).toBe('python');
		expect(resolveLanguageFromPath('index.ts')).toBe('typescript');
		expect(resolveLanguageFromPath('style.css')).toBe('css');
		expect(resolveLanguageFromPath('page.html')).toBe('html');
		expect(resolveLanguageFromPath('data.json')).toBe('json');
		expect(resolveLanguageFromPath('config.yaml')).toBe('yaml');
		expect(resolveLanguageFromPath('script.sh')).toBe('bash');
	});

	it('handles special filenames', () => {
		expect(resolveLanguageFromPath('Dockerfile')).toBe('dockerfile');
		expect(resolveLanguageFromPath('Makefile')).toBe('makefile');
		expect(resolveLanguageFromPath('src/Dockerfile')).toBe('dockerfile');
		expect(resolveLanguageFromPath('Dockerfile.prod')).toBe('dockerfile');
	});

	it('returns null for unknown extensions', () => {
		expect(resolveLanguageFromPath('image.png')).toBeNull();
		expect(resolveLanguageFromPath('data.bin')).toBeNull();
	});

	it('handles nested paths', () => {
		expect(resolveLanguageFromPath('src/lib/utils/helper.ts')).toBe('typescript');
	});

	it('handles module variants', () => {
		expect(resolveLanguageFromPath('module.mjs')).toBe('javascript');
		expect(resolveLanguageFromPath('module.cjs')).toBe('javascript');
		expect(resolveLanguageFromPath('module.mts')).toBe('typescript');
	});
});

describe('resolveRendererKind', () => {
	it('detects image files', () => {
		expect(resolveRendererKind('photo.png', null)).toBe('image');
		expect(resolveRendererKind('bg.jpg', null)).toBe('image');
		expect(resolveRendererKind('icon.webp', null)).toBe('image');
	});

	it('detects SVG files', () => {
		expect(resolveRendererKind('logo.svg', null)).toBe('svg');
	});

	it('detects markdown files', () => {
		expect(resolveRendererKind('README.md', null)).toBe('markdown');
		expect(resolveRendererKind('docs.mdx', null)).toBe('markdown');
	});

	it('detects HTML files', () => {
		expect(resolveRendererKind('index.html', null)).toBe('html');
		expect(resolveRendererKind('page.htm', null)).toBe('html');
	});

	it('detects data table files', () => {
		expect(resolveRendererKind('data.csv', null)).toBe('data_table');
		expect(resolveRendererKind('data.tsv', null)).toBe('data_table');
	});

	it('falls back to code for programming files', () => {
		expect(resolveRendererKind('app.js', null)).toBe('code');
		expect(resolveRendererKind('main.py', null)).toBe('code');
		expect(resolveRendererKind('style.css', null)).toBe('code');
	});

	it('uses contentType as fallback', () => {
		expect(resolveRendererKind('unknown', 'image/png')).toBe('image');
		expect(resolveRendererKind('unknown', 'image/svg+xml')).toBe('svg');
		expect(resolveRendererKind('unknown', 'text/html')).toBe('html');
		expect(resolveRendererKind('unknown', 'text/markdown')).toBe('markdown');
		expect(resolveRendererKind('unknown', 'text/csv')).toBe('data_table');
	});

	it('defaults to code for unknown', () => {
		expect(resolveRendererKind('unknown', null)).toBe('code');
		expect(resolveRendererKind('data.bin', null)).toBe('code');
	});
});

describe('isImageFile', () => {
	it('returns true for image extensions', () => {
		expect(isImageFile('photo.png')).toBe(true);
		expect(isImageFile('bg.jpg')).toBe(true);
		expect(isImageFile('icon.gif')).toBe(true);
		expect(isImageFile('banner.webp')).toBe(true);
	});

	it('returns false for non-image files', () => {
		expect(isImageFile('app.js')).toBe(false);
		expect(isImageFile('logo.svg')).toBe(false);
		expect(isImageFile('style.css')).toBe(false);
	});
});

describe('formatFileSize', () => {
	it('formats bytes', () => {
		expect(formatFileSize(0)).toBe('0 B');
		expect(formatFileSize(500)).toBe('500 B');
		expect(formatFileSize(1023)).toBe('1023 B');
	});

	it('formats kilobytes', () => {
		expect(formatFileSize(1024)).toBe('1.0 KB');
		expect(formatFileSize(5120)).toBe('5.0 KB');
		expect(formatFileSize(10240)).toBe('10 KB');
		expect(formatFileSize(102400)).toBe('100 KB');
	});

	it('formats megabytes', () => {
		expect(formatFileSize(1048576)).toBe('1.0 MB');
		expect(formatFileSize(2097152)).toBe('2.0 MB');
	});
});

describe('buildFileTree', () => {
	it('handles empty file list', () => {
		expect(buildFileTree([])).toEqual([]);
	});

	it('handles root-level files', () => {
		const files = [makeFile('README.md'), makeFile('package.json')];
		const tree = buildFileTree(files);
		expect(tree).toHaveLength(2);
		expect(tree[0].name).toBe('package.json');
		expect(tree[1].name).toBe('README.md');
		expect(tree[0].isDirectory).toBe(false);
	});

	it('creates nested directory structure', () => {
		const files = [
			makeFile('src/index.ts'),
			makeFile('src/utils/helper.ts'),
			makeFile('README.md')
		];
		const tree = buildFileTree(files);
		// root: src/ (dir), README.md (file) — dirs first
		expect(tree).toHaveLength(2);
		expect(tree[0].name).toBe('src');
		expect(tree[0].isDirectory).toBe(true);
		expect(tree[0].children).toHaveLength(2);
		// src children: utils/ (dir), index.ts (file)
		expect(tree[0].children[0].name).toBe('utils');
		expect(tree[0].children[0].isDirectory).toBe(true);
		expect(tree[0].children[1].name).toBe('index.ts');
		expect(tree[0].children[1].isDirectory).toBe(false);
		// utils children: helper.ts
		expect(tree[0].children[0].children[0].name).toBe('helper.ts');
	});

	it('sorts directories before files, then alphabetically', () => {
		const files = [
			makeFile('zebra.txt'),
			makeFile('src/b.ts'),
			makeFile('src/a.ts'),
			makeFile('alpha.txt'),
			makeFile('lib/index.ts')
		];
		const tree = buildFileTree(files);
		// Dirs first: lib/, src/, then files: alpha.txt, zebra.txt
		expect(tree.map((n) => n.name)).toEqual(['lib', 'src', 'alpha.txt', 'zebra.txt']);
		// Inside src: a.ts, b.ts
		const src = tree.find((n) => n.name === 'src')!;
		expect(src.children.map((n) => n.name)).toEqual(['a.ts', 'b.ts']);
	});

	it('strips leading slashes from paths', () => {
		const files = [makeFile('/src/app.js')];
		const tree = buildFileTree(files);
		expect(tree[0].name).toBe('src');
		expect(tree[0].children[0].path).toBe('src/app.js');
	});

	it('skips empty paths', () => {
		const files = [makeFile(''), makeFile('app.js')];
		const tree = buildFileTree(files);
		expect(tree).toHaveLength(1);
		expect(tree[0].name).toBe('app.js');
	});

	it('attaches file reference to leaf nodes', () => {
		const file = makeFile('src/app.js', 'console.log("hello")');
		const tree = buildFileTree([file]);
		expect(tree[0].children[0].file).toBe(file);
	});

	it('handles deeply nested paths', () => {
		const files = [makeFile('a/b/c/d/e.txt')];
		const tree = buildFileTree(files);
		expect(tree[0].name).toBe('a');
		expect(tree[0].children[0].name).toBe('b');
		expect(tree[0].children[0].children[0].name).toBe('c');
		expect(tree[0].children[0].children[0].children[0].name).toBe('d');
		expect(tree[0].children[0].children[0].children[0].children[0].name).toBe('e.txt');
	});
});

describe('detectEntryPoint', () => {
	it('returns null for empty list', () => {
		expect(detectEntryPoint([])).toBeNull();
	});

	it('finds index.html at root', () => {
		const files = [makeFile('index.html'), makeFile('src/app.js')];
		expect(detectEntryPoint(files)).toBe('index.html');
	});

	it('finds any .html at root if no index.html', () => {
		const files = [makeFile('app.html'), makeFile('src/app.js')];
		expect(detectEntryPoint(files)).toBe('app.html');
	});

	it('finds index.html at depth if no root html', () => {
		const files = [makeFile('src/app.js'), makeFile('public/index.html')];
		expect(detectEntryPoint(files)).toBe('public/index.html');
	});

	it('prefers root index.html over other root html', () => {
		const files = [makeFile('about.html'), makeFile('index.html')];
		expect(detectEntryPoint(files)).toBe('index.html');
	});

	it('returns null when no html files', () => {
		const files = [makeFile('src/app.js'), makeFile('README.md')];
		expect(detectEntryPoint(files)).toBeNull();
	});

	it('strips leading slash when matching', () => {
		const files = [makeFile('/index.html')];
		expect(detectEntryPoint(files)).toBe('index.html');
	});
});

describe('resolveFileReferences', () => {
	const files: ArtifactFile[] = [
		{ path: 'index.html', contentType: 'text/html', content: '' },
		{ path: 'style.css', contentType: 'text/css', content: 'body { color: red; }' },
		{ path: 'app.js', contentType: null, content: 'console.log("hi");' },
		{ path: 'logo.png', contentType: 'image/png', content: 'PNG_DATA' }
	];

	it('inlines stylesheet link tags', () => {
		const html = '<link rel="stylesheet" href="style.css">';
		const result = resolveFileReferences(html, files, '');
		expect(result).toContain('<style>');
		expect(result).toContain('body { color: red; }');
		expect(result).not.toContain('<link');
	});

	it('inlines stylesheet with href before rel', () => {
		const html = '<link href="style.css" rel="stylesheet">';
		const result = resolveFileReferences(html, files, '');
		expect(result).toContain('<style>');
		expect(result).toContain('body { color: red; }');
	});

	it('inlines script src tags', () => {
		const html = '<script src="app.js"></script>';
		const result = resolveFileReferences(html, files, '');
		expect(result).toContain('<script>');
		expect(result).toContain('console.log("hi");');
		expect(result).not.toContain('src=');
	});

	it('converts local image src to data URI', () => {
		const html = '<img src="logo.png">';
		const result = resolveFileReferences(html, files, '');
		expect(result).toContain('data:image/png;base64,');
		expect(result).not.toContain('src="logo.png"');
	});

	it('preserves external URLs', () => {
		const html = '<script src="https://cdn.example.com/lib.js"></script>';
		const result = resolveFileReferences(html, files, '');
		expect(result).toContain('https://cdn.example.com/lib.js');
	});

	it('preserves data URIs', () => {
		const html = '<img src="data:image/png;base64,abc">';
		const result = resolveFileReferences(html, files, '');
		expect(result).toContain('data:image/png;base64,abc');
	});

	it('leaves unresolvable references unchanged', () => {
		const html = '<script src="missing.js"></script>';
		const result = resolveFileReferences(html, files, '');
		expect(result).toContain('src="missing.js"');
	});

	it('resolves relative paths from subdirectory', () => {
		const subFiles: ArtifactFile[] = [
			{ path: 'public/index.html', contentType: 'text/html', content: '' },
			{ path: 'public/css/style.css', contentType: 'text/css', content: 'h1 { color: blue; }' }
		];
		const html = '<link rel="stylesheet" href="css/style.css">';
		const result = resolveFileReferences(html, subFiles, 'public');
		expect(result).toContain('h1 { color: blue; }');
	});

	it('resolves parent directory references', () => {
		const subFiles: ArtifactFile[] = [
			{ path: 'pages/about.html', contentType: 'text/html', content: '' },
			{ path: 'shared.css', contentType: 'text/css', content: '.shared {}' }
		];
		const html = '<link rel="stylesheet" href="../shared.css">';
		const result = resolveFileReferences(html, subFiles, 'pages');
		expect(result).toContain('.shared {}');
	});

	it('preserves script type="module" when inlining', () => {
		const moduleFiles: ArtifactFile[] = [
			{ path: 'index.html', contentType: 'text/html', content: '' },
			{ path: 'app.js', contentType: null, content: 'export default 42;' }
		];
		const html =
			'<!DOCTYPE html><html><head></head><body><script type="module" src="app.js"></script></body></html>';
		const result = resolveFileReferences(html, moduleFiles, '');
		expect(result).toContain('type="module"');
		expect(result).toContain('export default 42;');
		expect(result).not.toContain('src="app.js"');
	});

	it('strips async and defer from inlined scripts (no effect on inline)', () => {
		const deferFiles: ArtifactFile[] = [
			{ path: 'index.html', contentType: 'text/html', content: '' },
			{ path: 'analytics.js', contentType: null, content: 'track();' }
		];
		const html =
			'<!DOCTYPE html><html><head></head><body><script defer async src="analytics.js"></script></body></html>';
		const result = resolveFileReferences(html, deferFiles, '');
		// async/defer are meaningless for inline scripts — they should be stripped
		expect(result).not.toMatch(/\bdefer\b/);
		expect(result).not.toMatch(/\basync\b/);
		expect(result).toContain('track();');
	});

	it('preserves body attributes in serialized output', () => {
		const bodyFiles: ArtifactFile[] = [
			{ path: 'index.html', contentType: 'text/html', content: '' },
			{ path: 'style.css', contentType: 'text/css', content: 'body {}' }
		];
		const html =
			'<!DOCTYPE html><html><head><link rel="stylesheet" href="style.css"></head><body class="dark" data-page="home"><p>content</p></body></html>';
		const result = resolveFileReferences(html, bodyFiles, '');
		expect(result).toContain('class="dark"');
		expect(result).toContain('data-page="home"');
	});
});

describe('getFileIconKind', () => {
	it('returns image for image files', () => {
		expect(getFileIconKind('photo.png')).toBe('image');
		expect(getFileIconKind('logo.svg')).toBe('image');
	});

	it('returns markdown for .md files', () => {
		expect(getFileIconKind('README.md')).toBe('markdown');
	});

	it('returns markup for HTML and frameworks', () => {
		expect(getFileIconKind('index.html')).toBe('markup');
		expect(getFileIconKind('App.svelte')).toBe('markup');
		expect(getFileIconKind('App.vue')).toBe('markup');
		expect(getFileIconKind('App.jsx')).toBe('markup');
		expect(getFileIconKind('App.tsx')).toBe('markup');
	});

	it('returns style for CSS files', () => {
		expect(getFileIconKind('main.css')).toBe('style');
		expect(getFileIconKind('vars.scss')).toBe('style');
	});

	it('returns config for config files', () => {
		expect(getFileIconKind('package.json')).toBe('config');
		expect(getFileIconKind('config.yaml')).toBe('config');
		expect(getFileIconKind('settings.toml')).toBe('config');
	});

	it('returns data for CSV/TSV', () => {
		expect(getFileIconKind('data.csv')).toBe('data');
	});

	it('returns code for programming files', () => {
		expect(getFileIconKind('app.js')).toBe('code');
		expect(getFileIconKind('main.py')).toBe('code');
	});

	it('returns generic for unknown', () => {
		expect(getFileIconKind('data.bin')).toBe('generic');
	});

	it('returns code for special filenames with language', () => {
		expect(getFileIconKind('Makefile')).toBe('code');
		expect(getFileIconKind('Dockerfile')).toBe('code');
	});
});

describe('collectAllPaths', () => {
	it('collects all paths from tree', () => {
		const files = [makeFile('src/a.ts'), makeFile('src/b.ts'), makeFile('README.md')];
		const tree = buildFileTree(files);
		const paths = collectAllPaths(tree);
		expect(paths).toContain('src');
		expect(paths).toContain('src/a.ts');
		expect(paths).toContain('src/b.ts');
		expect(paths).toContain('README.md');
		expect(paths).toHaveLength(4);
	});
});
