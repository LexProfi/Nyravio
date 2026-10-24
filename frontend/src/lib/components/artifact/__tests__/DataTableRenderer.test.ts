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
import DataTableRenderer from '../DataTableRenderer.svelte';

beforeEach(() => {
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

afterEach(() => {
	cleanup();
});

const validObjectData = JSON.stringify([
	{ name: 'Alice', age: '30', city: 'NYC' },
	{ name: 'Bob', age: '25', city: 'LA' },
	{ name: 'Charlie', age: '35', city: 'SF' }
]);

const validArrayData = JSON.stringify([
	['Name', 'Score'],
	['Alice', '90'],
	['Bob', '85']
]);

describe('DataTableRenderer', () => {
	it('renders table with column headers from object data', () => {
		render(DataTableRenderer, { content: validObjectData, isStreaming: false });
		expect(screen.getByText('name')).toBeTruthy();
		expect(screen.getByText('age')).toBeTruthy();
		expect(screen.getByText('city')).toBeTruthy();
	});

	it('renders table rows from object data', () => {
		render(DataTableRenderer, { content: validObjectData, isStreaming: false });
		expect(screen.getByText('Alice')).toBeTruthy();
		expect(screen.getByText('Bob')).toBeTruthy();
		expect(screen.getByText('Charlie')).toBeTruthy();
	});

	it('renders table from array-of-arrays data', () => {
		render(DataTableRenderer, { content: validArrayData, isStreaming: false });
		expect(screen.getByText('Name')).toBeTruthy();
		expect(screen.getByText('Score')).toBeTruthy();
		expect(screen.getByText('Alice')).toBeTruthy();
		expect(screen.getByText('90')).toBeTruthy();
	});

	it('shows Data Table label', () => {
		render(DataTableRenderer, { content: validObjectData, isStreaming: false });
		expect(screen.getByText('Data Table')).toBeTruthy();
	});

	it('shows error state for invalid JSON', () => {
		render(DataTableRenderer, { content: 'not valid json', isStreaming: false });
		expect(screen.getByText(/Failed to parse table data/)).toBeTruthy();
		expect(screen.getByText('not valid json')).toBeTruthy();
	});

	it('shows error state for non-array JSON', () => {
		render(DataTableRenderer, { content: '{"key":"value"}', isStreaming: false });
		expect(screen.getByText(/Failed to parse table data/)).toBeTruthy();
	});

	it('shows empty state for empty array', () => {
		render(DataTableRenderer, { content: '[]', isStreaming: false });
		expect(screen.getByText(/Empty table/)).toBeTruthy();
	});

	it('shows streaming indicator when streaming', () => {
		render(DataTableRenderer, { content: validObjectData, isStreaming: true });
		expect(screen.getByText('Loading data...')).toBeTruthy();
	});

	it('renders sort buttons for each column', () => {
		render(DataTableRenderer, { content: validObjectData, isStreaming: false });
		expect(screen.getByLabelText('Sort by name')).toBeTruthy();
		expect(screen.getByLabelText('Sort by age')).toBeTruthy();
		expect(screen.getByLabelText('Sort by city')).toBeTruthy();
	});

	it('sorts rows when column header is clicked', async () => {
		const { container } = render(DataTableRenderer, {
			content: validObjectData,
			isStreaming: false
		});
		const sortBtn = screen.getByLabelText('Sort by name');
		await fireEvent.click(sortBtn);
		const cells = container.querySelectorAll('tbody td:first-child');
		const names = Array.from(cells).map((td) => td.textContent);
		expect(names).toEqual(['Alice', 'Bob', 'Charlie']);
	});

	it('has filter input', () => {
		render(DataTableRenderer, { content: validObjectData, isStreaming: false });
		expect(screen.getByPlaceholderText('Filter rows...')).toBeTruthy();
	});

	it('filters rows when search query is entered', async () => {
		const { container } = render(DataTableRenderer, {
			content: validObjectData,
			isStreaming: false
		});
		const input = screen.getByPlaceholderText('Filter rows...');
		await fireEvent.input(input, { target: { value: 'Alice' } });
		const rows = container.querySelectorAll('tbody tr');
		expect(rows).toHaveLength(1);
		expect(rows[0].textContent).toContain('Alice');
	});

	it('shows no matching rows message when filter has no results', async () => {
		render(DataTableRenderer, { content: validObjectData, isStreaming: false });
		const input = screen.getByPlaceholderText('Filter rows...');
		await fireEvent.input(input, { target: { value: 'nonexistent' } });
		expect(screen.getByText('No matching rows')).toBeTruthy();
	});

	it('has copy button', () => {
		render(DataTableRenderer, { content: validObjectData, isStreaming: false });
		expect(screen.getByLabelText('Copy table')).toBeTruthy();
	});

	it('copies TSV to clipboard on copy click', async () => {
		render(DataTableRenderer, { content: validObjectData, isStreaming: false });
		const copyBtn = screen.getByLabelText('Copy table');
		await fireEvent.click(copyBtn);
		expect(navigator.clipboard.writeText).toHaveBeenCalled();
		const callArg = (navigator.clipboard.writeText as ReturnType<typeof vi.fn>).mock
			.calls[0][0] as string;
		expect(callArg).toContain('name\tage\tcity');
	});

	it('does not show pagination for few rows', () => {
		render(DataTableRenderer, { content: validObjectData, isStreaming: false });
		expect(screen.queryByLabelText('Next page')).toBeNull();
	});

	it('shows pagination for many rows', () => {
		const manyRows = Array.from({ length: 60 }, (_, i) => ({ id: String(i), val: `row-${i}` }));
		render(DataTableRenderer, { content: JSON.stringify(manyRows), isStreaming: false });
		expect(screen.getByLabelText('Next page')).toBeTruthy();
		expect(screen.getByText('60 rows')).toBeTruthy();
		expect(screen.getByText('1 / 2')).toBeTruthy();
	});
});
