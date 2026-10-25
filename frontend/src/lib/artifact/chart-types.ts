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

export type ChartKind =
	'bar' | 'line' | 'area' | 'pie' | 'doughnut' | 'scatter' | 'radar' | 'bubble' | 'polarArea';

export type AxisScaleType = 'linear' | 'logarithmic' | 'category' | 'time';

export interface ChartAxisConfig {
	label?: string;
	scaleType?: AxisScaleType;
	min?: number;
	max?: number;
}

export interface ChartSeries {
	name: string;
	values: (number | string | null)[];
	color?: string;
}

export interface ChartPayload {
	kind: ChartKind;
	series: ChartSeries[];
	title?: string;
	subtitle?: string;
	labels?: string[];
	xAxis?: ChartAxisConfig;
	yAxis?: ChartAxisConfig;
}

export interface ChartParseResult {
	payload: ChartPayload | null;
	error: string | null;
	downsampled: boolean;
	originalCount: number;
}

const SUPPORTED_KINDS: ReadonlySet<string> = new Set<ChartKind>([
	'bar',
	'line',
	'area',
	'pie',
	'doughnut',
	'scatter',
	'radar',
	'bubble',
	'polarArea'
]);

const MAX_DATA_POINTS = 10_000;

export function parseChartContent(content: string): ChartParseResult {
	try {
		const raw = JSON.parse(content);
		if (typeof raw !== 'object' || raw === null || Array.isArray(raw)) {
			return {
				payload: null,
				error: 'Chart data must be a JSON object',
				downsampled: false,
				originalCount: 0
			};
		}

		const kind = raw.kind ?? raw.type ?? raw.chartType;
		if (!kind || typeof kind !== 'string') {
			return {
				payload: null,
				error: 'Missing or invalid "kind" field',
				downsampled: false,
				originalCount: 0
			};
		}

		const normalizedKind = normalizeKind(kind);
		if (!normalizedKind) {
			return {
				payload: null,
				error: `Unsupported chart type: "${kind}"`,
				downsampled: false,
				originalCount: 0
			};
		}

		const rawSeries = raw.series ?? raw.datasets ?? raw.data;
		if (!Array.isArray(rawSeries) || rawSeries.length === 0) {
			return {
				payload: null,
				error: 'Missing or empty "series" array',
				downsampled: false,
				originalCount: 0
			};
		}

		const series: ChartSeries[] = [];
		let totalPoints = 0;
		for (const s of rawSeries) {
			if (typeof s !== 'object' || s === null) continue;
			const name = String(s.name ?? s.label ?? `Series ${series.length + 1}`);
			const values = Array.isArray(s.values ?? s.data) ? (s.values ?? s.data) : [];
			const color = typeof s.color === 'string' ? s.color : undefined;
			totalPoints += values.length;
			series.push({ name, values, color });
		}

		if (series.length === 0) {
			return {
				payload: null,
				error: 'No valid series found in data',
				downsampled: false,
				originalCount: 0
			};
		}

		let downsampled = false;
		const originalCount = totalPoints;
		if (totalPoints > MAX_DATA_POINTS) {
			const ratio = MAX_DATA_POINTS / totalPoints;
			for (const s of series) {
				s.values = downsampleLTTB(
					s.values.map((v) => (typeof v === 'number' ? v : null)),
					Math.max(2, Math.floor(s.values.length * ratio))
				);
			}
			downsampled = true;
		}

		const labels = Array.isArray(raw.labels ?? raw.categories)
			? (raw.labels ?? raw.categories)
			: undefined;

		const payload: ChartPayload = {
			kind: normalizedKind,
			series,
			title: typeof raw.title === 'string' ? raw.title : undefined,
			subtitle: typeof raw.subtitle === 'string' ? raw.subtitle : undefined,
			labels: labels?.map(String),
			xAxis: parseAxisConfig(raw.xAxis ?? raw.x_axis),
			yAxis: parseAxisConfig(raw.yAxis ?? raw.y_axis)
		};

		return { payload, error: null, downsampled, originalCount };
	} catch {
		return {
			payload: null,
			error: 'Invalid JSON: could not parse chart data',
			downsampled: false,
			originalCount: 0
		};
	}
}

function normalizeKind(kind: string): ChartKind | null {
	const lower = kind.toLowerCase().replace(/[\s_-]/g, '');
	const aliases: Record<string, ChartKind> = {
		bar: 'bar',
		barchart: 'bar',
		line: 'line',
		linechart: 'line',
		area: 'area',
		areachart: 'area',
		pie: 'pie',
		piechart: 'pie',
		donut: 'doughnut',
		doughnut: 'doughnut',
		doughnutchart: 'doughnut',
		scatter: 'scatter',
		scatterchart: 'scatter',
		scatterplot: 'scatter',
		radar: 'radar',
		radarchart: 'radar',
		bubble: 'bubble',
		bubblechart: 'bubble',
		polararea: 'polarArea',
		polarchart: 'polarArea'
	};
	if (aliases[lower]) return aliases[lower];
	if (SUPPORTED_KINDS.has(lower)) return lower as ChartKind;
	return null;
}

function parseAxisConfig(raw: unknown): ChartAxisConfig | undefined {
	if (typeof raw !== 'object' || raw === null) return undefined;
	const obj = raw as Record<string, unknown>;
	return {
		label: typeof obj.label === 'string' ? obj.label : undefined,
		scaleType: isScaleType(obj.scaleType ?? obj.scale_type ?? obj.type)
			? ((obj.scaleType ?? obj.scale_type ?? obj.type) as AxisScaleType)
			: undefined,
		min: typeof obj.min === 'number' ? obj.min : undefined,
		max: typeof obj.max === 'number' ? obj.max : undefined
	};
}

function isScaleType(v: unknown): v is AxisScaleType {
	return v === 'linear' || v === 'logarithmic' || v === 'category' || v === 'time';
}

/**
 * Largest-Triangle-Three-Buckets (LTTB) downsampling.
 * Reduces a numeric series to `target` points while preserving visual shape.
 */
export function downsampleLTTB(data: (number | null)[], target: number): (number | null)[] {
	if (data.length <= target) return data;
	if (target < 2) return [data[0], data[data.length - 1]];

	const result: (number | null)[] = [data[0]];
	const bucketSize = (data.length - 2) / (target - 2);

	let prevIndex = 0;
	for (let i = 0; i < target - 2; i++) {
		const bucketStart = Math.floor((i + 1) * bucketSize) + 1;
		const bucketEnd = Math.min(Math.floor((i + 2) * bucketSize) + 1, data.length - 1);

		const nextBucketStart = Math.floor((i + 2) * bucketSize) + 1;
		const nextBucketEnd = Math.min(Math.floor((i + 3) * bucketSize) + 1, data.length);
		let avgNext = 0;
		let countNext = 0;
		for (let j = nextBucketStart; j < nextBucketEnd; j++) {
			if (data[j] !== null) {
				avgNext += data[j]!;
				countNext++;
			}
		}
		avgNext = countNext > 0 ? avgNext / countNext : 0;

		let maxArea = -1;
		let bestIndex = bucketStart;
		const prevVal = data[prevIndex] ?? 0;

		for (let j = bucketStart; j < bucketEnd; j++) {
			const val = data[j] ?? 0;
			const area = Math.abs(
				(prevIndex - nextBucketStart) * (val - prevVal) - (prevIndex - j) * (avgNext - prevVal)
			);
			if (area > maxArea) {
				maxArea = area;
				bestIndex = j;
			}
		}

		result.push(data[bestIndex]);
		prevIndex = bestIndex;
	}

	result.push(data[data.length - 1]);
	return result;
}

export function chartDataToCsv(payload: ChartPayload): string {
	const rows: string[] = [];
	const headers = ['Label', ...payload.series.map((s) => s.name)];
	rows.push(headers.map(escapeCsvField).join(','));

	const maxLen = Math.max(...payload.series.map((s) => s.values.length));
	for (let i = 0; i < maxLen; i++) {
		const label = payload.labels?.[i] ?? String(i + 1);
		const values = payload.series.map((s) => String(s.values[i] ?? ''));
		rows.push([label, ...values].map(escapeCsvField).join(','));
	}

	return rows.join('\n');
}

export function chartDataToJson(payload: ChartPayload): string {
	const maxLen = Math.max(...payload.series.map((s) => s.values.length));
	const records: Record<string, unknown>[] = [];
	for (let i = 0; i < maxLen; i++) {
		const row: Record<string, unknown> = {
			label: payload.labels?.[i] ?? i + 1
		};
		for (const s of payload.series) {
			row[s.name] = s.values[i] ?? null;
		}
		records.push(row);
	}
	return JSON.stringify(records, null, 2);
}

function escapeCsvField(field: string): string {
	if (field.includes(',') || field.includes('"') || field.includes('\n')) {
		return `"${field.replace(/"/g, '""')}"`;
	}
	return field;
}
