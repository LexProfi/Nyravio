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

import type { ArtifactFile } from './types.ts';

export interface FileTreeNode {
	name: string;
	path: string;
	isDirectory: boolean;
	children: FileTreeNode[];
	file?: ArtifactFile;
}

export type RendererKind = 'code' | 'markdown' | 'image' | 'svg' | 'html' | 'data_table';

// Extension → language identifier (inverted from ArtifactCanvas LANGUAGE_EXTENSIONS)
const EXTENSION_TO_LANGUAGE: Record<string, string> = {
	'.js': 'javascript',
	'.mjs': 'javascript',
	'.cjs': 'javascript',
	'.jsx': 'jsx',
	'.ts': 'typescript',
	'.mts': 'typescript',
	'.cts': 'typescript',
	'.tsx': 'tsx',
	'.py': 'python',
	'.java': 'java',
	'.kt': 'kotlin',
	'.kts': 'kotlin',
	'.go': 'go',
	'.rs': 'rust',
	'.c': 'c',
	'.h': 'c',
	'.cpp': 'cpp',
	'.cc': 'cpp',
	'.cxx': 'cpp',
	'.hpp': 'cpp',
	'.cs': 'csharp',
	'.swift': 'swift',
	'.rb': 'ruby',
	'.php': 'php',
	'.html': 'html',
	'.htm': 'html',
	'.css': 'css',
	'.scss': 'scss',
	'.less': 'less',
	'.json': 'json',
	'.yaml': 'yaml',
	'.yml': 'yaml',
	'.xml': 'xml',
	'.sql': 'sql',
	'.sh': 'bash',
	'.bash': 'bash',
	'.zsh': 'zsh',
	'.ps1': 'powershell',
	'.dockerfile': 'dockerfile',
	'.md': 'markdown',
	'.mdx': 'markdown',
	'.toml': 'toml',
	'.lua': 'lua',
	'.pl': 'perl',
	'.r': 'r',
	'.scala': 'scala',
	'.hs': 'haskell',
	'.ex': 'elixir',
	'.exs': 'elixir',
	'.clj': 'clojure',
	'.dart': 'dart',
	'.vue': 'vue',
	'.svelte': 'svelte',
	'.graphql': 'graphql',
	'.gql': 'graphql',
	'.proto': 'proto',
	'.tf': 'terraform',
	'.groovy': 'groovy',
	'.gradle': 'groovy',
	'.ini': 'ini',
	'.cfg': 'ini',
	'.env': 'ini',
	'.properties': 'properties'
};

const IMAGE_EXTENSIONS = new Set([
	'.png',
	'.jpg',
	'.jpeg',
	'.gif',
	'.webp',
	'.bmp',
	'.ico',
	'.avif'
]);

const SVG_EXTENSIONS = new Set(['.svg']);

const MARKDOWN_EXTENSIONS = new Set(['.md', '.mdx', '.markdown']);

const HTML_EXTENSIONS = new Set(['.html', '.htm']);

const DATA_EXTENSIONS = new Set(['.csv', '.tsv']);

export function getFileExtension(path: string): string {
	const lastSlash = path.lastIndexOf('/');
	const filename = lastSlash >= 0 ? path.slice(lastSlash + 1) : path;
	const dot = filename.lastIndexOf('.');
	if (dot <= 0) return '';
	return filename.slice(dot).toLowerCase();
}

export function resolveLanguageFromPath(path: string): string | null {
	const basename = path.split('/').pop() ?? '';
	// Special filenames
	const lower = basename.toLowerCase();
	if (lower === 'dockerfile' || lower.startsWith('dockerfile.')) return 'dockerfile';
	if (lower === 'makefile' || lower === 'gnumakefile') return 'makefile';

	const ext = getFileExtension(path);
	if (!ext) return null;
	return EXTENSION_TO_LANGUAGE[ext] ?? null;
}

export function resolveRendererKind(path: string, contentType: string | null): RendererKind {
	const ext = getFileExtension(path);

	if (IMAGE_EXTENSIONS.has(ext)) return 'image';
	if (SVG_EXTENSIONS.has(ext)) return 'svg';
	if (MARKDOWN_EXTENSIONS.has(ext)) return 'markdown';
	if (HTML_EXTENSIONS.has(ext)) return 'html';
	if (DATA_EXTENSIONS.has(ext)) return 'data_table';

	// Fall back to contentType
	if (contentType) {
		if (contentType.startsWith('image/svg')) return 'svg';
		if (contentType.startsWith('image/')) return 'image';
		if (contentType === 'text/html') return 'html';
		if (contentType === 'text/markdown') return 'markdown';
		if (contentType === 'text/csv') return 'data_table';
	}

	return 'code';
}

export function isImageFile(path: string): boolean {
	return IMAGE_EXTENSIONS.has(getFileExtension(path));
}

export function formatFileSize(bytes: number): string {
	if (bytes < 1024) return `${bytes} B`;
	if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(bytes < 10240 ? 1 : 0)} KB`;
	return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function buildFileTree(files: ArtifactFile[]): FileTreeNode[] {
	const root: FileTreeNode[] = [];
	const dirMap = new Map<string, FileTreeNode>();

	function ensureDirectory(dirPath: string): FileTreeNode {
		const existing = dirMap.get(dirPath);
		if (existing) return existing;

		const parts = dirPath.split('/');
		const name = parts[parts.length - 1];
		const node: FileTreeNode = {
			name,
			path: dirPath,
			isDirectory: true,
			children: []
		};
		dirMap.set(dirPath, node);

		if (parts.length === 1) {
			root.push(node);
		} else {
			const parentPath = parts.slice(0, -1).join('/');
			const parent = ensureDirectory(parentPath);
			parent.children.push(node);
		}

		return node;
	}

	for (const file of files) {
		// Normalize: strip leading slash
		const path = file.path.replace(/^\/+/, '');
		if (!path) continue;

		const parts = path.split('/');
		const fileName = parts[parts.length - 1];

		const fileNode: FileTreeNode = {
			name: fileName,
			path,
			isDirectory: false,
			children: [],
			file
		};

		if (parts.length === 1) {
			root.push(fileNode);
		} else {
			const dirPath = parts.slice(0, -1).join('/');
			const parent = ensureDirectory(dirPath);
			parent.children.push(fileNode);
		}
	}

	// Sort recursively: directories first, then alphabetical
	function sortNodes(nodes: FileTreeNode[]): void {
		nodes.sort((a, b) => {
			if (a.isDirectory !== b.isDirectory) return a.isDirectory ? -1 : 1;
			return a.name.localeCompare(b.name, undefined, { sensitivity: 'base' });
		});
		for (const node of nodes) {
			if (node.children.length > 0) sortNodes(node.children);
		}
	}

	sortNodes(root);
	return root;
}

export function detectEntryPoint(files: ArtifactFile[]): string | null {
	// 1. index.html at root
	for (const file of files) {
		const normalized = file.path.replace(/^\/+/, '');
		if (normalized === 'index.html') return normalized;
	}
	// 2. Any .html file at root
	for (const file of files) {
		const normalized = file.path.replace(/^\/+/, '');
		if (!normalized.includes('/') && normalized.endsWith('.html')) return normalized;
	}
	// 3. index.html at any depth
	for (const file of files) {
		const normalized = file.path.replace(/^\/+/, '');
		if (normalized.endsWith('/index.html') || normalized === 'index.html') return normalized;
	}
	return null;
}

export function resolveFileReferences(
	html: string,
	files: ArtifactFile[],
	entryDir: string
): string {
	const fileMap = new Map<string, ArtifactFile>();
	for (const f of files) {
		fileMap.set(f.path.replace(/^\/+/, ''), f);
	}

	function resolvePath(ref: string): string {
		if (ref.startsWith('http://') || ref.startsWith('https://') || ref.startsWith('data:')) {
			return ref;
		}
		// Resolve relative to entry directory
		const base = entryDir ? entryDir + '/' : '';
		const parts = (base + ref).split('/');
		const resolved: string[] = [];
		for (const part of parts) {
			if (part === '.' || part === '') continue;
			if (part === '..') {
				resolved.pop();
			} else {
				resolved.push(part);
			}
		}
		return resolved.join('/');
	}

	function lookupFile(ref: string): ArtifactFile | undefined {
		const resolved = resolvePath(ref);
		return fileMap.get(resolved);
	}

	function toDataUri(content: string, mimeType: string): string {
		return `data:${mimeType};base64,${btoa(unescape(encodeURIComponent(content)))}`;
	}

	// DOMParser.parseFromString('text/html') creates an inert document:
	// - Scripts are NOT executed (per WHATWG parsing spec).
	// - Inline event handlers (onclick, onerror) are NOT attached.
	// - Resource loading (img src, link href, etc.) does NOT occur in
	//   standards-compliant browsers. Note: some older WebKit versions
	//   may preload resources; this is a browser bug, not spec behavior.
	// - The resulting DOM is suitable for read/modify/serialize workflows
	//   on untrusted content before placing it in a sandboxed iframe.
	const parser = new DOMParser();
	const doc = parser.parseFromString(html, 'text/html');

	const IMAGE_MIME: Record<string, string> = {
		'.png': 'image/png',
		'.jpg': 'image/jpeg',
		'.jpeg': 'image/jpeg',
		'.gif': 'image/gif',
		'.webp': 'image/webp',
		'.svg': 'image/svg+xml',
		'.ico': 'image/x-icon',
		'.avif': 'image/avif',
		'.bmp': 'image/bmp'
	};

	// Inline <link rel="stylesheet" href="..."> → <style>
	for (const link of Array.from(doc.querySelectorAll('link[rel="stylesheet"][href]'))) {
		const href = link.getAttribute('href');
		if (!href) continue;
		const file = lookupFile(href);
		if (!file) continue;
		const style = doc.createElement('style');
		style.textContent = `/* ${href} */\n${file.content}`;
		link.replaceWith(style);
	}

	// Inline <script src="..."> → <script> with file content.
	// Copies meaningful attributes (e.g. type="module") but strips async/defer
	// which are only effective on external scripts — they have no effect on
	// inline scripts per the HTML spec, and keeping them would falsely imply
	// the original loading semantics are preserved after inlining.
	for (const script of Array.from(doc.querySelectorAll('script[src]'))) {
		const src = script.getAttribute('src');
		if (!src) continue;
		const file = lookupFile(src);
		if (!file) continue;
		const inline = doc.createElement('script');
		for (const attr of Array.from(script.attributes)) {
			if (attr.name === 'src' || attr.name === 'async' || attr.name === 'defer') continue;
			inline.setAttribute(attr.name, attr.value);
		}
		inline.textContent = `/* ${src} */\n${file.content}`;
		script.replaceWith(inline);
	}

	// Replace <img src="..."> with data URIs for local images
	for (const img of Array.from(doc.querySelectorAll('img[src]'))) {
		const src = img.getAttribute('src');
		if (!src) continue;
		if (src.startsWith('data:') || src.startsWith('http://') || src.startsWith('https://')) {
			continue;
		}
		const file = lookupFile(src);
		if (!file) continue;
		const ext = getFileExtension(src);
		const mime = IMAGE_MIME[ext] ?? 'application/octet-stream';
		img.setAttribute('src', toDataUri(file.content, mime));
	}

	// Serialize using the DOM's own outerHTML, which correctly handles attribute
	// escaping (including &, ", <, > in values), entity encoding in text nodes,
	// and special element content (script/style). The doctype is extracted from
	// the original markup since DOMParser does not preserve it in outerHTML.
	const doctype = html.match(/^<!doctype[^>]*>/i)?.[0] ?? '';
	const serialized = doc.documentElement.outerHTML;
	return doctype ? `${doctype}\n${serialized}` : serialized;
}

export function getFileIconKind(
	path: string
): 'folder' | 'code' | 'markup' | 'style' | 'config' | 'image' | 'markdown' | 'data' | 'generic' {
	const ext = getFileExtension(path);
	if (IMAGE_EXTENSIONS.has(ext) || SVG_EXTENSIONS.has(ext)) return 'image';
	if (MARKDOWN_EXTENSIONS.has(ext)) return 'markdown';
	if (
		HTML_EXTENSIONS.has(ext) ||
		ext === '.svelte' ||
		ext === '.vue' ||
		ext === '.jsx' ||
		ext === '.tsx'
	)
		return 'markup';
	if (ext === '.css' || ext === '.scss' || ext === '.less' || ext === '.sass') return 'style';
	if (
		ext === '.json' ||
		ext === '.yaml' ||
		ext === '.yml' ||
		ext === '.toml' ||
		ext === '.ini' ||
		ext === '.env' ||
		ext === '.xml'
	)
		return 'config';
	if (DATA_EXTENSIONS.has(ext)) return 'data';
	if (resolveLanguageFromPath(path) !== null) return 'code';
	return 'generic';
}

export function collectAllPaths(nodes: FileTreeNode[]): string[] {
	const paths: string[] = [];
	function walk(ns: FileTreeNode[]): void {
		for (const n of ns) {
			paths.push(n.path);
			if (n.children.length > 0) walk(n.children);
		}
	}
	walk(nodes);
	return paths;
}
