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

import { updateChartTheme } from '../chart-service.ts';
import { describe, it, expect } from 'vitest';
import {
	parseChartContent,
	chartDataToCsv,
	chartDataToJson,
	downsampleLTTB
} from '../chart-types.ts';

const VALID_PAYLOAD = JSON.stringify({
	kind: 'bar',
	title: 'Revenue',
	series: [
		{ name: 'Q1', values: [10, 20, 30] },
		{ name: 'Q2', values: [15, 25, 35] }
	],
	labels: ['Jan', 'Feb', 'Mar']
});

describe('parseChartContent', () => {
	it('parses valid bar chart payload', () => {
		const result = parseChartContent(VALID_PAYLOAD);
		expect(result.error).toBeNull();
		expect(result.payload).not.toBeNull();
		expect(result.payload!.kind).toBe('bar');
		expect(result.payload!.title).toBe('Revenue');
		expect(result.payload!.series).toHaveLength(2);
		expect(result.payload!.labels).toEqual(['Jan', 'Feb', 'Mar']);
	});

	it('normalizes chart type aliases', () => {
		const cases = [
			['line_chart', 'line'],
			['pieChart', 'pie'],
			['donut', 'doughnut'],
			['scatter_plot', 'scatter'],
			['area chart', 'area'],
			['polarArea', 'polarArea']
		];
		for (const [input, expected] of cases) {
			const json = JSON.stringify({ kind: input, series: [{ name: 'A', values: [1] }] });
			const result = parseChartContent(json);
			expect(result.payload?.kind).toBe(expected);
		}
	});

	it('accepts "datasets" alias for series', () => {
		const json = JSON.stringify({
			kind: 'line',
			datasets: [{ label: 'Sales', data: [5, 10, 15] }]
		});
		const result = parseChartContent(json);
		expect(result.payload).not.toBeNull();
		expect(result.payload!.series[0].name).toBe('Sales');
		expect(result.payload!.series[0].values).toEqual([5, 10, 15]);
	});

	it('accepts "type" alias for kind', () => {
		const json = JSON.stringify({
			type: 'radar',
			series: [{ name: 'A', values: [1, 2, 3] }]
		});
		const result = parseChartContent(json);
		expect(result.payload?.kind).toBe('radar');
	});

	it('returns error for invalid JSON', () => {
		const result = parseChartContent('not json {{{');
		expect(result.payload).toBeNull();
		expect(result.error).toContain('Invalid JSON');
	});

	it('returns error for missing kind', () => {
		const result = parseChartContent(JSON.stringify({ series: [{ name: 'A', values: [1] }] }));
		expect(result.payload).toBeNull();
		expect(result.error).toContain('kind');
	});

	it('returns error for unsupported chart type', () => {
		const result = parseChartContent(
			JSON.stringify({ kind: 'treemap3d', series: [{ name: 'A', values: [1] }] })
		);
		expect(result.payload).toBeNull();
		expect(result.error).toContain('Unsupported');
	});

	it('returns error for missing series', () => {
		const result = parseChartContent(JSON.stringify({ kind: 'bar' }));
		expect(result.payload).toBeNull();
		expect(result.error).toContain('series');
	});

	it('returns error for empty series array', () => {
		const result = parseChartContent(JSON.stringify({ kind: 'bar', series: [] }));
		expect(result.payload).toBeNull();
		expect(result.error).toContain('empty');
	});

	it('returns error for non-object root', () => {
		const result = parseChartContent('[1,2,3]');
		expect(result.payload).toBeNull();
		expect(result.error).toContain('JSON object');
	});

	it('parses axis config', () => {
		const json = JSON.stringify({
			kind: 'line',
			series: [{ name: 'A', values: [1, 2] }],
			xAxis: { label: 'Time', scaleType: 'time' },
			yAxis: { label: 'Value', min: 0, max: 100 }
		});
		const result = parseChartContent(json);
		expect(result.payload!.xAxis?.label).toBe('Time');
		expect(result.payload!.xAxis?.scaleType).toBe('time');
		expect(result.payload!.yAxis?.min).toBe(0);
		expect(result.payload!.yAxis?.max).toBe(100);
	});

	it('accepts snake_case axis aliases', () => {
		const json = JSON.stringify({
			kind: 'bar',
			series: [{ name: 'A', values: [1] }],
			x_axis: { label: 'X', scale_type: 'logarithmic' }
		});
		const result = parseChartContent(json);
		expect(result.payload!.xAxis?.label).toBe('X');
		expect(result.payload!.xAxis?.scaleType).toBe('logarithmic');
	});

	it('generates default series names', () => {
		const json = JSON.stringify({
			kind: 'pie',
			series: [{ values: [10, 20] }, { values: [30, 40] }]
		});
		const result = parseChartContent(json);
		expect(result.payload!.series[0].name).toBe('Series 1');
		expect(result.payload!.series[1].name).toBe('Series 2');
	});

	it('preserves custom colors', () => {
		const json = JSON.stringify({
			kind: 'bar',
			series: [{ name: 'A', values: [1], color: '#ff0000' }]
		});
		const result = parseChartContent(json);
		expect(result.payload!.series[0].color).toBe('#ff0000');
	});
});

describe('downsampleLTTB', () => {
	it('returns original data when below target', () => {
		const data = [1, 2, 3, 4, 5];
		expect(downsampleLTTB(data, 10)).toEqual(data);
	});

	it('downsamples to target length', () => {
		const data = Array.from({ length: 100 }, (_, i) => Math.sin(i / 10));
		const result = downsampleLTTB(data, 20);
		expect(result).toHaveLength(20);
		expect(result[0]).toBe(data[0]);
		expect(result[result.length - 1]).toBe(data[data.length - 1]);
	});

	it('handles null values', () => {
		const data: (number | null)[] = [1, null, 3, null, 5, 6, 7, 8, 9, 10];
		const result = downsampleLTTB(data, 5);
		expect(result).toHaveLength(5);
	});

	it('handles target of 2', () => {
		const data = [10, 20, 30, 40, 50];
		const result = downsampleLTTB(data, 2);
		expect(result).toEqual([10, 50]);
	});
});

describe('chartDataToCsv', () => {
	it('generates CSV with headers and data rows', () => {
		const result = parseChartContent(VALID_PAYLOAD);
		const csv = chartDataToCsv(result.payload!);
		const lines = csv.split('\n');
		expect(lines[0]).toBe('Label,Q1,Q2');
		expect(lines[1]).toBe('Jan,10,15');
		expect(lines[2]).toBe('Feb,20,25');
		expect(lines[3]).toBe('Mar,30,35');
	});

	it('escapes fields with commas', () => {
		const payload = {
			kind: 'bar' as const,
			series: [{ name: 'Revenue, USD', values: [100] }],
			labels: ['Jan, 2024']
		};
		const csv = chartDataToCsv(payload);
		expect(csv).toContain('"Revenue, USD"');
		expect(csv).toContain('"Jan, 2024"');
	});

	it('uses numeric labels when no labels provided', () => {
		const payload = {
			kind: 'line' as const,
			series: [{ name: 'A', values: [10, 20] }]
		};
		const csv = chartDataToCsv(payload);
		const lines = csv.split('\n');
		expect(lines[1]).toBe('1,10');
		expect(lines[2]).toBe('2,20');
	});
});

describe('chartDataToJson', () => {
	it('generates array of objects', () => {
		const result = parseChartContent(VALID_PAYLOAD);
		const json = chartDataToJson(result.payload!);
		const parsed = JSON.parse(json);
		expect(parsed).toHaveLength(3);
		expect(parsed[0]).toEqual({ label: 'Jan', Q1: 10, Q2: 15 });
	});

	it('handles null values', () => {
		const payload = {
			kind: 'bar' as const,
			series: [{ name: 'A', values: [1, null, 3] }],
			labels: ['X', 'Y', 'Z']
		};
		const json = chartDataToJson(payload);
		const parsed = JSON.parse(json);
		expect(parsed[1].A).toBeNull();
	});
});

describe('source integrity', () => {
	it('uses the first interior bucket and the centroid of the following bucket', () => {
		expect(downsampleLTTB([0, 100, 0, 0, 0, 5], 3)).toEqual([0, 100, 5]);
		expect(downsampleLTTB([], 0)).toEqual([]);
		expect(downsampleLTTB([8], 1)).toEqual([8]);
		expect(downsampleLTTB([1, 2, 3], 1)).toEqual([1, 3]);
		for (let n = 3; n < 50; n++)
			for (let target = 2; target < n; target++) {
				const selected = downsampleLTTB(
					Array.from({ length: n }, (_, i) => i),
					target
				);
				expect(new Set(selected).size).toBe(target);
				expect(selected.at(-1)).toBe(n - 1);
			}
	});
	it('uses one row index for all series, labels and gaps and exports every row', () => {
		const values = Array.from({ length: 12000 }, (_, i) => i);
		const other: (number | null)[] = values.map(() => 0);
		other[8244] = 99;
		other[97] = null;
		const { payload, view, downsampled } = parseChartContent(
			JSON.stringify({
				kind: 'line',
				labels: values.map((i) => 'T' + i),
				series: [
					{ name: 'A', values },
					{ name: 'B', values: other }
				]
			})
		);
		expect(downsampled).toBe(true);
		expect(view!.indices).toEqual(expect.arrayContaining([96, 97, 98, 8244, 11999]));
		expect(view!.indices!.length).toBeLessThanOrEqual(5000);
		expect(view!.series[0].values).toEqual(view!.indices);
		expect(view!.labels).toEqual(view!.indices!.map((i) => 'T' + i));
		expect(view!.series[1].values).toEqual(view!.indices!.map((i) => other[i]));
		expect(chartDataToCsv(payload!).split('\n').at(-1)).toBe('T11999,11999,0');
		const rows = JSON.parse(chartDataToJson(payload!));
		expect(rows).toHaveLength(12000);
		expect(rows[97]).toEqual({ label: 'T97', A: 97, B: null });
	});
	it('preserves row alignment on irregular numeric axes and uneven lengths', () => {
		const labels = Array.from({ length: 12000 }, (_, i) => i * i);
		const result = parseChartContent(
			JSON.stringify({
				kind: 'area',
				xAxis: { scaleType: 'linear' },
				labels,
				series: [{ values: labels }, { values: [0, 1] }]
			})
		);
		expect(result.view!.labels).toEqual(result.view!.indices!.map((i) => String(i * i)));
		expect(result.view!.series[1].values.slice(0, 3)).toEqual([0, 1, null]);
	});
	it('shares the original payload when no sampling is necessary and refuses lossy categories', () => {
		const small = parseChartContent(VALID_PAYLOAD);
		expect(small.view).toBe(small.payload);
		for (const kind of ['bar', 'radar', 'pie', 'scatter']) {
			const large = parseChartContent(
				JSON.stringify({ kind, series: [{ values: Array(10001).fill(0) }] })
			);
			expect(large.view).toBeUndefined();
			expect(large.downsampled).toBe(false);
			expect(large.payload?.series[0].values).toHaveLength(10001);
		}
	});
	it('rejects ambiguous labels, metadata collisions and non-scalar values', () => {
		for (const data of [
			{ kind: 'constructor' },
			{ labels: ['one', 'two'] },
			{ series: [{ name: 'label', values: [1] }] },
			{ series: [{ values: [{}] }] }
		]) {
			expect(
				parseChartContent(JSON.stringify({ kind: 'bar', series: [{ values: [1] }], ...data }))
					.payload
			).toBeNull();
		}
	});
});

it('keeps the original tooltip and nonuniform position when rebuilding sampled series', async () => {
	const labels = Array.from({ length: 12000 }, (_, i) => 'T' + i);
	const { view } = parseChartContent(
		JSON.stringify({
			kind: 'line',
			labels,
			series: [{ name: 'Y', values: labels.map((_, i) => i) }]
		})
	);
	const chart = { update() {} } as Parameters<typeof updateChartTheme>[0];
	await updateChartTheme(chart, view!, true);
	const title = chart.options.plugins?.tooltip?.callbacks?.title as unknown as (
		items: { dataIndex: number }[]
	) => string;
	expect(title([{ dataIndex: 9999 }])).toBe('T11999');
	expect(chart.data.datasets[0].data).toHaveProperty('9999', { x: 12000, y: 11999 });
});
