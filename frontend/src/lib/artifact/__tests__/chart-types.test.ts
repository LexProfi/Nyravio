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
