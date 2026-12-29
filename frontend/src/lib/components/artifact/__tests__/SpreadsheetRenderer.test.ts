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
import SpreadsheetRenderer from '../SpreadsheetRenderer.svelte';

beforeEach(() => {
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

afterEach(() => {
	cleanup();
});

const objectData = JSON.stringify([
	{ name: 'Alice', age: '30', city: 'NYC' },
	{ name: 'Bob', age: '25', city: 'LA' },
	{ name: 'Charlie', age: '35', city: 'SF' }
]);

const arrayData = JSON.stringify([
	['Product', 'Price', 'Qty'],
	['Widget', '9.99', '100'],
	['Gadget', '24.50', '50']
]);

describe('SpreadsheetRenderer', () => {
	it('shows Spreadsheet label', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		expect(screen.getByText('Spreadsheet')).toBeTruthy();
	});

	it('renders column headers from object data', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		expect(screen.getByText('name')).toBeTruthy();
		expect(screen.getByText('age')).toBeTruthy();
		expect(screen.getByText('city')).toBeTruthy();
	});

	it('renders data rows from object data', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		expect(screen.getByText('Alice')).toBeTruthy();
		expect(screen.getByText('Bob')).toBeTruthy();
		expect(screen.getByText('Charlie')).toBeTruthy();
	});

	it('renders from array-of-arrays data', () => {
		render(SpreadsheetRenderer, { content: arrayData, isStreaming: false });
		expect(screen.getByText('Product')).toBeTruthy();
		expect(screen.getByText('Price')).toBeTruthy();
		expect(screen.getByText('Widget')).toBeTruthy();
		expect(screen.getByText('9.99')).toBeTruthy();
	});

	it('displays row numbers', () => {
		const { container } = render(SpreadsheetRenderer, {
			content: objectData,
			isStreaming: false
		});
		const rowNums = container.querySelectorAll('.row-num-cell');
		const numbers = Array.from(rowNums).map((el) => el.textContent?.trim());
		expect(numbers).toContain('1');
		expect(numbers).toContain('2');
		expect(numbers).toContain('3');
	});

	it('shows error state for invalid JSON', () => {
		render(SpreadsheetRenderer, { content: '{not valid', isStreaming: false });
		const errorEls = document.querySelectorAll('.error-message');
		expect(errorEls.length).toBeGreaterThan(0);
	});

	it('shows raw source in error fallback', () => {
		const { container } = render(SpreadsheetRenderer, {
			content: 'broken content',
			isStreaming: false
		});
		const source = container.querySelector('.error-source');
		expect(source?.textContent).toContain('broken content');
	});

	it('shows empty state for empty content', () => {
		render(SpreadsheetRenderer, { content: '', isStreaming: false });
		expect(screen.getByText('No spreadsheet content')).toBeTruthy();
	});

	it('shows streaming indicator during streaming', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: true });
		expect(screen.getByText('Generating...')).toBeTruthy();
	});

	it('shows shimmer when streaming with no data', () => {
		const { container } = render(SpreadsheetRenderer, {
			content: '',
			isStreaming: true
		});
		expect(container.querySelector('.shimmer-block')).toBeTruthy();
	});

	it('renders sort buttons for each column', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		expect(screen.getByLabelText('Sort by name')).toBeTruthy();
		expect(screen.getByLabelText('Sort by age')).toBeTruthy();
		expect(screen.getByLabelText('Sort by city')).toBeTruthy();
	});

	it('sort button click cycles asc then desc', async () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		const sortBtn = screen.getByLabelText('Sort by name');

		await fireEvent.click(sortBtn);
		expect(screen.getByText('▲')).toBeTruthy();

		await fireEvent.click(sortBtn);
		expect(screen.getByText('▼')).toBeTruthy();
	});

	it('has filter input in header', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		expect(screen.getByLabelText('Filter spreadsheet')).toBeTruthy();
	});

	it('filters rows by search input', async () => {
		const { container } = render(SpreadsheetRenderer, {
			content: objectData,
			isStreaming: false
		});
		const filterInput = screen.getByLabelText('Filter spreadsheet');
		await fireEvent.input(filterInput, { target: { value: 'Alice' } });
		const bodyRows = container.querySelectorAll('tbody tr');
		expect(bodyRows).toHaveLength(1);
	});

	it('has add row button when not streaming', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		expect(screen.getByLabelText('Add row')).toBeTruthy();
	});

	it('has add column button when not streaming', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		expect(screen.getByLabelText('Add column')).toBeTruthy();
	});

	it('does not show add buttons during streaming', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: true });
		expect(screen.queryByLabelText('Add row')).toBeNull();
		expect(screen.queryByLabelText('Add column')).toBeNull();
	});

	it('starts cell editing on double-click', async () => {
		const { container } = render(SpreadsheetRenderer, {
			content: objectData,
			isStreaming: false
		});
		const firstDataCell = container.querySelector('.data-cell');
		expect(firstDataCell).toBeTruthy();
		await fireEvent.dblClick(firstDataCell!);
		expect(container.querySelector('.cell-editor')).toBeTruthy();
	});

	it('shows modified badge after editing a cell', async () => {
		const { container } = render(SpreadsheetRenderer, {
			content: objectData,
			isStreaming: false
		});
		const firstDataCell = container.querySelector('.data-cell');
		await fireEvent.dblClick(firstDataCell!);
		const editor = container.querySelector('.cell-editor') as HTMLInputElement;
		await fireEvent.input(editor, { target: { value: 'Modified' } });
		await fireEvent.keyDown(editor, { key: 'Enter' });
		expect(screen.getByText('modified')).toBeTruthy();
	});

	it('cancels edit on Escape', async () => {
		const { container } = render(SpreadsheetRenderer, {
			content: objectData,
			isStreaming: false
		});
		const firstDataCell = container.querySelector('.data-cell');
		await fireEvent.dblClick(firstDataCell!);
		const editor = container.querySelector('.cell-editor') as HTMLInputElement;
		await fireEvent.keyDown(editor, { key: 'Escape' });
		expect(container.querySelector('.cell-editor')).toBeNull();
	});

	it('has export button', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		expect(screen.getByLabelText('Export spreadsheet')).toBeTruthy();
	});

	it('shows export menu on click', async () => {
		const { container } = render(SpreadsheetRenderer, {
			content: objectData,
			isStreaming: false
		});
		const exportBtn = screen.getByLabelText('Export spreadsheet');
		await fireEvent.click(exportBtn);
		expect(container.querySelector('.export-menu')).toBeTruthy();
		expect(screen.getByText('Download CSV')).toBeTruthy();
		expect(screen.getByText('Download JSON')).toBeTruthy();
		expect(screen.getByText('Copy as TSV')).toBeTruthy();
	});

	it('copies source on copy button click', async () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		const copyBtn = screen.getByLabelText('Copy source');
		await fireEvent.click(copyBtn);
		expect(navigator.clipboard.writeText).toHaveBeenCalledWith(objectData);
	});

	it('shows row and column count', () => {
		render(SpreadsheetRenderer, { content: objectData, isStreaming: false });
		expect(screen.getByText(/3 rows × 3 columns/)).toBeTruthy();
	});

	it('applies numeric class to numeric cells', () => {
		const { container } = render(SpreadsheetRenderer, {
			content: objectData,
			isStreaming: false
		});
		const numericCells = container.querySelectorAll('.data-cell.numeric');
		expect(numericCells.length).toBeGreaterThan(0);
	});
});

it('edits the original record through sorting and filtering and cancels cleanly', async () => {
	const content = JSON.stringify([
		{ id: '001', n: 7, active: false },
		{ id: '002', n: 0, extra: null }
	]);
	const change = vi.fn();
	const props = { content, isStreaming: false, isEditing: false, oncontentchange: change };
	const { container, rerender } = render(SpreadsheetRenderer, props);
	await fireEvent.click(screen.getByLabelText('Sort by n'));
	await fireEvent.input(screen.getByLabelText('Filter spreadsheet'), { target: { value: '002' } });
	await fireEvent.dblClick(screen.getByText('0'));
	const editor = container.querySelector('.cell-editor')!;
	await fireEvent.input(editor, { target: { value: '-2.5' } });
	await fireEvent.keyDown(editor, { key: 'Enter' });
	expect(JSON.parse(change.mock.lastCall![0])).toEqual([
		{ id: '001', n: 7, active: false },
		{ id: '002', n: -2.5, extra: null }
	]);
	await rerender({ ...props, isEditing: true });
	await fireEvent.click(screen.getByLabelText('Add column'));
	await fireEvent.click(screen.getByLabelText('Add row'));
	expect(JSON.parse(change.mock.lastCall![0])).toHaveLength(3);
	await rerender(props);
	expect(screen.getByText('0')).toBeTruthy();
	expect(screen.queryByText('modified')).toBeNull();
});
