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
import {
	SANDBOX_CSP_META,
	buildThemeInitScript,
	buildThemeListenerScript,
	wrapFragmentHtml,
	injectIntoFullHtml,
	injectIntoFullHtmlWithListener
} from '../sandbox-html.ts';

describe('SANDBOX_CSP_META', () => {
	it('blocks network requests via connect-src none', () => {
		expect(SANDBOX_CSP_META).toContain("connect-src 'none'");
	});

	it('blocks form submissions via form-action none', () => {
		expect(SANDBOX_CSP_META).toContain("form-action 'none'");
	});

	it('is a valid meta tag', () => {
		expect(SANDBOX_CSP_META).toMatch(/^<meta\s+http-equiv="Content-Security-Policy"/);
		expect(SANDBOX_CSP_META).toMatch(/">$/);
	});
});

describe('buildThemeInitScript', () => {
	it('sets data-theme attribute for dark', () => {
		const script = buildThemeInitScript('dark');
		expect(script).toContain("data-theme','dark'");
	});

	it('sets data-theme attribute for light', () => {
		const script = buildThemeInitScript('light');
		expect(script).toContain("data-theme','light'");
	});

	it('sends nyravio:rendered postMessage', () => {
		const script = buildThemeInitScript('dark');
		expect(script).toContain("type:'nyravio:rendered'");
	});

	it('listens for nyravio:theme messages', () => {
		const script = buildThemeInitScript('dark');
		expect(script).toContain("'nyravio:theme'");
	});

	it('is wrapped in script tags', () => {
		const script = buildThemeInitScript('dark');
		expect(script).toMatch(/^<script>/);
		expect(script).toMatch(/<\/script>$/);
	});
});

describe('buildThemeListenerScript', () => {
	it('sends nyravio:rendered postMessage', () => {
		const script = buildThemeListenerScript();
		expect(script).toContain("type:'nyravio:rendered'");
	});

	it('updates background and text colors on theme change', () => {
		const script = buildThemeListenerScript();
		expect(script).toContain('document.body.style.background');
		expect(script).toContain('document.body.style.color');
	});
});

describe('wrapFragmentHtml', () => {
	it('includes CSP meta in head', () => {
		const result = wrapFragmentHtml('<p>test</p>', 'light', '#fff', '#000');
		expect(result).toContain(SANDBOX_CSP_META);
	});

	it('wraps in full HTML document', () => {
		const result = wrapFragmentHtml('<p>hello</p>', 'dark', '#1a1a2e', '#e0e0e0');
		expect(result).toContain('<!DOCTYPE html>');
		expect(result).toContain('<html');
		expect(result).toContain('</body></html>');
	});

	it('includes fragment content in body', () => {
		const result = wrapFragmentHtml('<div>content</div>', 'light', '#fff', '#000');
		expect(result).toContain('<div>content</div>');
	});

	it('sets theme on html element', () => {
		const result = wrapFragmentHtml('<p>x</p>', 'dark', '#1a1a2e', '#e0e0e0');
		expect(result).toContain('data-theme="dark"');
		expect(result).toContain('color-scheme:dark');
	});

	it('applies background and text colors', () => {
		const result = wrapFragmentHtml('<p>x</p>', 'light', '#ffffff', '#1a1a2e');
		expect(result).toContain('background:#ffffff');
		expect(result).toContain('color:#1a1a2e');
	});

	it('includes theme listener script', () => {
		const result = wrapFragmentHtml('<p>x</p>', 'light', '#fff', '#000');
		expect(result).toContain("type:'nyravio:rendered'");
	});
});

describe('injectIntoFullHtml', () => {
	it('injects CSP meta into head', () => {
		const html = '<!DOCTYPE html><html><head><title>Test</title></head><body></body></html>';
		const result = injectIntoFullHtml(html, 'light');
		expect(result).toContain(SANDBOX_CSP_META);
	});

	it('injects theme init script', () => {
		const html = '<html><head></head><body></body></html>';
		const result = injectIntoFullHtml(html, 'dark');
		expect(result).toContain("data-theme','dark'");
	});

	it('preserves existing head content', () => {
		const html = '<html><head><title>Keep</title></head><body>content</body></html>';
		const result = injectIntoFullHtml(html, 'light');
		expect(result).toContain('<title>Keep</title>');
		expect(result).toContain('content');
	});

	it('preserves head attributes', () => {
		const html = '<html><head lang="en"><title>T</title></head><body></body></html>';
		const result = injectIntoFullHtml(html, 'light');
		expect(result).toContain('<head lang="en">');
	});
});

describe('injectIntoFullHtmlWithListener', () => {
	it('injects CSP meta into head', () => {
		const html = '<html><head></head><body></body></html>';
		const result = injectIntoFullHtmlWithListener(html, 'dark');
		expect(result).toContain(SANDBOX_CSP_META);
	});

	it('injects theme init and listener scripts', () => {
		const html = '<html><head></head><body></body></html>';
		const result = injectIntoFullHtmlWithListener(html, 'dark');
		expect(result).toContain("data-theme','dark'");
		expect(result).toContain('document.body.style.background');
	});

	it('sends nyravio:rendered message', () => {
		const html = '<html><head></head><body></body></html>';
		const result = injectIntoFullHtmlWithListener(html, 'light');
		expect(result).toContain("type:'nyravio:rendered'");
	});
});
