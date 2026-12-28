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

export interface ChartView extends ChartPayload {
	indices?: number[];
	sourceLabels?: string[];
}

export interface ChartParseResult {
	view?: ChartView;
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
		if (content.length > 2_000_000) return invalid('Chart source exceeds the size limit');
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

		if (rawSeries.length > 64) return invalid('Too many series');
		const series: ChartSeries[] = [];
		const names = new Set(['label']);
		let originalCount = 0;
		let width = 0;
		for (const item of rawSeries) {
			if (!item || typeof item !== 'object') return invalid('Invalid series');
			const name = item.name ?? item.label ?? `Series ${series.length + 1}`;
			const values = item.values ?? item.data;
			if (typeof name !== 'string' || name.length > 256 || names.has(name))
				return invalid('Use distinct series names other than "label"');
			names.add(name);
			if (!Array.isArray(values) || !values.length || !values.every(isValue))
				return invalid('Expected numeric values or null gaps');
			originalCount += values.length;
			width = Math.max(width, values.length);
			series.push({
				name,
				values,
				color: typeof item.color === 'string' && item.color.length <= 64 ? item.color : undefined
			});
		}
		if (width * series.length > 500_000) return invalid('Too many data cells');
		const labels = raw.labels ?? raw.categories;
		if (labels !== undefined) {
			if (!Array.isArray(labels) || labels.length !== width)
				return invalid('Provide one label per row');
			for (let i = 0; i < width; i++) {
				if (typeof labels[i] === 'number' && Number.isFinite(labels[i]))
					labels[i] = String(labels[i]);
				if (typeof labels[i] !== 'string' || labels[i].length > 512)
					return invalid('Invalid label');
			}
		}
		if ([raw.title, raw.subtitle].some((value) => typeof value === 'string' && value.length > 512))
			return invalid('Chart title too long');
		const payload: ChartPayload = {
			kind: normalizedKind,
			series,
			title: typeof raw.title === 'string' ? raw.title : undefined,
			subtitle: typeof raw.subtitle === 'string' ? raw.subtitle : undefined,
			labels,
			xAxis: parseAxisConfig(raw.xAxis ?? raw.x_axis),
			yAxis: parseAxisConfig(raw.yAxis ?? raw.y_axis)
		};

		const view = chartView(payload, width);
		return {
			payload,
			view,
			error: view
				? null
				: 'Cannot safely preview these axes or this many categories or gaps. Export the original data instead.',
			downsampled: !!view?.indices,
			originalCount
		};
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
	if (Object.hasOwn(aliases, lower)) return aliases[lower];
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

function invalid(error: string): ChartParseResult {
	return { payload: null, error, downsampled: false, originalCount: 0 };
}

function isValue(v: unknown) {
	return (
		v === null ||
		(typeof v === 'number' && Number.isFinite(v)) ||
		(typeof v === 'string' && v.trim() !== '' && Number.isFinite(Number(v)))
	);
}

export function chartX(payload: ChartPayload, i: number) {
	const label = payload.labels?.[i];
	if (payload.xAxis?.scaleType === 'time')
		return label === undefined
			? NaN
			: Number.isFinite(Number(label))
				? Number(label)
				: Date.parse(label);
	if (payload.xAxis?.scaleType === 'linear' || payload.xAxis?.scaleType === 'logarithmic')
		return label === undefined ? i + 1 : label.trim() ? Number(label) : NaN;
	return i + 1;
}

type Values = ChartSeries['values'];

// Candidate and look-ahead buckets are disjoint half-open ranges. All series vote
// for one row using triangle area relative to their own amplitude.
function sampleIndices(
	series: Values[],
	length: number,
	target: number,
	x: (i: number) => number
): number[] {
	if (length <= target) return Array.from({ length }, (_, i) => i);
	if (target <= 2) return [0, length - 1];
	const scale = series.map((values) => {
		let min = Infinity,
			max = -Infinity;
		for (const v of values)
			if (v != null) {
				min = Math.min(min, +v);
				max = Math.max(max, +v);
			}
		return max - min || 1;
	});
	const result = [0];
	const boundary = (bucket: number) => 1 + Math.floor((bucket * (length - 2)) / (target - 2));
	const meanX = new Float64Array(series.length),
		meanY = new Float64Array(series.length);
	for (let b = 0; b < target - 2; b++) {
		const start = boundary(b),
			end = boundary(b + 1),
			next = Math.min(length, boundary(b + 2));
		const prev = result[b],
			px = x(prev);
		for (let k = 0; k < series.length; k++) {
			let count = 0,
				sx = 0,
				sy = 0;
			for (let j = end; j < next; j++) {
				const v = series[k][j];
				if (v != null) {
					sx += x(j);
					sy += +v;
					count++;
				}
			}
			meanX[k] = count ? sx / count : NaN;
			meanY[k] = count ? sy / count : NaN;
		}
		let best = start,
			max = -1;
		for (let j = start; j < end; j++) {
			let score = 0;
			const dx = x(j) - px;
			for (let k = 0; k < series.length; k++) {
				const y = series[k][j],
					py = series[k][prev];
				if (y == null || py == null || !Number.isFinite(meanY[k])) continue;
				score = Math.max(
					score,
					Math.abs(dx * (meanY[k] - +py) - (meanX[k] - px) * (+y - +py)) / scale[k]
				);
			}
			if (score > max) {
				max = score;
				best = j;
			}
		}
		result.push(best);
	}
	result.push(length - 1);
	return result;
}

function chartView(payload: ChartPayload, width: number): ChartView | undefined {
	const { kind, series, labels, xAxis } = payload;
	const scale = xAxis?.scaleType;
	const line = kind === 'line' || kind === 'area';
	if (scale && scale !== 'category') {
		let last = -Infinity;
		for (let i = 0; i < width; i++) {
			const x = chartX(payload, i);
			if (
				!Number.isFinite(x) ||
				(scale === 'time' && !Number.isFinite(new Date(x).getTime())) ||
				(scale === 'logarithmic' && x <= 0) ||
				(line && x < last)
			)
				return;
			last = x;
		}
	}
	const limit = Math.floor(MAX_DATA_POINTS / series.length);
	if (width <= limit) return payload;
	// Never silently omit categories, observations in a scatter plot or gap boundaries.
	if (!line || scale === 'category') return;
	const required = new Set([0, width - 1]);
	for (const { values } of series) {
		for (let i = 1; i < width; i++) {
			if ((values[i] == null) !== (values[i - 1] == null)) {
				required.add(i - 1);
				required.add(i);
				if (required.size > limit) return;
			}
		}
	}
	const sampled = sampleIndices(
		series.map((s) => s.values),
		width,
		limit - required.size + 2,
		(i) => chartX(payload, i)
	);
	const indices =
		required.size === 2 ? sampled : [...new Set([...sampled, ...required])].sort((a, b) => a - b);
	return {
		...payload,
		indices,
		sourceLabels: labels,
		labels: indices.map((i) => labels?.[i] ?? String(i + 1)),
		series: series.map((s) => ({ ...s, values: indices.map((i) => s.values[i] ?? null) }))
	};
}

export function downsampleLTTB(data: (number | null)[], target: number): (number | null)[] {
	if (data.length <= 2 || data.length <= target) return data;
	return sampleIndices(
		[data],
		data.length,
		Number.isFinite(target) ? Math.floor(target) : 2,
		(i) => i
	).map((i) => data[i]);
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
	const records: string[] = [];
	for (let i = 0; i < maxLen; i++) {
		const row: Record<string, unknown> = Object.create(null);
		row.label = payload.labels?.[i] ?? i + 1;
		for (const s of payload.series) {
			row[s.name] = s.values[i] ?? null;
		}
		records.push(JSON.stringify(row));
	}
	return '[' + records.join(',\n') + ']';
}

function escapeCsvField(field: string): string {
	if (field.includes('\r') || field.includes(',') || field.includes('"') || field.includes('\n')) {
		return `"${field.replace(/"/g, '""')}"`;
	}
	return field;
}
