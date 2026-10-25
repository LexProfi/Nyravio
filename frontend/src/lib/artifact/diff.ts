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

// --- Types ---

export type DiffLineKind = 'equal' | 'add' | 'delete';

export interface DiffLine {
	kind: DiffLineKind;
	content: string;
	oldLineNumber: number | null;
	newLineNumber: number | null;
}

export interface DiffHunk {
	lines: DiffLine[];
	oldStart: number;
	oldCount: number;
	newStart: number;
	newCount: number;
}

export interface DiffSummary {
	additions: number;
	deletions: number;
}

export interface DiffResult {
	hunks: DiffHunk[];
	summary: DiffSummary;
}

export type DiffViewStyle = 'side-by-side' | 'inline';

// --- Myers diff algorithm ---

/**
 * Core Myers O(ND) diff producing an edit script of DiffLine entries.
 * Operates on arrays of strings (lines).
 */
function myersDiff(oldLines: string[], newLines: string[]): DiffLine[] {
	const n = oldLines.length;
	const m = newLines.length;
	const max = n + m;

	// Fast path: both empty
	if (max === 0) return [];

	// Fast path: one side empty
	if (n === 0) {
		return newLines.map((line, i) => ({
			kind: 'add' as const,
			content: line,
			oldLineNumber: null,
			newLineNumber: i + 1
		}));
	}
	if (m === 0) {
		return oldLines.map((line, i) => ({
			kind: 'delete' as const,
			content: line,
			oldLineNumber: i + 1,
			newLineNumber: null
		}));
	}

	// v[k] stores the furthest-reaching x for diagonal k
	// offset by max so negative indices work
	const size = 2 * max + 1;
	const v = new Int32Array(size);
	const trace: Int32Array[] = [];

	// Forward pass — find shortest edit script length
	outer: for (let d = 0; d <= max; d++) {
		trace.push(v.slice());
		for (let k = -d; k <= d; k += 2) {
			const kOff = k + max;
			let x: number;
			if (k === -d || (k !== d && v[kOff - 1] < v[kOff + 1])) {
				x = v[kOff + 1]; // move down (insert)
			} else {
				x = v[kOff - 1] + 1; // move right (delete)
			}
			let y = x - k;
			// Follow diagonal (equal lines)
			while (x < n && y < m && oldLines[x] === newLines[y]) {
				x++;
				y++;
			}
			v[kOff] = x;
			if (x >= n && y >= m) break outer;
		}
	}

	// Backtrack to reconstruct the edit script
	const edits: Array<{ kind: DiffLineKind; oldIdx: number; newIdx: number }> = [];
	let x = n;
	let y = m;

	for (let d = trace.length - 1; d > 0; d--) {
		const prev = trace[d];
		const k = x - y;
		const kOff = k + max;

		let prevK: number;
		if (k === -d || (k !== d && prev[kOff - 1] < prev[kOff + 1])) {
			prevK = k + 1; // came from insert (down)
		} else {
			prevK = k - 1; // came from delete (right)
		}
		const prevX = prev[prevK + max];
		const prevY = prevX - prevK;

		// Diagonal (equal) moves
		while (x > prevX && y > prevY) {
			x--;
			y--;
			edits.push({ kind: 'equal', oldIdx: x, newIdx: y });
		}

		if (d > 0) {
			if (x === prevX) {
				// Insert
				y--;
				edits.push({ kind: 'add', oldIdx: -1, newIdx: y });
			} else {
				// Delete
				x--;
				edits.push({ kind: 'delete', oldIdx: x, newIdx: -1 });
			}
		}
	}

	// Handle remaining diagonal at d=0
	while (x > 0 && y > 0) {
		x--;
		y--;
		edits.push({ kind: 'equal', oldIdx: x, newIdx: y });
	}

	edits.reverse();

	// Convert index-based edits to DiffLine entries with line numbers
	let oldLineNum = 0;
	let newLineNum = 0;
	return edits.map((edit) => {
		if (edit.kind === 'equal') {
			oldLineNum++;
			newLineNum++;
			return {
				kind: 'equal' as const,
				content: oldLines[edit.oldIdx],
				oldLineNumber: oldLineNum,
				newLineNumber: newLineNum
			};
		} else if (edit.kind === 'delete') {
			oldLineNum++;
			return {
				kind: 'delete' as const,
				content: oldLines[edit.oldIdx],
				oldLineNumber: oldLineNum,
				newLineNumber: null
			};
		} else {
			newLineNum++;
			return {
				kind: 'add' as const,
				content: newLines[edit.newIdx],
				oldLineNumber: null,
				newLineNumber: newLineNum
			};
		}
	});
}

/**
 * Groups a flat DiffLine array into context-aware hunks.
 * Equal lines beyond `contextLines` from any change are collapsed.
 */
function buildHunks(lines: DiffLine[], contextLines: number): DiffHunk[] {
	if (lines.length === 0) return [];

	// Find indices of changed lines
	const changeIndices: number[] = [];
	for (let i = 0; i < lines.length; i++) {
		if (lines[i].kind !== 'equal') changeIndices.push(i);
	}

	// No changes — identical texts
	if (changeIndices.length === 0) return [];

	// Build ranges: each change expands to [change - context, change + context]
	// Merge overlapping ranges into hunks
	const ranges: Array<[number, number]> = [];
	let rangeStart = Math.max(0, changeIndices[0] - contextLines);
	let rangeEnd = Math.min(lines.length - 1, changeIndices[0] + contextLines);

	for (let i = 1; i < changeIndices.length; i++) {
		const start = Math.max(0, changeIndices[i] - contextLines);
		const end = Math.min(lines.length - 1, changeIndices[i] + contextLines);
		if (start <= rangeEnd + 1) {
			// Merge
			rangeEnd = end;
		} else {
			ranges.push([rangeStart, rangeEnd]);
			rangeStart = start;
			rangeEnd = end;
		}
	}
	ranges.push([rangeStart, rangeEnd]);

	// Convert ranges to hunks
	return ranges.map(([start, end]) => {
		const hunkLines = lines.slice(start, end + 1);
		let oldStart = 0;
		let oldCount = 0;
		let newStart = 0;
		let newCount = 0;

		for (const line of hunkLines) {
			if (line.kind === 'equal' || line.kind === 'delete') {
				if (oldStart === 0 && line.oldLineNumber !== null) oldStart = line.oldLineNumber;
				oldCount++;
			}
			if (line.kind === 'equal' || line.kind === 'add') {
				if (newStart === 0 && line.newLineNumber !== null) newStart = line.newLineNumber;
				newCount++;
			}
		}

		return { lines: hunkLines, oldStart, oldCount, newStart, newCount };
	});
}

/**
 * Computes summary statistics from hunks.
 */
function computeSummary(hunks: DiffHunk[]): DiffSummary {
	let additions = 0;
	let deletions = 0;
	for (const hunk of hunks) {
		for (const line of hunk.lines) {
			if (line.kind === 'add') additions++;
			else if (line.kind === 'delete') deletions++;
		}
	}
	return { additions, deletions };
}

/**
 * Primary entry point. Computes a line-level diff between two texts.
 *
 * @param oldText - The original text
 * @param newText - The modified text
 * @param contextLines - Number of equal lines to include around changes (default 3)
 * @returns DiffResult with hunks and summary statistics
 */
export function computeDiff(oldText: string, newText: string, contextLines = 3): DiffResult {
	const oldLines = oldText.length === 0 ? [] : oldText.split('\n');
	const newLines = newText.length === 0 ? [] : newText.split('\n');

	const diffLines = myersDiff(oldLines, newLines);
	const hunks = buildHunks(diffLines, contextLines);
	const summary = computeSummary(hunks);

	return { hunks, summary };
}
