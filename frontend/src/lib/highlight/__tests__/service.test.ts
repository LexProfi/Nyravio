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

import { describe, it, expect, vi, beforeEach } from 'vitest';

const mockCodeToHtml = vi.fn();
const mockGetLoadedLanguages = vi.fn();
const mockLoadLanguage = vi.fn();
const mockDispose = vi.fn();

const mockHighlighter = {
	codeToHtml: mockCodeToHtml,
	getLoadedLanguages: mockGetLoadedLanguages,
	loadLanguage: mockLoadLanguage,
	dispose: mockDispose
};

vi.mock('shiki/bundle/full', () => ({
	createHighlighter: vi.fn().mockResolvedValue(mockHighlighter)
}));

beforeEach(() => {
	vi.clearAllMocks();
	mockGetLoadedLanguages.mockReturnValue(['javascript', 'typescript', 'python']);
});

describe('highlightCode', () => {
	it('returns null for null language', async () => {
		const { highlightCode } = await import('../service.ts');
		const result = await highlightCode('const x = 1;', null);
		expect(result).toBeNull();
	});

	it('returns null for empty string language', async () => {
		const { highlightCode } = await import('../service.ts');
		const result = await highlightCode('const x = 1;', '');
		expect(result).toBeNull();
	});

	it('highlights code with preloaded language', async () => {
		mockCodeToHtml.mockReturnValue(
			'<pre class="shiki"><code><span class="line"><span style="--shiki-light:#D73A49;--shiki-dark:#F97583">const</span></span></code></pre>'
		);

		const { highlightCode } = await import('../service.ts');
		const result = await highlightCode('const x = 1;', 'javascript');

		expect(result).toBe(
			'<span class="line"><span style="--shiki-light:#D73A49;--shiki-dark:#F97583">const</span></span>'
		);
		expect(mockLoadLanguage).not.toHaveBeenCalled();
	});

	it('loads language on demand when not preloaded', async () => {
		mockGetLoadedLanguages.mockReturnValue(['javascript']);
		mockLoadLanguage.mockResolvedValue(undefined);
		mockCodeToHtml.mockReturnValue(
			'<pre class="shiki"><code><span class="line">code</span></code></pre>'
		);

		const { highlightCode } = await import('../service.ts');
		const result = await highlightCode('package main', 'go');

		expect(mockLoadLanguage).toHaveBeenCalledWith('go');
		expect(result).toBe('<span class="line">code</span>');
	});

	it('returns null when language loading fails', async () => {
		mockGetLoadedLanguages.mockReturnValue([]);
		mockLoadLanguage.mockRejectedValue(new Error('Unknown language'));

		const { highlightCode } = await import('../service.ts');
		const result = await highlightCode('some code', 'nonexistent-lang');

		expect(result).toBeNull();
	});

	it('normalizes language to lowercase', async () => {
		mockCodeToHtml.mockReturnValue(
			'<pre class="shiki"><code><span class="line">x</span></code></pre>'
		);

		const { highlightCode } = await import('../service.ts');
		await highlightCode('x = 1', 'Python');

		expect(mockCodeToHtml).toHaveBeenCalledWith(
			'x = 1',
			expect.objectContaining({ lang: 'python' })
		);
	});

	it('passes dual theme configuration to codeToHtml', async () => {
		mockCodeToHtml.mockReturnValue('<pre class="shiki"><code>x</code></pre>');

		const { highlightCode } = await import('../service.ts');
		await highlightCode('x', 'javascript');

		expect(mockCodeToHtml).toHaveBeenCalledWith(
			'x',
			expect.objectContaining({
				themes: { light: 'github-light', dark: 'github-dark' },
				defaultColor: false
			})
		);
	});
});

describe('extractInnerHtml edge cases', () => {
	it('strips pre with multiple attributes', async () => {
		mockCodeToHtml.mockReturnValue(
			'<pre class="shiki shiki-themes github-light github-dark" style="--shiki-light:#24292e" tabindex="0"><code><span class="line">test</span></code></pre>'
		);

		const { highlightCode } = await import('../service.ts');
		const result = await highlightCode('test', 'javascript');

		expect(result).toBe('<span class="line">test</span>');
		expect(result).not.toContain('<pre');
		expect(result).not.toContain('</pre>');
		expect(result).not.toContain('<code');
	});

	it('handles multiline content correctly', async () => {
		mockCodeToHtml.mockReturnValue(
			'<pre class="shiki"><code><span class="line">line1</span>\n<span class="line">line2</span></code></pre>'
		);

		const { highlightCode } = await import('../service.ts');
		const result = await highlightCode('line1\nline2', 'javascript');

		expect(result).toBe('<span class="line">line1</span>\n<span class="line">line2</span>');
	});
});
