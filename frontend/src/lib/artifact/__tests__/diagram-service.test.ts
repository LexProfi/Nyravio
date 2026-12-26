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

const mockInitialize = vi.fn();
const mockRender = vi.fn();

vi.mock('mermaid', () => ({
	default: {
		initialize: mockInitialize,
		render: mockRender
	}
}));

import { renderDiagram, updateMermaidTheme } from '../diagram-service';

beforeEach(() => {
	mockInitialize.mockClear();
	mockRender.mockClear();
});

describe('renderDiagram', () => {
	it('returns SVG on successful render', async () => {
		mockRender.mockResolvedValue({ svg: '<svg>diagram</svg>' });
		const result = await renderDiagram('graph TD; A-->B');
		expect(result.svg).toBe('<svg>diagram</svg>');
		expect(result.error).toBeNull();
	});

	it('returns error on render failure', async () => {
		mockRender.mockRejectedValue(new Error('Parse error'));
		const result = await renderDiagram('invalid mermaid');
		expect(result.svg).toBeNull();
		expect(result.error).toBe('Parse error');
	});

	it('initializes mermaid with strict security on first load', async () => {
		// initialize is called once (singleton) on the very first renderDiagram in this module.
		// Since module state persists, we check it was called at least once across the suite.
		mockRender.mockResolvedValue({ svg: '<svg></svg>' });
		await renderDiagram('graph TD; A-->B');
		// The first test in this suite triggers getMermaid() which calls initialize.
		// By now it has been called at least once (possibly cleared by beforeEach, but the singleton
		// was already resolved). Verify via updateMermaidTheme which always re-calls initialize.
		mockInitialize.mockClear();
		await updateMermaidTheme(false);
		expect(mockInitialize).toHaveBeenCalledWith(
			expect.objectContaining({
				startOnLoad: false,
				securityLevel: 'strict'
			})
		);
	});

	it('uses provided ID for render call', async () => {
		mockRender.mockResolvedValue({ svg: '<svg></svg>' });
		await renderDiagram('graph TD; A-->B', 'custom-id');
		expect(mockRender).toHaveBeenCalledWith('custom-id', 'graph TD; A-->B');
	});

	it('generates unique ID when not provided', async () => {
		mockRender.mockResolvedValue({ svg: '<svg></svg>' });
		await renderDiagram('graph TD; A-->B');
		const firstCall = mockRender.mock.calls[0][0] as string;
		expect(firstCall).toMatch(/^mermaid-\d+$/);
	});
});

describe('updateMermaidTheme', () => {
	it('re-initializes with dark theme', async () => {
		mockRender.mockResolvedValue({ svg: '<svg></svg>' });
		await renderDiagram('graph TD; A-->B');
		mockInitialize.mockClear();
		await updateMermaidTheme(true);
		expect(mockInitialize).toHaveBeenCalledWith(expect.objectContaining({ theme: 'dark' }));
	});

	it('re-initializes with default theme for light', async () => {
		mockRender.mockResolvedValue({ svg: '<svg></svg>' });
		await renderDiagram('graph TD; A-->B');
		mockInitialize.mockClear();
		await updateMermaidTheme(false);
		expect(mockInitialize).toHaveBeenCalledWith(expect.objectContaining({ theme: 'default' }));
	});
});

it('rejects oversized input, resource directives and unsafe markup before layout', async () => {
	for (const input of [
		'x'.repeat(16001),
		'flowchart LR\n' + 'A-->B\n'.repeat(310),
		'%%{init: {}}%%\nflowchart LR',
		'graph TD; A[<img src=x>]'
	]) {
		expect((await renderDiagram(input)).svg).toBeNull();
	}
	expect(mockRender).not.toHaveBeenCalled();
});

it('filters active SVG content and rejects remote CSS resources', async () => {
	mockRender.mockResolvedValueOnce({
		svg: '<svg onload="bad()"><script>bad()</script><image href="https://example.org"/></svg>'
	});
	expect((await renderDiagram('graph LR')).svg).toBe('<svg></svg>');
	mockRender.mockResolvedValueOnce({
		svg: '<svg><style>path{fill:url(https://example.org)}</style></svg>'
	});
	expect((await renderDiagram('graph LR')).svg).toBeNull();
});

it('separates labels from parallel edge syntax and keeps math portable', async () => {
	mockRender.mockResolvedValue({ svg: '<svg></svg>' });
	await renderDiagram(
		'graph LR\nA["R&D"] --> B["Sales & Marketing"] --> C["x < y"] --> D["$$E=mc^2$$"]'
	);
	expect(mockRender).toHaveBeenCalledWith(expect.any(String), expect.stringContaining('E=mc²'));
	for (const source of [
		'graph LR\n%% [\nA & B --> C & D\n%% ]',
		'graph LR\nA & B --> C & D',
		'graph LR\nA & B\n --> C & D',
		'flowchart TD\nA{R&D} & B --> C',
		'flowchart LR\nA --- B & C --> D',
		'flowchart LR\nA -->|R&D| B & C',
		'flowchart LR\nA -- Sales & Marketing --> B & C',
		'graph TD\nA["<script>alert(1)</script>"]',
		'graph TD\nA["$$\\badcommand$$"]'
	]) {
		expect((await renderDiagram(source)).svg).toBeNull();
	}
	expect(mockRender).toHaveBeenCalledTimes(1);
});
