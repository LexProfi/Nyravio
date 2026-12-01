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
import { SANDBOX_RUNTIME_URL, wrapFragmentHtml } from '../sandbox-html.ts';

describe('SANDBOX_RUNTIME_URL', () => {
	it('points to the HTTP-served sandbox runtime document', () => {
		expect(SANDBOX_RUNTIME_URL).toBe('/_sandbox/runtime.html');
	});
});

describe('wrapFragmentHtml', () => {
	it('wraps in a full HTML document', () => {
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

	it('does not inject any script tags', () => {
		const result = wrapFragmentHtml('<p>x</p>', 'light', '#fff', '#000');
		expect(result).not.toContain('<script');
		expect(result).not.toContain('</script>');
	});

	it('does not inject CSP meta tags', () => {
		const result = wrapFragmentHtml('<p>x</p>', 'light', '#fff', '#000');
		expect(result).not.toContain('Content-Security-Policy');
	});

	it('includes charset and viewport meta', () => {
		const result = wrapFragmentHtml('<p>x</p>', 'light', '#fff', '#000');
		expect(result).toContain('<meta charset="utf-8">');
		expect(result).toContain('viewport');
	});

	it('includes box-sizing reset', () => {
		const result = wrapFragmentHtml('<p>x</p>', 'light', '#fff', '#000');
		expect(result).toContain('box-sizing:border-box');
	});
});
