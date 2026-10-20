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

import type { FuzzyMatch } from './types.ts';

const SCORE_EXACT_SUBSTRING = 100;
const SCORE_PREFIX_BONUS = 50;
const SCORE_WORD_BOUNDARY_BONUS = 30;
const SCORE_CONSECUTIVE_BONUS = 5;
const SCORE_BASE_CHAR = 1;

export function fuzzyMatch(query: string, target: string): FuzzyMatch | null {
	if (query.length === 0) return { score: 0, indices: [] };
	if (query.length > target.length) return null;

	const queryLower = query.toLowerCase();
	const targetLower = target.toLowerCase();

	const substringIndex = targetLower.indexOf(queryLower);
	if (substringIndex !== -1) {
		const indices: number[] = [];
		for (let i = substringIndex; i < substringIndex + query.length; i++) {
			indices.push(i);
		}
		let score = SCORE_EXACT_SUBSTRING + query.length;
		if (substringIndex === 0) score += SCORE_PREFIX_BONUS;
		return { score, indices };
	}

	const indices: number[] = [];
	let score = 0;
	let targetIdx = 0;
	let prevMatchIdx = -2;

	for (let qi = 0; qi < queryLower.length; qi++) {
		const qChar = queryLower[qi];
		let found = false;

		while (targetIdx < targetLower.length) {
			if (targetLower[targetIdx] === qChar) {
				indices.push(targetIdx);
				score += SCORE_BASE_CHAR;

				if (targetIdx === prevMatchIdx + 1) {
					score += SCORE_CONSECUTIVE_BONUS;
				}

				if (targetIdx === 0 || isWordBoundary(target, targetIdx)) {
					score += SCORE_WORD_BOUNDARY_BONUS;
				}

				prevMatchIdx = targetIdx;
				targetIdx++;
				found = true;
				break;
			}
			targetIdx++;
		}

		if (!found) return null;
	}

	return { score, indices };
}

function isWordBoundary(str: string, index: number): boolean {
	if (index === 0) return true;
	const prev = str[index - 1];
	const curr = str[index];
	if (prev === ' ' || prev === '-' || prev === '_' || prev === '/') return true;
	if (prev === prev.toLowerCase() && curr === curr.toUpperCase() && curr !== curr.toLowerCase()) {
		return true;
	}
	return false;
}

export function fuzzyFilter<T>(
	items: readonly T[],
	query: string,
	getText: (item: T) => string,
	getKeywords?: (item: T) => readonly string[]
): T[] {
	if (query.length === 0) return items.slice();

	const scored: Array<{ item: T; score: number }> = [];

	for (const item of items) {
		const textMatch = fuzzyMatch(query, getText(item));
		let bestScore = textMatch?.score ?? -1;

		if (getKeywords) {
			for (const kw of getKeywords(item)) {
				const kwMatch = fuzzyMatch(query, kw);
				if (kwMatch && kwMatch.score > bestScore) {
					bestScore = kwMatch.score;
				}
			}
		}

		if (bestScore > 0) {
			scored.push({ item, score: bestScore });
		}
	}

	scored.sort((a, b) => b.score - a.score);
	return scored.map((s) => s.item);
}
