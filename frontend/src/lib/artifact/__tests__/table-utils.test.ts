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
import {
	parseTableContent,
	editedCell,
	serializeTable,
	sortRows,
	filterRows,
	paginateRows,
	exportAsCsv,
	exportAsJson,
	exportAsTabSeparated
} from '../table-utils';

describe('parseTableContent', () => {
	it('parses array of objects', () => {
		const input = JSON.stringify([
			{ name: 'Alice', age: '30' },
			{ name: 'Bob', age: '25' }
		]);
		const result = parseTableContent(input);
		expect(result.columns).toEqual(['name', 'age']);
		expect(result.rows).toEqual([
			['Alice', '30'],
			['Bob', '25']
		]);
	});

	it('parses array of arrays (first row = headers)', () => {
		const input = JSON.stringify([
			['Name', 'Score'],
			['Alice', 90],
			['Bob', 85]
		]);
		const result = parseTableContent(input);
		expect(result.columns).toEqual(['Name', 'Score']);
		expect(result.rows).toEqual([
			['Alice', 90],
			['Bob', 85]
		]);
	});

	it('returns empty for empty array', () => {
		const result = parseTableContent('[]');
		expect(result.columns).toEqual([]);
		expect(result.rows).toEqual([]);
	});

	it('handles null/undefined values in objects', () => {
		const input = JSON.stringify([
			{ a: 'x', b: null },
			{ a: undefined, b: 'y' }
		]);
		const result = parseTableContent(input);
		expect(result.rows[0]).toEqual(['x', null]);
		expect(result.rows[1]).toEqual([undefined, 'y']);
	});

	it('handles missing fields in objects (extra keys from first object)', () => {
		const input = JSON.stringify([{ a: '1', b: '2', c: '3' }, { a: '4' }]);
		const result = parseTableContent(input);
		expect(result.columns).toEqual(['a', 'b', 'c']);
		expect(result.rows[1]).toEqual(['4', undefined, undefined]);
	});

	it('rejects non-array rows in array-of-arrays', () => {
		const input = JSON.stringify([['Col1', 'Col2'], 'not-an-array']);
		expect(() => parseTableContent(input)).toThrow('Invalid row');
	});

	it('throws on empty content', () => {
		expect(() => parseTableContent('')).toThrow('Empty content');
		expect(() => parseTableContent('   ')).toThrow('Empty content');
	});

	it('throws on non-array JSON', () => {
		expect(() => parseTableContent('{"key":"value"}')).toThrow('Content must be a JSON array');
	});

	it('throws on unsupported format (array of primitives)', () => {
		expect(() => parseTableContent('[1, 2, 3]')).toThrow('Unsupported JSON format');
	});

	it('throws on invalid JSON', () => {
		expect(() => parseTableContent('not json')).toThrow();
	});

	it('keeps numbers', () => {
		const input = JSON.stringify([{ val: 42 }, { val: 0 }, { val: -1.5 }]);
		const result = parseTableContent(input);
		expect(result.rows).toEqual([[42], [0], [-1.5]]);
	});

	it('keeps booleans', () => {
		const input = JSON.stringify([{ flag: true }, { flag: false }]);
		const result = parseTableContent(input);
		expect(result.rows).toEqual([[true], [false]]);
	});
});

describe('sortRows', () => {
	const rows = [
		['Charlie', '30'],
		['Alice', '25'],
		['Bob', '35']
	];

	it('returns rows unchanged when direction is null', () => {
		expect(sortRows(rows, 0, null)).toBe(rows);
	});

	it('sorts alphabetically ascending', () => {
		const result = sortRows(rows, 0, 'asc');
		expect(result.map((r) => r[0])).toEqual(['Alice', 'Bob', 'Charlie']);
	});

	it('sorts alphabetically descending', () => {
		const result = sortRows(rows, 0, 'desc');
		expect(result.map((r) => r[0])).toEqual(['Charlie', 'Bob', 'Alice']);
	});

	it('sorts numerically when values are numbers', () => {
		const result = sortRows(rows, 1, 'asc');
		expect(result.map((r) => r[1])).toEqual(['25', '30', '35']);
	});

	it('sorts numerically descending', () => {
		const result = sortRows(rows, 1, 'desc');
		expect(result.map((r) => r[1])).toEqual(['35', '30', '25']);
	});

	it('does not mutate original array', () => {
		const original = [...rows];
		sortRows(rows, 0, 'asc');
		expect(rows).toEqual(original);
	});

	it('handles empty values gracefully', () => {
		const withEmpty = [
			['', '5'],
			['A', ''],
			['B', '10']
		];
		const result = sortRows(withEmpty, 0, 'asc');
		expect(result[0][0]).toBe('');
	});

	it('handles out-of-bounds column index', () => {
		const result = sortRows(rows, 99, 'asc');
		expect(result).toHaveLength(3);
	});
});

describe('filterRows', () => {
	const rows = [
		['Alice', 'Engineer'],
		['Bob', 'Designer'],
		['Charlie', 'Engineer']
	];

	it('returns all rows for empty query', () => {
		expect(filterRows(rows, '')).toBe(rows);
		expect(filterRows(rows, '   ')).toBe(rows);
	});

	it('filters case-insensitively', () => {
		const result = filterRows(rows, 'alice');
		expect(result).toHaveLength(1);
		expect(result[0][0]).toBe('Alice');
	});

	it('matches across any column', () => {
		const result = filterRows(rows, 'engineer');
		expect(result).toHaveLength(2);
	});

	it('returns empty array when no match', () => {
		expect(filterRows(rows, 'nonexistent')).toEqual([]);
	});

	it('matches partial strings', () => {
		const result = filterRows(rows, 'sig');
		expect(result).toHaveLength(1);
		expect(result[0][0]).toBe('Bob');
	});
});

describe('paginateRows', () => {
	const rows = Array.from({ length: 120 }, (_, i) => [`row-${i}`]);

	it('returns correct first page', () => {
		const result = paginateRows(rows, 0, 50);
		expect(result.pageRows).toHaveLength(50);
		expect(result.totalPages).toBe(3);
		expect(result.pageRows[0][0]).toBe('row-0');
	});

	it('returns correct second page', () => {
		const result = paginateRows(rows, 1, 50);
		expect(result.pageRows).toHaveLength(50);
		expect(result.pageRows[0][0]).toBe('row-50');
	});

	it('returns partial last page', () => {
		const result = paginateRows(rows, 2, 50);
		expect(result.pageRows).toHaveLength(20);
		expect(result.pageRows[0][0]).toBe('row-100');
	});

	it('clamps page to valid range (too high)', () => {
		const result = paginateRows(rows, 999, 50);
		expect(result.pageRows).toHaveLength(20);
	});

	it('clamps page to valid range (negative)', () => {
		const result = paginateRows(rows, -1, 50);
		expect(result.pageRows).toHaveLength(50);
		expect(result.pageRows[0][0]).toBe('row-0');
	});

	it('returns at least 1 total page for empty rows', () => {
		const result = paginateRows([], 0, 50);
		expect(result.totalPages).toBe(1);
		expect(result.pageRows).toEqual([]);
	});
});

describe('exportAsCsv', () => {
	it('produces valid CSV', () => {
		const csv = exportAsCsv(
			['Name', 'City'],
			[
				['Alice', 'New York'],
				['Bob', 'LA']
			]
		);
		const lines = csv.split('\n');
		expect(lines[0]).toBe('Name,City');
		expect(lines[1]).toBe('Alice,New York');
		expect(lines[2]).toBe('Bob,LA');
	});

	it('escapes commas in fields', () => {
		const csv = exportAsCsv(['A'], [['value, with comma']]);
		expect(csv).toContain('"value, with comma"');
	});

	it('escapes double quotes in fields', () => {
		const csv = exportAsCsv(['A'], [['say "hello"']]);
		expect(csv).toContain('"say ""hello"""');
	});

	it('escapes newlines in fields', () => {
		const csv = exportAsCsv(['A'], [['line1\nline2']]);
		expect(csv).toContain('"line1\nline2"');
	});

	it('handles missing row values', () => {
		const csv = exportAsCsv(['A', 'B', 'C'], [['1']]);
		const lines = csv.split('\n');
		expect(lines[1]).toBe('1,,');
	});
});

describe('exportAsJson', () => {
	it('produces array of objects', () => {
		const json = exportAsJson(['name', 'age'], [['Alice', '30']]);
		const parsed = JSON.parse(json);
		expect(parsed).toEqual([{ name: 'Alice', age: '30' }]);
	});

	it('fills missing values with empty string', () => {
		const json = exportAsJson(['a', 'b'], [['x']]);
		const parsed = JSON.parse(json);
		expect(parsed[0]).toEqual({ a: 'x', b: '' });
	});
});

describe('exportAsTabSeparated', () => {
	it('produces TSV', () => {
		const tsv = exportAsTabSeparated(
			['A', 'B'],
			[
				['1', '2'],
				['3', '4']
			]
		);
		const lines = tsv.split('\n');
		expect(lines[0]).toBe('A\tB');
		expect(lines[1]).toBe('1\t2');
		expect(lines[2]).toBe('3\t4');
	});

	it('handles missing row values', () => {
		const tsv = exportAsTabSeparated(['A', 'B'], [['1']]);
		const lines = tsv.split('\n');
		expect(lines[1]).toBe('1\t');
	});
});

it('round trips sparse records, later columns and typed cells without interpreting labels', () => {
	const source =
		'[{"id":"001","n":0,"flag":false,"blank":"","price":-1.5},{"id":"002","other":null,"__proto__":"x"}]';
	const t = parseTableContent(source);
	expect(JSON.parse(serializeTable(t))).toEqual(JSON.parse(source));
	expect(JSON.parse(exportAsJson(t.columns, t.rows))).toEqual(JSON.parse(source));
	expect(exportAsCsv(t.columns, t.rows)).toContain('001,0,false,,-1.5');
	expect(editedCell('001', '002')).toBe('002');
	expect(editedCell(4, '-2.75')).toBe(-2.75);
	expect(editedCell(4, '003')).toBe('003');
	expect(editedCell(true, 'false')).toBe(false);
	expect(editedCell(4, 'n/a')).toBe('n/a');
	expect(editedCell(null, '')).toBeNull();
});
it('does not save truncated grids or discard extra fields', () => {
	for (const partial of [
		parseTableContent('[["a"],[1],[2]]', 1),
		parseTableContent('[{"a":1},{"b":2}]', 10, 1)
	])
		expect(() => serializeTable(partial)).toThrow('partial');
	for (const raw of [
		'[["a"],[1,2]]',
		'[["a","a"],[1,2]]',
		'[{"a":9007199254740993}]',
		'[{"a":{} }]'
	])
		expect(() => parseTableContent(raw)).toThrow();
});
