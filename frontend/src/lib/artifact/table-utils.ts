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

export type Cell = string | number | boolean | null | undefined;
export type TableRow = Cell[];

export interface TableData {
	columns: string[];
	rows: TableRow[];
	// Only matrix inputs have a header row. Record rows use undefined for absent keys.
	header?: TableRow;
	truncated: boolean;
}

export type SortDirection = 'asc' | 'desc' | null;
export interface PaginationResult {
	pageRows: TableRow[];
	totalPages: number;
}

export function displayCell(value: Cell): string {
	return String(value ?? '');
}

export function editedCell(previous: Cell, text: string): Cell {
	if (displayCell(previous) === text) return previous;
	if (typeof previous === 'number' && /^-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?$/.test(text)) {
		const value = Number(text);
		if (Number.isFinite(value) && (!Number.isInteger(value) || Number.isSafeInteger(value)))
			return value;
	}
	if (typeof previous === 'boolean' && (text === 'true' || text === 'false'))
		return text === 'true';
	return text;
}

function scalar(value: unknown): Cell {
	if (value === null || typeof value === 'boolean' || typeof value === 'string') return value;
	if (
		typeof value === 'number' &&
		Number.isFinite(value) &&
		(!Number.isInteger(value) || Number.isSafeInteger(value))
	)
		return value;
	throw new Error('Unsupported or unsafe cell value. Use the original source.');
}

export function parseTableContent(
	content: string,
	maxRows = Infinity,
	maxColumns = Infinity
): TableData {
	if (!content.trim()) throw new Error('Empty content');
	const parsed: unknown = JSON.parse(content);
	if (!Array.isArray(parsed)) throw new Error('Content must be a JSON array');
	const first: unknown = parsed[0];
	if (!parsed.length) return { columns: [], rows: [], truncated: false };
	if (Array.isArray(first)) {
		const header = first.slice(0, maxColumns).map(scalar);
		const columns = header.map(displayCell);
		if (new Set(columns).size !== columns.length)
			throw new Error('Duplicate column names. Use the original source.');
		const rows = parsed.slice(1, maxRows + 1).map((row: unknown) => {
			if (!Array.isArray(row) || row.length > first.length)
				throw new Error('Invalid row or missing column headers. Use the original source.');
			return row.slice(0, maxColumns).map(scalar);
		});
		return {
			header,
			columns,
			rows,
			truncated: first.length > maxColumns || parsed.length - 1 > maxRows
		};
	}
	if (!first || typeof first !== 'object')
		throw new Error('Unsupported JSON format: expected array of objects or array of arrays');
	const records = parsed.slice(0, maxRows);
	const keys = new Set<string>();
	for (const item of records) {
		if (!item || typeof item !== 'object' || Array.isArray(item))
			throw new Error('Mixed table formats. Use the original source.');
		for (const key of Object.keys(item)) keys.add(key);
	}
	const columns = Array.from(keys).slice(0, maxColumns);
	// Sparse records should not expand a small JSON document into an unbounded grid.
	if (columns.length * records.length > 5_000_000)
		throw new Error('Table too large. Use the original source.');
	const rows = records.map((record: Record<string, unknown>) =>
		columns.map((k) => (Object.hasOwn(record, k) ? scalar(record[k]) : undefined))
	);
	return { columns, rows, truncated: keys.size > maxColumns || parsed.length > maxRows };
}

export function serializeTable(table: TableData): string {
	if (table.truncated) throw new Error('Cannot save a partial table');
	return table.header
		? JSON.stringify([table.header, ...table.rows])
		: JSON.stringify(asRecords(table.columns, table.rows));
}

function asRecords(columns: string[], rows: TableRow[]) {
	return rows.map((row) =>
		Object.fromEntries(columns.map((key, i) => [key, i < row.length ? row[i] : '']))
	);
}

export function sortRows(
	rows: TableRow[],
	columnIndex: number,
	direction: SortDirection
): TableRow[] {
	if (direction === null) return rows;

	const sorted = [...rows];
	const multiplier = direction === 'asc' ? 1 : -1;

	sorted.sort((a, b) => {
		const aVal = displayCell(a[columnIndex]);
		const bVal = displayCell(b[columnIndex]);

		const aNum = Number(aVal);
		const bNum = Number(bVal);
		if (!isNaN(aNum) && !isNaN(bNum) && aVal !== '' && bVal !== '') {
			return (aNum - bNum) * multiplier;
		}

		return aVal.localeCompare(bVal) * multiplier;
	});

	return sorted;
}

export function filterRows(rows: TableRow[], query: string): TableRow[] {
	if (!query.trim()) return rows;

	const lower = query.toLowerCase();
	return rows.filter((row) => row.some((cell) => displayCell(cell).toLowerCase().includes(lower)));
}

export function paginateRows(rows: TableRow[], page: number, pageSize: number): PaginationResult {
	const totalPages = Math.max(1, Math.ceil(rows.length / pageSize));
	const safePage = Math.min(Math.max(0, page), totalPages - 1);
	const start = safePage * pageSize;
	const pageRows = rows.slice(start, start + pageSize);
	return { pageRows, totalPages };
}

function escapeCsvField(cell: Cell): string {
	if (typeof cell === 'number') return String(cell);
	const value = displayCell(cell);
	// Prefix-neutralize formula injection: Excel/Sheets interpret cells starting
	// with =, +, -, @, tab or carriage-return as formulas.
	let safe = value;
	if (/^[=+\-@\t\r]/.test(safe)) {
		safe = "'" + safe;
	}
	if (safe.includes(',') || safe.includes('"') || safe.includes('\n') || safe.includes('\r')) {
		return `"${safe.replace(/"/g, '""')}"`;
	}
	return safe;
}

export function exportAsCsv(columns: string[], rows: TableRow[]): string {
	const header = columns.map(escapeCsvField).join(',');
	const body = rows
		.map((row) => columns.map((_, i) => escapeCsvField(i < row.length ? row[i] : '')).join(','))
		.join('\n');
	return header + '\n' + body;
}

export function exportAsJson(columns: string[], rows: TableRow[]): string {
	return JSON.stringify(asRecords(columns, rows), null, 2);
}

export function exportAsTabSeparated(columns: string[], rows: TableRow[]): string {
	const header = columns.join('\t');
	const body = rows
		.map((row) => columns.map((_, i) => (i < row.length ? row[i] : '')).join('\t'))
		.join('\n');
	return header + '\n' + body;
}
