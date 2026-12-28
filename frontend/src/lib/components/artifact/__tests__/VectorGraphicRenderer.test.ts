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

// @vitest-environment jsdom
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import VectorGraphicRenderer from '../VectorGraphicRenderer.svelte';

const TEST_SVG =
	'<svg xmlns="http://www.w3.org/2000/svg" width="100" height="100"><circle cx="50" cy="50" r="40" fill="blue"/></svg>';
const SVG_WITH_SCRIPT =
	'<svg xmlns="http://www.w3.org/2000/svg"><script>alert("xss")</script><circle cx="50" cy="50" r="40"/></svg>';
const SVG_WITH_HANDLER =
	'<svg xmlns="http://www.w3.org/2000/svg"><circle cx="50" cy="50" r="40" onclick="alert(1)"/></svg>';

beforeEach(() => {
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

afterEach(() => {
	cleanup();
});

describe('VectorGraphicRenderer', () => {
	it('shows Vector Graphic label', () => {
		render(VectorGraphicRenderer, { content: TEST_SVG, isStreaming: false });
		expect(screen.getByText('Vector Graphic')).toBeTruthy();
	});

	it('renders SVG content natively', () => {
		const { container } = render(VectorGraphicRenderer, { content: TEST_SVG, isStreaming: false });
		const viewport = container.querySelector('.vector-viewport');
		expect(viewport).toBeTruthy();
		const svg = viewport?.querySelector('svg');
		expect(svg).toBeTruthy();
	});

	it('keeps the illustration but strips native animation from static previews', () => {
		const { container } = render(VectorGraphicRenderer, {
			content:
				'<svg><circle r="6"><animate attributeName="r" values="6;8;6" dur="1s"/></circle></svg>',
			isStreaming: false
		});
		const shape = container.querySelector('.vector-viewport svg circle');
		expect(shape).toBeTruthy();
		expect(shape?.querySelector('animate')).toBeNull();
	});

	it('strips script tags for security', () => {
		const { container } = render(VectorGraphicRenderer, {
			content: SVG_WITH_SCRIPT,
			isStreaming: false
		});
		const viewport = container.querySelector('.vector-viewport');
		expect(viewport?.innerHTML).not.toContain('<script');
		expect(viewport?.innerHTML).not.toContain('alert');
	});

	it('strips event handlers for security', () => {
		const { container } = render(VectorGraphicRenderer, {
			content: SVG_WITH_HANDLER,
			isStreaming: false
		});
		const viewport = container.querySelector('.vector-viewport');
		expect(viewport?.innerHTML).not.toContain('onclick');
	});

	it('shows shimmer skeleton when streaming with no content', () => {
		const { container } = render(VectorGraphicRenderer, { content: '', isStreaming: true });
		expect(container.querySelector('.shimmer-block')).toBeTruthy();
	});

	it('renders SVG progressively while streaming', () => {
		const { container } = render(VectorGraphicRenderer, { content: TEST_SVG, isStreaming: true });
		const viewport = container.querySelector('.vector-viewport');
		expect(viewport).toBeTruthy();
		expect(viewport?.querySelector('svg')).toBeTruthy();
	});

	it('shows streaming indicator when streaming with content', () => {
		render(VectorGraphicRenderer, { content: TEST_SVG, isStreaming: true });
		expect(screen.getByText('Generating...')).toBeTruthy();
	});

	it('shows empty state when no content and not streaming', () => {
		render(VectorGraphicRenderer, { content: '', isStreaming: false });
		expect(screen.getByText('No vector graphic content')).toBeTruthy();
	});

	it('toggles source view', async () => {
		const { container } = render(VectorGraphicRenderer, { content: TEST_SVG, isStreaming: false });
		const sourceBtn = screen.getByLabelText('View source');
		await fireEvent.click(sourceBtn);

		const sourceContent = container.querySelector('.source-content');
		expect(sourceContent).toBeTruthy();
		expect(sourceContent?.textContent).toContain('circle');

		const previewBtn = screen.getByLabelText('Show preview');
		await fireEvent.click(previewBtn);
		expect(container.querySelector('.vector-viewport')).toBeTruthy();
	});

	it('copies source to clipboard', async () => {
		render(VectorGraphicRenderer, { content: TEST_SVG, isStreaming: false });
		const copyBtn = screen.getByLabelText('Copy source');
		await fireEvent.click(copyBtn);
		expect(navigator.clipboard.writeText).toHaveBeenCalledWith(TEST_SVG);
		expect(screen.getByText('Copied')).toBeTruthy();
	});

	it('shows zoom controls when SVG is rendered', () => {
		render(VectorGraphicRenderer, { content: TEST_SVG, isStreaming: false });
		expect(screen.getByLabelText('Zoom in')).toBeTruthy();
		expect(screen.getByLabelText('Zoom out')).toBeTruthy();
		expect(screen.getByLabelText('Reset view')).toBeTruthy();
		expect(screen.getByText('100%')).toBeTruthy();
	});

	it('hides zoom controls in source view', async () => {
		render(VectorGraphicRenderer, { content: TEST_SVG, isStreaming: false });
		await fireEvent.click(screen.getByLabelText('View source'));
		expect(screen.queryByLabelText('Zoom in')).toBeNull();
	});

	it('has download SVG button', () => {
		render(VectorGraphicRenderer, { content: TEST_SVG, isStreaming: false });
		expect(screen.getByLabelText('Download SVG')).toBeTruthy();
	});

	it('has download PNG button', () => {
		render(VectorGraphicRenderer, { content: TEST_SVG, isStreaming: false });
		expect(screen.getByLabelText('Download PNG')).toBeTruthy();
	});
});
