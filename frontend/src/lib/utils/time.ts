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

const SECOND = 1000;
const MINUTE = 60 * SECOND;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

const rtf = new Intl.RelativeTimeFormat('en', { numeric: 'auto' });

export function formatRelativeTime(date: Date | string, now?: Date): string {
	const target = typeof date === 'string' ? new Date(date) : date;
	const reference = now ?? new Date();
	const diff = reference.getTime() - target.getTime();

	if (diff < 0) return rtf.format(0, 'second');

	if (diff < MINUTE) return rtf.format(0, 'second');
	if (diff < HOUR) return rtf.format(-Math.floor(diff / MINUTE), 'minute');
	if (diff < DAY) return rtf.format(-Math.floor(diff / HOUR), 'hour');
	if (diff < 7 * DAY) return rtf.format(-Math.floor(diff / DAY), 'day');

	return target.toLocaleDateString('en', { month: 'short', day: 'numeric', year: 'numeric' });
}

export function formatAbsoluteTime(date: Date | string): string {
	const target = typeof date === 'string' ? new Date(date) : date;
	return target.toLocaleString(undefined, {
		year: 'numeric',
		month: '2-digit',
		day: '2-digit',
		hour: '2-digit',
		minute: '2-digit'
	});
}

export type TimestampFormat = 'relative' | 'absolute';

export function formatTimestamp(date: Date | string, format: TimestampFormat, now?: Date): string {
	return format === 'absolute' ? formatAbsoluteTime(date) : formatRelativeTime(date, now);
}
