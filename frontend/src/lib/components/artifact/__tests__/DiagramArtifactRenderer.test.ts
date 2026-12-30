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
import { render, screen, fireEvent, cleanup, waitFor } from '@testing-library/svelte';
import DiagramArtifactRenderer from '../DiagramArtifactRenderer.svelte';

const mockRenderDiagram = vi.fn();
const mockUpdateMermaidTheme = vi.fn();

vi.mock('#lib/artifact/diagram-service.ts', () => ({
	renderDiagram: (...args: unknown[]) => mockRenderDiagram(...args),
	updateMermaidTheme: (...args: unknown[]) => mockUpdateMermaidTheme(...args)
}));

vi.mock('#lib/theme/store.svelte.ts', () => ({
	themeStore: {
		get resolved() {
			return 'light';
		},
		get preference() {
			return 'system';
		},
		setTheme: vi.fn(),
		initialize: vi.fn()
	}
}));

beforeEach(() => {
	mockRenderDiagram.mockReset();
	mockUpdateMermaidTheme.mockReset().mockResolvedValue(undefined);
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

afterEach(() => {
	cleanup();
});

describe('DiagramArtifactRenderer', () => {
	it('shows Diagram label', () => {
		mockRenderDiagram.mockResolvedValue({ svg: '<svg>test</svg>', error: null });
		render(DiagramArtifactRenderer, { content: 'graph TD; A-->B', isStreaming: false });
		expect(screen.getByText('Diagram')).toBeTruthy();
	});

	it('shows shimmer skeleton during streaming', () => {
		const { container } = render(DiagramArtifactRenderer, {
			content: 'graph TD; A-->B',
			isStreaming: true
		});
		expect(container.querySelector('.shimmer-block')).toBeTruthy();
	});

	it('shows streaming cursor during streaming', () => {
		const { container } = render(DiagramArtifactRenderer, {
			content: 'graph TD; A-->B',
			isStreaming: true
		});
		expect(container.querySelector('.streaming-cursor')).toBeTruthy();
	});

	it('renders SVG when not streaming and render succeeds', async () => {
		mockRenderDiagram.mockResolvedValue({
			svg: '<svg data-testid="rendered">ok</svg>',
			error: null
		});
		const { container } = render(DiagramArtifactRenderer, {
			content: 'graph TD; A-->B',
			isStreaming: false
		});
		await waitFor(() => {
			expect(container.querySelector('.diagram-svg-wrapper')).toBeTruthy();
		});
	});

	it('shows error message on render failure', async () => {
		mockRenderDiagram.mockResolvedValue({ svg: null, error: 'Parse error in diagram' });
		render(DiagramArtifactRenderer, { content: 'invalid', isStreaming: false });
		await waitFor(() => {
			expect(screen.getByText(/Diagram render failed/)).toBeTruthy();
		});
	});

	it('keeps rejected source inert and offers repair and history without reusing the previous SVG', async () => {
		const onrepair = vi.fn();
		const onhistory = vi.fn();
		const source = '<img src=x onerror=alert(1)>';
		mockRenderDiagram
			.mockResolvedValueOnce({ svg: '<svg data-testid="old"></svg>', error: null })
			.mockResolvedValue({ svg: null, error: 'Parse error' });
		const { container, rerender } = render(DiagramArtifactRenderer, {
			content: 'graph TD; A-->B',
			isStreaming: false,
			onrepair,
			onhistory
		});
		await waitFor(() => expect(container.querySelector('.diagram-svg-wrapper img')).toBeTruthy());
		await rerender({ content: source, isStreaming: false, onrepair, onhistory });
		await screen.findByText(/Diagram render failed/);
		expect(screen.queryByText(source)).toBeNull();
		expect(container.querySelector('img')).toBeNull();
		await fireEvent.click(screen.getByLabelText('Copy source'));
		expect(navigator.clipboard.writeText).toHaveBeenCalledWith(source);
		await fireEvent.click(screen.getByText('Ask to fix diagram'));
		await fireEvent.click(screen.getByText('Browse earlier versions'));
		expect(onrepair).toHaveBeenCalledOnce();
		expect(onhistory).toHaveBeenCalledOnce();
		await fireEvent.click(screen.getByLabelText('View source'));
		expect(screen.getByText(source)).toBeTruthy();
		expect(container.querySelector('img')).toBeNull();
	});

	it('keeps rejected syntax behind the source toggle', async () => {
		mockRenderDiagram.mockResolvedValue({ svg: null, error: 'Bad syntax' });
		render(DiagramArtifactRenderer, { content: 'invalid mermaid code', isStreaming: false });
		await screen.findByText(/Diagram render failed/);
		expect(screen.queryByText('invalid mermaid code')).toBeNull();
		await fireEvent.click(screen.getByLabelText('View source'));
		expect(screen.getByText('invalid mermaid code')).toBeTruthy();
	});

	it('has source/preview toggle button', () => {
		mockRenderDiagram.mockResolvedValue({ svg: '<svg>ok</svg>', error: null });
		render(DiagramArtifactRenderer, { content: 'graph TD; A-->B', isStreaming: false });
		expect(screen.getByLabelText('View source')).toBeTruthy();
	});

	it('toggles to source view on button click', async () => {
		mockRenderDiagram.mockResolvedValue({ svg: '<svg>ok</svg>', error: null });
		render(DiagramArtifactRenderer, { content: 'graph TD; A-->B', isStreaming: false });
		const toggleBtn = screen.getByLabelText('View source');
		await fireEvent.click(toggleBtn);
		expect(screen.getByText('graph TD; A-->B')).toBeTruthy();
		expect(screen.getByLabelText('Show preview')).toBeTruthy();
	});

	it('has copy button', () => {
		mockRenderDiagram.mockResolvedValue({ svg: '<svg>ok</svg>', error: null });
		render(DiagramArtifactRenderer, { content: 'graph TD; A-->B', isStreaming: false });
		expect(screen.getByLabelText('Copy source')).toBeTruthy();
	});

	it('copies source content on copy click', async () => {
		mockRenderDiagram.mockResolvedValue({ svg: '<svg>ok</svg>', error: null });
		render(DiagramArtifactRenderer, { content: 'graph TD; A-->B', isStreaming: false });
		const copyBtn = screen.getByLabelText('Copy source');
		await fireEvent.click(copyBtn);
		expect(navigator.clipboard.writeText).toHaveBeenCalledWith('graph TD; A-->B');
	});

	it('does not render while streaming', () => {
		render(DiagramArtifactRenderer, { content: 'graph TD; A-->B', isStreaming: true });
		expect(mockRenderDiagram).not.toHaveBeenCalled();
	});

	it('calls renderDiagram with content when not streaming', async () => {
		mockRenderDiagram.mockResolvedValue({ svg: '<svg>ok</svg>', error: null });
		render(DiagramArtifactRenderer, { content: 'graph TD; A-->B', isStreaming: false });
		await waitFor(() => {
			expect(mockRenderDiagram).toHaveBeenCalledWith('graph TD; A-->B');
		});
	});
});
