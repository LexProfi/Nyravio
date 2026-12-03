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
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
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

// --- Runtime HTML security contract tests ---
// These verify the structural invariants of the sandbox runtime document
// by reading the actual file. They do not execute the JavaScript — that
// requires a real browser — but they confirm the security-critical code
// patterns are present and correctly structured.

describe('runtime.html security contract', () => {
	const runtimePath = resolve(__dirname, '../../../../static/_sandbox/runtime.html');
	let runtimeSource: string;

	try {
		runtimeSource = readFileSync(runtimePath, 'utf-8');
	} catch {
		runtimeSource = '';
	}

	it('runtime.html file exists and is non-empty', () => {
		expect(runtimeSource.length).toBeGreaterThan(0);
	});

	it('gates on embedded context — skips init when opened directly', () => {
		expect(runtimeSource).toContain('window.parent === window');
	});

	it('validates message source against window.parent', () => {
		expect(runtimeSource).toContain('e.source !== window.parent');
	});

	it('locks and validates parent origin', () => {
		expect(runtimeSource).toContain('parentOrigin === null');
		expect(runtimeSource).toContain('e.origin !== parentOrigin');
	});

	it('enforces one-time initialization', () => {
		expect(runtimeSource).toContain('if (initialized) return');
	});

	it('tracks generation for renderer instance binding', () => {
		expect(runtimeSource).toContain('activeGeneration');
		expect(runtimeSource).toContain('e.data.generation');
	});

	it('rejects stale theme messages via generation check', () => {
		expect(runtimeSource).toContain('e.data.generation !== activeGeneration');
	});

	it('separates parent messages from intra-sandbox clipboard forwarding', () => {
		// Parent messages: e.source === window.parent
		// Internal messages: e.source !== window.parent (from user code)
		expect(runtimeSource).toContain('handleParentMessage');
		expect(runtimeSource).toContain('handleInternalMessage');
	});

	it('includes generation in rendered signal to parent', () => {
		expect(runtimeSource).toContain("type: 'nyravio:rendered', generation: activeGeneration");
	});

	it('includes generation in clipboard forward to parent', () => {
		expect(runtimeSource).toContain(
			"type: 'nyravio:copy', text: text, generation: activeGeneration"
		);
	});

	it('limits clipboard text size to prevent flooding', () => {
		expect(runtimeSource).toContain('.slice(0, 1000000)');
	});

	it('cleans up on pagehide', () => {
		expect(runtimeSource).toContain('pagehide');
	});

	it('documents sandbox self-navigation limitations', () => {
		expect(runtimeSource).toContain('Self-navigation');
	});

	it('documents network isolation limitations', () => {
		expect(runtimeSource).toContain('Network isolation is NOT absolute');
	});

	it('does not inject CSP meta tags — relies on HTTP header', () => {
		// The runtime must not contain meta CSP — the HTTP header is authoritative
		expect(runtimeSource).not.toContain('http-equiv="Content-Security-Policy"');
	});

	it('includes renderKey from URL param in ready message', () => {
		// The ready message must include the URL's ?r= render key so the parent
		// can reject stale ready signals from previous iframe documents.
		// AUD-R13-03: Uses the unified parseStrictRenderKey parser.
		expect(runtimeSource).toContain('renderKey: parseStrictRenderKey(rk)');
	});

	it('resolveLocal normalizes entry-dir-relative paths via normalizePath', () => {
		// The runtime resolver must handle entry-dir-relative references
		// (e.g., src="styles.css" in an entry at src/index.html) by
		// normalizing against entryDir — the parent filesMap uses only
		// canonical project-relative keys.
		expect(runtimeSource).toContain('normalizePath(entryDir');
	});

	it('validates sandbox-init generation against URL render key (AUD-R10-06)', () => {
		// The runtime must compare the sandbox-init generation against the
		// ?r= render key parsed from the URL. A stale sandbox-init from a
		// previous renderer instance must be rejected.
		expect(runtimeSource).toContain('e.data.generation !== expectedGen');
	});

	it('requires valid integer render key — rejects null (AUD-R11-04)', () => {
		// The render key must be mandatory. When rk is null or unparseable,
		// parseStrictRenderKey returns null and the init is rejected.
		// Must NOT contain the old conditional guard that skipped validation.
		expect(runtimeSource).not.toContain('if (rk !== null)');
	});

	it('uses unified strict decimal-only render key parser (AUD-R13-03)', () => {
		// parseStrictRenderKey uses /^\d+$/ regex — rejects hex, exponential,
		// floats, negatives, trailing junk, whitespace and overflow. Both
		// sandbox-ready and sandbox-init use the same parser.
		expect(runtimeSource).toContain('function parseStrictRenderKey(val)');
		expect(runtimeSource).toContain('/^\\d+$/.test(val)');
		expect(runtimeSource).toContain('Number.MAX_SAFE_INTEGER');
		// parseInt must not be used anywhere for render key parsing — the
		// unified parser replaces all previous ad-hoc parsing.
		expect(runtimeSource).not.toContain('parseInt');
		// Both init and ready messages use the same parser.
		expect(runtimeSource).toContain('parseStrictRenderKey(rk)');
		// Count occurrences — must appear at least twice (init + ready).
		const matches = runtimeSource.match(/parseStrictRenderKey\(rk\)/g);
		expect(matches?.length).toBeGreaterThanOrEqual(2);
	});

	it('resolveLocal handles root-relative paths without entryDir prepending (AUD-R10-07)', () => {
		// Root-relative paths (starting with /) must bypass entry-dir
		// normalization and resolve directly against the project root.
		// Without this, /styles.css in an entry at pages/index.html would
		// incorrectly resolve to pages/styles.css.
		expect(runtimeSource).toContain("path.charAt(0) === '/'");
	});
});

// --- Parent component handshake contract tests ---
// These verify that both parent components enforce mandatory renderKey
// matching in the sandbox-ready handler. The check must use strict
// equality (===) without a null guard — a missing/null renderKey must
// be rejected, not allowed through.

describe('parent component renderKey contract', () => {
	const filePreviewPath = resolve(__dirname, '../../components/artifact/FilePreviewFrame.svelte');
	const interactivePath = resolve(
		__dirname,
		'../../components/artifact/InteractiveComponentRenderer.svelte'
	);

	let filePreviewSource: string;
	let interactiveSource: string;

	try {
		filePreviewSource = readFileSync(filePreviewPath, 'utf-8');
	} catch {
		filePreviewSource = '';
	}
	try {
		interactiveSource = readFileSync(interactivePath, 'utf-8');
	} catch {
		interactiveSource = '';
	}

	it('FilePreviewFrame uses strict renderKey equality without null guard', () => {
		expect(filePreviewSource.length).toBeGreaterThan(0);
		// Must contain strict check: e.data.renderKey !== renderKey
		expect(filePreviewSource).toContain('e.data.renderKey !== renderKey');
		// Must NOT contain the weak null guard pattern
		expect(filePreviewSource).not.toContain('e.data.renderKey != null');
	});

	it('InteractiveComponentRenderer uses strict renderKey equality without null guard', () => {
		expect(interactiveSource.length).toBeGreaterThan(0);
		expect(interactiveSource).toContain('e.data.renderKey !== renderKey');
		expect(interactiveSource).not.toContain('e.data.renderKey != null');
	});

	it('FilePreviewFrame does not add entry-relative aliases to filesMap', () => {
		// The filesMap must use only canonical project-relative keys.
		// Entry-dir-relative resolution is handled by the sandbox runtime's
		// resolveLocal() — the parent must not duplicate this logic.
		expect(filePreviewSource).not.toMatch(/clean\.slice\(entryDir\.length/);
	});
});
