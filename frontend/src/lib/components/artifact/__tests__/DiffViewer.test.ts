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
import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import DiffViewer from '../DiffViewer.svelte';

afterEach(() => {
	cleanup();
});

const oldContent = 'function hello() {\n  return "hello";\n}';
const newContent = 'function hello() {\n  return "world";\n}';

const baseProps = {
	oldContent,
	newContent,
	oldVersion: 1,
	newVersion: 2,
	viewStyle: 'inline' as const,
	onchangestyle: vi.fn(),
	onclose: vi.fn()
};

describe('DiffViewer', () => {
	it('shows header with version labels', () => {
		render(DiffViewer, baseProps);
		expect(screen.getByText('v1')).toBeTruthy();
		expect(screen.getByText('v2')).toBeTruthy();
	});

	it('shows summary stats for additions and deletions', () => {
		render(DiffViewer, baseProps);
		const addChip = screen.getByText('+1');
		const delChip = screen.getByText(/−1/);
		expect(addChip).toBeTruthy();
		expect(delChip).toBeTruthy();
	});

	it('inline mode: delete lines have error background class', () => {
		const { container } = render(DiffViewer, baseProps);
		const deleteLine = container.querySelector('.line-delete');
		expect(deleteLine).toBeTruthy();
	});

	it('inline mode: add lines have success background class', () => {
		const { container } = render(DiffViewer, baseProps);
		const addLine = container.querySelector('.line-add');
		expect(addLine).toBeTruthy();
	});

	it('side-by-side mode: two panels present', () => {
		const { container } = render(DiffViewer, {
			...baseProps,
			viewStyle: 'side-by-side'
		});
		expect(container.querySelector('.left-panel')).toBeTruthy();
		expect(container.querySelector('.right-panel')).toBeTruthy();
	});

	it('mode toggle calls onchangestyle', async () => {
		const onchangestyle = vi.fn();
		render(DiffViewer, { ...baseProps, onchangestyle });
		const sideBySideBtn = screen.getByLabelText('Side-by-side view');
		await fireEvent.click(sideBySideBtn);
		expect(onchangestyle).toHaveBeenCalledWith('side-by-side');
	});

	it('close button calls onclose', async () => {
		const onclose = vi.fn();
		render(DiffViewer, { ...baseProps, onclose });
		const closeBtn = screen.getByLabelText('Close diff view');
		await fireEvent.click(closeBtn);
		expect(onclose).toHaveBeenCalled();
	});

	it('shows "No changes" for identical content', () => {
		render(DiffViewer, {
			...baseProps,
			oldContent: 'same\ncontent',
			newContent: 'same\ncontent'
		});
		expect(screen.getByText('No changes between versions')).toBeTruthy();
	});

	it('displays line numbers in inline mode', () => {
		const { container } = render(DiffViewer, baseProps);
		const lineNums = container.querySelectorAll('.line-num');
		expect(lineNums.length).toBeGreaterThan(0);
	});

	it('shows collapsed separator between distant hunks', () => {
		const lines = Array.from({ length: 20 }, (_, i) => `line${i}`);
		const oldLines = [...lines];
		const newLines = [...lines];
		newLines[2] = 'CHANGED_2';
		newLines[17] = 'CHANGED_17';
		const { container } = render(DiffViewer, {
			...baseProps,
			oldContent: oldLines.join('\n'),
			newContent: newLines.join('\n')
		});
		const separators = container.querySelectorAll('.collapsed-separator');
		expect(separators.length).toBeGreaterThan(0);
	});

	it('renders without crash for empty content strings', () => {
		render(DiffViewer, {
			...baseProps,
			oldContent: '',
			newContent: ''
		});
		expect(screen.getByText('No changes between versions')).toBeTruthy();
	});

	it('shows loading state when content is null', () => {
		const { container } = render(DiffViewer, {
			...baseProps,
			oldContent: null,
			newContent: null
		});
		expect(container.querySelector('.diff-loading')).toBeTruthy();
	});
});
