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

import type { ThreadSummary } from './types.ts';

export type DateGroupLabel = 'Today' | 'Yesterday' | 'Previous 7 days' | 'This month' | 'Older';

export interface DateGroup {
	label: DateGroupLabel;
	threads: ThreadSummary[];
}

const GROUP_ORDER: DateGroupLabel[] = [
	'Today',
	'Yesterday',
	'Previous 7 days',
	'This month',
	'Older'
];

function startOfDay(date: Date): Date {
	const d = new Date(date);
	d.setHours(0, 0, 0, 0);
	return d;
}

function classifyDate(updatedAt: string, now: Date): DateGroupLabel {
	const date = new Date(updatedAt);
	const today = startOfDay(now);
	const yesterday = new Date(today);
	yesterday.setDate(yesterday.getDate() - 1);
	const weekAgo = new Date(today);
	weekAgo.setDate(weekAgo.getDate() - 7);
	const monthStart = new Date(now.getFullYear(), now.getMonth(), 1);

	if (date >= today) return 'Today';
	if (date >= yesterday) return 'Yesterday';
	if (date >= weekAgo) return 'Previous 7 days';
	if (date >= monthStart) return 'This month';
	return 'Older';
}

export function groupByDate(threads: ThreadSummary[], now?: Date): DateGroup[] {
	const reference = now ?? new Date();
	const buckets = new Map<DateGroupLabel, ThreadSummary[]>();

	for (const thread of threads) {
		const label = classifyDate(thread.updatedAt, reference);
		const bucket = buckets.get(label);
		if (bucket) {
			bucket.push(thread);
		} else {
			buckets.set(label, [thread]);
		}
	}

	return GROUP_ORDER.filter((label) => buckets.has(label)).map((label) => ({
		label,
		threads: buckets.get(label)!
	}));
}

export function formatRelativeShort(updatedAt: string, now?: Date): string {
	const reference = now ?? new Date();
	const date = new Date(updatedAt);
	const diffMs = reference.getTime() - date.getTime();

	if (diffMs < 0) return 'now';
	if (diffMs < 60_000) return 'now';
	if (diffMs < 3_600_000) return `${Math.floor(diffMs / 60_000)}m`;
	if (diffMs < 86_400_000) return `${Math.floor(diffMs / 3_600_000)}h`;
	if (diffMs < 604_800_000) return `${Math.floor(diffMs / 86_400_000)}d`;

	return date.toLocaleDateString('en', { month: 'short', day: 'numeric' });
}
