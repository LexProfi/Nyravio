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
import { computeDiff } from '../diff.ts';

describe('computeDiff', () => {
	it('returns empty hunks for identical texts', () => {
		const result = computeDiff('hello\nworld', 'hello\nworld');
		expect(result.hunks).toHaveLength(0);
		expect(result.summary.additions).toBe(0);
		expect(result.summary.deletions).toBe(0);
	});

	it('returns empty hunks when both texts are empty', () => {
		const result = computeDiff('', '');
		expect(result.hunks).toHaveLength(0);
		expect(result.summary.additions).toBe(0);
		expect(result.summary.deletions).toBe(0);
	});

	it('detects all additions when old text is empty', () => {
		const result = computeDiff('', 'line1\nline2\nline3');
		expect(result.summary.additions).toBe(3);
		expect(result.summary.deletions).toBe(0);
		const allLines = result.hunks.flatMap((h) => h.lines);
		expect(allLines.every((l) => l.kind === 'add')).toBe(true);
		expect(allLines.map((l) => l.content)).toEqual(['line1', 'line2', 'line3']);
	});

	it('detects all deletions when new text is empty', () => {
		const result = computeDiff('line1\nline2\nline3', '');
		expect(result.summary.additions).toBe(0);
		expect(result.summary.deletions).toBe(3);
		const allLines = result.hunks.flatMap((h) => h.lines);
		expect(allLines.every((l) => l.kind === 'delete')).toBe(true);
	});

	it('detects a single-line change', () => {
		const result = computeDiff('hello\nworld', 'hello\nearth');
		expect(result.summary.additions).toBe(1);
		expect(result.summary.deletions).toBe(1);
		const allLines = result.hunks.flatMap((h) => h.lines);
		const deleted = allLines.find((l) => l.kind === 'delete');
		const added = allLines.find((l) => l.kind === 'add');
		expect(deleted?.content).toBe('world');
		expect(added?.content).toBe('earth');
	});

	it('detects multi-line insertion in the middle', () => {
		const old = 'a\nb\nc';
		const newText = 'a\nb\nx\ny\nc';
		const result = computeDiff(old, newText);
		expect(result.summary.additions).toBe(2);
		expect(result.summary.deletions).toBe(0);
		const addedLines = result.hunks.flatMap((h) => h.lines).filter((l) => l.kind === 'add');
		expect(addedLines.map((l) => l.content)).toEqual(['x', 'y']);
	});

	it('detects multi-line deletion in the middle', () => {
		const old = 'a\nb\nx\ny\nc';
		const newText = 'a\nb\nc';
		const result = computeDiff(old, newText);
		expect(result.summary.additions).toBe(0);
		expect(result.summary.deletions).toBe(2);
		const deletedLines = result.hunks.flatMap((h) => h.lines).filter((l) => l.kind === 'delete');
		expect(deletedLines.map((l) => l.content)).toEqual(['x', 'y']);
	});

	it('handles mixed changes (realistic diff)', () => {
		const old = 'function hello() {\n  return "hello";\n}\n\nconst x = 1;';
		const newText = 'function hello() {\n  return "world";\n}\n\nconst x = 2;\nconst y = 3;';
		const result = computeDiff(old, newText);
		expect(result.summary.additions).toBeGreaterThan(0);
		expect(result.summary.deletions).toBeGreaterThan(0);
	});

	it('produces separate hunks when changes are far apart (context=3)', () => {
		// 10 lines of padding between two changes — should produce 2 hunks
		const lines = Array.from({ length: 20 }, (_, i) => `line${i}`);
		const oldLines = [...lines];
		const newLines = [...lines];
		newLines[2] = 'CHANGED_2';
		newLines[17] = 'CHANGED_17';
		const result = computeDiff(oldLines.join('\n'), newLines.join('\n'), 3);
		expect(result.hunks.length).toBe(2);
	});

	it('respects context lines = 0', () => {
		const old = 'a\nb\nc\nd\ne';
		const newText = 'a\nb\nX\nd\ne';
		const result = computeDiff(old, newText, 0);
		// With 0 context, hunks should only contain changed lines
		const allLines = result.hunks.flatMap((h) => h.lines);
		expect(allLines.every((l) => l.kind !== 'equal')).toBe(true);
	});

	it('handles trailing newline difference', () => {
		const result = computeDiff('hello\nworld', 'hello\nworld\n');
		// Splitting "hello\nworld\n" gives ["hello", "world", ""]
		expect(result.summary.additions).toBe(1);
		expect(result.summary.deletions).toBe(0);
	});

	it('handles large identical prefix/suffix with compact hunks', () => {
		const prefix = Array.from({ length: 50 }, (_, i) => `prefix${i}`);
		const suffix = Array.from({ length: 50 }, (_, i) => `suffix${i}`);
		const old = [...prefix, 'old_middle', ...suffix].join('\n');
		const newText = [...prefix, 'new_middle', ...suffix].join('\n');
		const result = computeDiff(old, newText, 3);
		expect(result.hunks).toHaveLength(1);
		// Hunk should be compact — not include all 100 unchanged lines
		const hunkLineCount = result.hunks[0].lines.length;
		expect(hunkLineCount).toBeLessThan(20);
	});

	it('handles unicode content', () => {
		const old = '日本語\nテスト\n改行';
		const newText = '日本語\n変更済み\n改行';
		const result = computeDiff(old, newText);
		expect(result.summary.additions).toBe(1);
		expect(result.summary.deletions).toBe(1);
		const added = result.hunks.flatMap((h) => h.lines).find((l) => l.kind === 'add');
		expect(added?.content).toBe('変更済み');
	});

	it('produces accurate summary counts', () => {
		const old = 'a\nb\nc\nd\ne';
		const newText = 'a\nB\nC\nd\ne\nf';
		const result = computeDiff(old, newText);
		const manualAdds = result.hunks.flatMap((h) => h.lines).filter((l) => l.kind === 'add').length;
		const manualDels = result.hunks
			.flatMap((h) => h.lines)
			.filter((l) => l.kind === 'delete').length;
		expect(result.summary.additions).toBe(manualAdds);
		expect(result.summary.deletions).toBe(manualDels);
	});

	it('assigns correct line numbers', () => {
		const old = 'a\nb\nc';
		const newText = 'a\nX\nc';
		const result = computeDiff(old, newText);
		const allLines = result.hunks.flatMap((h) => h.lines);
		const deleted = allLines.find((l) => l.kind === 'delete');
		const added = allLines.find((l) => l.kind === 'add');
		expect(deleted?.oldLineNumber).toBe(2);
		expect(deleted?.newLineNumber).toBeNull();
		expect(added?.newLineNumber).toBe(2);
		expect(added?.oldLineNumber).toBeNull();
		// Equal lines should have both line numbers
		const equal = allLines.filter((l) => l.kind === 'equal');
		for (const eq of equal) {
			expect(eq.oldLineNumber).not.toBeNull();
			expect(eq.newLineNumber).not.toBeNull();
		}
	});

	it('records hunk ranges correctly', () => {
		const old = 'a\nb\nc\nd\ne';
		const newText = 'a\nb\nX\nd\ne';
		const result = computeDiff(old, newText, 1);
		expect(result.hunks).toHaveLength(1);
		const hunk = result.hunks[0];
		expect(hunk.oldStart).toBe(2);
		expect(hunk.newStart).toBe(2);
		expect(hunk.oldCount).toBeGreaterThan(0);
		expect(hunk.newCount).toBeGreaterThan(0);
	});
});
