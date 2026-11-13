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

export interface TableData {
	columns: string[];
	rows: string[][];
}

export type SortDirection = 'asc' | 'desc' | null;

export interface PaginationResult {
	pageRows: string[][];
	totalPages: number;
}

export function parseTableContent(content: string): TableData {
	const trimmed = content.trim();
	if (!trimmed) throw new Error('Empty content');

	const parsed: unknown = JSON.parse(trimmed);

	if (!Array.isArray(parsed)) {
		throw new Error('Content must be a JSON array');
	}

	if (parsed.length === 0) {
		return { columns: [], rows: [] };
	}

	const first = parsed[0];

	// Array of objects: keys = columns
	if (first !== null && typeof first === 'object' && !Array.isArray(first)) {
		const columns = Object.keys(first as Record<string, unknown>);
		const rows = parsed.map((item) => {
			const obj = item as Record<string, unknown>;
			return columns.map((col) => String(obj[col] ?? ''));
		});
		return { columns, rows };
	}

	// Array of arrays: first = headers, rest = rows
	if (Array.isArray(first)) {
		const columns = first.map((v) => String(v ?? ''));
		const rows = parsed.slice(1).map((row) => {
			if (!Array.isArray(row)) return columns.map(() => '');
			return columns.map((_, i) => String((row as unknown[])[i] ?? ''));
		});
		return { columns, rows };
	}

	throw new Error('Unsupported JSON format: expected array of objects or array of arrays');
}

export function sortRows(
	rows: string[][],
	columnIndex: number,
	direction: SortDirection
): string[][] {
	if (direction === null) return rows;

	const sorted = [...rows];
	const multiplier = direction === 'asc' ? 1 : -1;

	sorted.sort((a, b) => {
		const aVal = columnIndex < a.length ? a[columnIndex] : '';
		const bVal = columnIndex < b.length ? b[columnIndex] : '';

		const aNum = Number(aVal);
		const bNum = Number(bVal);
		if (!isNaN(aNum) && !isNaN(bNum) && aVal !== '' && bVal !== '') {
			return (aNum - bNum) * multiplier;
		}

		return aVal.localeCompare(bVal) * multiplier;
	});

	return sorted;
}

export function filterRows(rows: string[][], query: string): string[][] {
	if (!query.trim()) return rows;

	const lower = query.toLowerCase();
	return rows.filter((row) => row.some((cell) => cell.toLowerCase().includes(lower)));
}

export function paginateRows(rows: string[][], page: number, pageSize: number): PaginationResult {
	const totalPages = Math.max(1, Math.ceil(rows.length / pageSize));
	const safePage = Math.min(Math.max(0, page), totalPages - 1);
	const start = safePage * pageSize;
	const pageRows = rows.slice(start, start + pageSize);
	return { pageRows, totalPages };
}

function escapeCsvField(value: string): string {
	// Prefix-neutralize formula injection: Excel/Sheets interpret cells starting
	// with =, +, -, @, tab or carriage-return as formulas.
	let safe = value;
	if (/^[=+\-@\t\r]/.test(safe)) {
		safe = "'" + safe;
	}
	if (safe.includes(',') || safe.includes('"') || safe.includes('\n')) {
		return `"${safe.replace(/"/g, '""')}"`;
	}
	return safe;
}

export function exportAsCsv(columns: string[], rows: string[][]): string {
	const header = columns.map(escapeCsvField).join(',');
	const body = rows
		.map((row) => columns.map((_, i) => escapeCsvField(i < row.length ? row[i] : '')).join(','))
		.join('\n');
	return header + '\n' + body;
}

export function exportAsJson(columns: string[], rows: string[][]): string {
	const objects = rows.map((row) => {
		const obj: Record<string, string> = {};
		columns.forEach((col, i) => {
			obj[col] = i < row.length ? row[i] : '';
		});
		return obj;
	});
	return JSON.stringify(objects, null, 2);
}

export function exportAsTabSeparated(columns: string[], rows: string[][]): string {
	const header = columns.join('\t');
	const body = rows
		.map((row) => columns.map((_, i) => (i < row.length ? row[i] : '')).join('\t'))
		.join('\n');
	return header + '\n' + body;
}
