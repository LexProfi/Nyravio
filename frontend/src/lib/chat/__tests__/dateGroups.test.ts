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
import { groupByDate, formatRelativeShort } from '../dateGroups.ts';
import type { ThreadSummary } from '../types.ts';

function thread(id: string, updatedAt: string): ThreadSummary {
	return {
		id,
		projectId: null,
		title: `Thread ${id}`,
		createdAt: updatedAt,
		updatedAt,
		pinned: false,
		archived: false
	};
}

describe('groupByDate', () => {
	const now = new Date('2026-10-21T14:00:00Z');

	it('groups today threads', () => {
		const threads = [thread('1', '2026-10-21T10:00:00Z')];
		const groups = groupByDate(threads, now);
		expect(groups).toHaveLength(1);
		expect(groups[0].label).toBe('Today');
		expect(groups[0].threads).toHaveLength(1);
	});

	it('groups yesterday threads', () => {
		const threads = [thread('1', '2026-10-20T18:00:00Z')];
		const groups = groupByDate(threads, now);
		expect(groups).toHaveLength(1);
		expect(groups[0].label).toBe('Yesterday');
	});

	it('groups previous 7 days threads', () => {
		const threads = [thread('1', '2026-10-16T12:00:00Z')];
		const groups = groupByDate(threads, now);
		expect(groups).toHaveLength(1);
		expect(groups[0].label).toBe('Previous 7 days');
	});

	it('groups this month threads', () => {
		const threads = [thread('1', '2026-10-05T12:00:00Z')];
		const groups = groupByDate(threads, now);
		expect(groups).toHaveLength(1);
		expect(groups[0].label).toBe('This month');
	});

	it('groups older threads', () => {
		const threads = [thread('1', '2026-08-15T12:00:00Z')];
		const groups = groupByDate(threads, now);
		expect(groups).toHaveLength(1);
		expect(groups[0].label).toBe('Older');
	});

	it('creates multiple groups in correct order', () => {
		const threads = [
			thread('1', '2026-10-21T10:00:00Z'),
			thread('2', '2026-10-20T10:00:00Z'),
			thread('3', '2026-08-01T10:00:00Z')
		];
		const groups = groupByDate(threads, now);
		expect(groups.map((g) => g.label)).toEqual(['Today', 'Yesterday', 'Older']);
	});

	it('returns empty array for no threads', () => {
		expect(groupByDate([], now)).toEqual([]);
	});
});

describe('formatRelativeShort', () => {
	const now = new Date('2026-10-21T14:00:00Z');

	it('returns "now" for recent times', () => {
		expect(formatRelativeShort('2026-10-21T13:59:30Z', now)).toBe('now');
	});

	it('returns minutes for < 1 hour', () => {
		expect(formatRelativeShort('2026-10-21T13:30:00Z', now)).toBe('30m');
	});

	it('returns hours for < 1 day', () => {
		expect(formatRelativeShort('2026-10-21T08:00:00Z', now)).toBe('6h');
	});

	it('returns days for < 1 week', () => {
		expect(formatRelativeShort('2026-10-18T14:00:00Z', now)).toBe('3d');
	});

	it('returns date for older', () => {
		const result = formatRelativeShort('2026-08-15T14:00:00Z', now);
		expect(result).toContain('Aug');
		expect(result).toContain('15');
	});
});
