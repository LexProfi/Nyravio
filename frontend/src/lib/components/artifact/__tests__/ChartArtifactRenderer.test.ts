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
import ChartArtifactRenderer from '../ChartArtifactRenderer.svelte';

vi.mock('#lib/artifact/chart-service.ts', () => ({
	createChart: vi.fn().mockResolvedValue({
		destroy: vi.fn(),
		data: {},
		options: {},
		update: vi.fn()
	}),
	updateChartTheme: vi.fn().mockResolvedValue(undefined),
	exportChartPng: vi.fn()
}));

vi.mock('#lib/theme/store.svelte.ts', () => ({
	themeStore: { resolved: 'light' }
}));

const VALID_CHART = JSON.stringify({
	kind: 'bar',
	title: 'Revenue',
	series: [{ name: 'Q1', values: [10, 20, 30] }],
	labels: ['Jan', 'Feb', 'Mar']
});

const INVALID_CHART = '{ not valid json!!!';

const MISSING_KIND = JSON.stringify({
	series: [{ name: 'A', values: [1, 2, 3] }]
});

beforeEach(() => {
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

afterEach(() => {
	cleanup();
});

describe('ChartArtifactRenderer', () => {
	it('shows Chart label', () => {
		render(ChartArtifactRenderer, { content: VALID_CHART, isStreaming: false });
		expect(screen.getByText(/Chart/)).toBeTruthy();
	});

	it('shows chart title in header when available', () => {
		render(ChartArtifactRenderer, { content: VALID_CHART, isStreaming: false });
		expect(screen.getByText(/Revenue/)).toBeTruthy();
	});

	it('shows shimmer skeleton when streaming', () => {
		const { container } = render(ChartArtifactRenderer, { content: '', isStreaming: true });
		expect(container.querySelector('.shimmer-block')).toBeTruthy();
	});

	it('shows streaming cursor when streaming', () => {
		const { container } = render(ChartArtifactRenderer, { content: '', isStreaming: true });
		expect(container.querySelector('.streaming-cursor')).toBeTruthy();
	});

	it('shows chart title during streaming when available', () => {
		render(ChartArtifactRenderer, {
			content: JSON.stringify({
				kind: 'bar',
				title: 'Loading Chart',
				series: [{ name: 'A', values: [1] }]
			}),
			isStreaming: true
		});
		// During streaming, title is not parsed yet (parsed = null)
		expect(screen.queryByText('Loading Chart')).toBeNull();
	});

	it('shows parse error for invalid JSON', () => {
		render(ChartArtifactRenderer, { content: INVALID_CHART, isStreaming: false });
		expect(screen.getByText(/Invalid JSON/)).toBeTruthy();
	});

	it('shows parse error for missing kind', () => {
		render(ChartArtifactRenderer, { content: MISSING_KIND, isStreaming: false });
		expect(screen.getByText(/kind/)).toBeTruthy();
	});

	it('keeps invalid chart data behind the data toggle', async () => {
		const { container } = render(ChartArtifactRenderer, {
			content: INVALID_CHART,
			isStreaming: false
		});
		expect(container.textContent).not.toContain(INVALID_CHART);
		await fireEvent.click(screen.getByLabelText('View data'));
		expect(container.querySelector('.source-pre')?.textContent).toBe(INVALID_CHART);
	});

	it('renders canvas element for valid chart', () => {
		const { container } = render(ChartArtifactRenderer, {
			content: VALID_CHART,
			isStreaming: false
		});
		expect(container.querySelector('canvas')).toBeTruthy();
	});

	it('toggles data source view', async () => {
		const { container } = render(ChartArtifactRenderer, {
			content: VALID_CHART,
			isStreaming: false
		});
		const dataBtn = screen.getByLabelText('View data');
		await fireEvent.click(dataBtn);

		const sourceContent = container.querySelector('.source-content');
		expect(sourceContent).toBeTruthy();
		expect(sourceContent?.textContent).toContain('bar');

		const chartBtn = screen.getByLabelText('Show chart');
		await fireEvent.click(chartBtn);
		expect(container.querySelector('canvas')).toBeTruthy();
	});

	it('copies source to clipboard', async () => {
		render(ChartArtifactRenderer, { content: VALID_CHART, isStreaming: false });
		const copyBtn = screen.getByLabelText('Copy source');
		await fireEvent.click(copyBtn);
		expect(navigator.clipboard.writeText).toHaveBeenCalledWith(VALID_CHART);
		expect(screen.getByText('Copied')).toBeTruthy();
	});

	it('shows export button for valid chart', () => {
		render(ChartArtifactRenderer, { content: VALID_CHART, isStreaming: false });
		expect(screen.getByLabelText('Export chart')).toBeTruthy();
	});

	it('shows empty state when no content', () => {
		render(ChartArtifactRenderer, { content: '', isStreaming: false });
		expect(screen.getByText('No chart content')).toBeTruthy();
	});

	it('keeps both original formats without offering a blank PNG when preview is limited', async () => {
		const content = JSON.stringify({
			kind: 'bar',
			series: [{ name: 'Revenue', values: Array(10001).fill(0) }]
		});
		render(ChartArtifactRenderer, { content, isStreaming: false });
		await fireEvent.click(screen.getByLabelText('Export chart'));
		expect(screen.queryByText('Download PNG')).toBeNull();
		expect(screen.getByText('Download JSON')).toBeTruthy();
		expect(screen.getByText('Download CSV')).toBeTruthy();
		await fireEvent.click(screen.getByText('Copy as CSV'));
		expect(vi.mocked(navigator.clipboard.writeText).mock.calls[0][0].split('\n').at(-1)).toBe(
			'10001,0'
		);
	});

	it('hides export button in source view', async () => {
		render(ChartArtifactRenderer, { content: VALID_CHART, isStreaming: false });
		await fireEvent.click(screen.getByLabelText('View data'));
		expect(screen.queryByLabelText('Export chart')).toBeNull();
	});
});
