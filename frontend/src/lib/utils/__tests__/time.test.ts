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
import { formatRelativeTime, formatAbsoluteTime, formatTimestamp } from '../time';

const NOW = new Date('2026-06-15T12:00:00Z');

function ago(ms: number): Date {
	return new Date(NOW.getTime() - ms);
}

const SECOND = 1000;
const MINUTE = 60 * SECOND;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

describe('formatRelativeTime', () => {
	it('returns "just now" for timestamps less than a minute ago', () => {
		const result = formatRelativeTime(ago(30 * SECOND), NOW);
		expect(result.toLowerCase()).toContain('now');
	});

	it('returns "just now" for zero diff', () => {
		const result = formatRelativeTime(NOW, NOW);
		expect(result.toLowerCase()).toContain('now');
	});

	it('returns minutes ago for timestamps between 1 and 59 minutes', () => {
		const result = formatRelativeTime(ago(5 * MINUTE), NOW);
		expect(result).toContain('5');
		expect(result.toLowerCase()).toContain('minute');
	});

	it('returns singular minute for 1 minute ago', () => {
		const result = formatRelativeTime(ago(MINUTE), NOW);
		expect(result).toContain('1');
		expect(result.toLowerCase()).toContain('minute');
	});

	it('returns hours ago for timestamps between 1 and 23 hours', () => {
		const result = formatRelativeTime(ago(3 * HOUR), NOW);
		expect(result).toContain('3');
		expect(result.toLowerCase()).toContain('hour');
	});

	it('returns days ago for timestamps between 1 and 6 days', () => {
		const result = formatRelativeTime(ago(2 * DAY), NOW);
		expect(result).toContain('2');
		expect(result.toLowerCase()).toContain('day');
	});

	it('returns "yesterday" for 1 day ago', () => {
		const result = formatRelativeTime(ago(DAY), NOW);
		expect(result.toLowerCase()).toContain('yesterday');
	});

	it('returns locale date for timestamps older than 7 days', () => {
		const oldDate = ago(14 * DAY);
		const result = formatRelativeTime(oldDate, NOW);
		expect(result).toContain('Jun');
		expect(result).toContain('1');
		expect(result).toContain('2026');
	});

	it('returns "just now" for future timestamps', () => {
		const future = new Date(NOW.getTime() + 5 * MINUTE);
		const result = formatRelativeTime(future, NOW);
		expect(result.toLowerCase()).toContain('now');
	});

	it('accepts string dates', () => {
		const result = formatRelativeTime('2026-06-15T11:55:00Z', NOW);
		expect(result).toContain('5');
		expect(result.toLowerCase()).toContain('minute');
	});

	it('uses current time when now is not provided', () => {
		const recent = new Date(Date.now() - 10 * SECOND);
		const result = formatRelativeTime(recent);
		expect(result.toLowerCase()).toContain('now');
	});
});

describe('formatAbsoluteTime', () => {
	it('returns a locale string containing year, date, and time', () => {
		const result = formatAbsoluteTime(new Date('2026-06-15T09:30:00Z'));
		expect(result).toContain('2026');
		expect(result).toMatch(/\d{2}/);
		expect(result.length).toBeGreaterThan(10);
	});

	it('accepts string dates and includes year', () => {
		const result = formatAbsoluteTime('2026-06-15T09:30:00Z');
		expect(result).toContain('2026');
	});

	it('accepts Date objects and includes year', () => {
		const date = new Date('2026-01-01T00:00:00Z');
		const result = formatAbsoluteTime(date);
		expect(result).toContain('2026');
	});

	it('produces same output for equivalent string and Date inputs', () => {
		const iso = '2026-06-15T12:00:00Z';
		const fromString = formatAbsoluteTime(iso);
		const fromDate = formatAbsoluteTime(new Date(iso));
		expect(fromString).toBe(fromDate);
	});
});

describe('formatTimestamp', () => {
	it('dispatches to formatRelativeTime for "relative" format', () => {
		const result = formatTimestamp(ago(5 * MINUTE), 'relative', NOW);
		expect(result).toContain('5');
		expect(result.toLowerCase()).toContain('minute');
	});

	it('dispatches to formatAbsoluteTime for "absolute" format', () => {
		const date = new Date('2026-06-15T09:30:00Z');
		const result = formatTimestamp(date, 'absolute');
		expect(result).toContain('2026');
		expect(result).toBe(formatAbsoluteTime(date));
	});

	it('passes now parameter through to relative formatter', () => {
		const result = formatTimestamp(ago(3 * HOUR), 'relative', NOW);
		expect(result).toContain('3');
		expect(result.toLowerCase()).toContain('hour');
	});

	it('handles string input for relative format', () => {
		const result = formatTimestamp('2026-06-15T11:55:00Z', 'relative', NOW);
		expect(result).toContain('5');
		expect(result.toLowerCase()).toContain('minute');
	});

	it('handles string input for absolute format', () => {
		const result = formatTimestamp('2026-06-15T09:30:00Z', 'absolute');
		expect(result).toContain('2026');
	});
});
