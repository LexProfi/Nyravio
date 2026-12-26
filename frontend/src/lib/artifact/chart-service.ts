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

import { chartX, type ChartView, type ChartKind } from './chart-types.ts';

type ChartJS = typeof import('chart.js');
type ChartInstance = InstanceType<ChartJS['Chart']>;
type ChartConfiguration = import('chart.js').ChartConfiguration;

let chartJsPromise: Promise<ChartJS> | null = null;

function getChartJs(): Promise<ChartJS> {
	if (!chartJsPromise) {
		chartJsPromise = import('chart.js')
			.then((mod) => {
				mod.Chart.register(
					mod.BarController,
					mod.LineController,
					mod.PieController,
					mod.DoughnutController,
					mod.RadarController,
					mod.ScatterController,
					mod.BubbleController,
					mod.PolarAreaController,
					mod.CategoryScale,
					mod.LinearScale,
					mod.LogarithmicScale,
					mod.TimeScale,
					mod.RadialLinearScale,
					mod.PointElement,
					mod.LineElement,
					mod.BarElement,
					mod.ArcElement,
					mod.Filler,
					mod.Legend,
					mod.Title,
					mod.SubTitle,
					mod.Tooltip
				);
				return mod;
			})
			.catch((err) => {
				chartJsPromise = null;
				throw err;
			});
	}
	return chartJsPromise;
}

const DEFAULT_COLORS = [
	'oklch(0.65 0.18 250)',
	'oklch(0.65 0.18 150)',
	'oklch(0.65 0.18 30)',
	'oklch(0.65 0.18 320)',
	'oklch(0.65 0.18 90)',
	'oklch(0.65 0.18 200)',
	'oklch(0.65 0.18 60)',
	'oklch(0.65 0.18 280)',
	'oklch(0.65 0.14 10)',
	'oklch(0.65 0.14 170)'
];

function getColor(index: number, custom?: string): string {
	return custom ?? DEFAULT_COLORS[index % DEFAULT_COLORS.length];
}

function withAlpha(color: string, alpha: number): string {
	if (color.startsWith('oklch(')) {
		return color.replace(')', ` / ${alpha})`);
	}
	if (color.startsWith('#')) {
		const hex = Math.round(alpha * 255)
			.toString(16)
			.padStart(2, '0');
		return color.length === 7 ? color + hex : color.slice(0, 7) + hex;
	}
	if (color.startsWith('rgb(')) {
		return color.replace('rgb(', 'rgba(').replace(')', `, ${alpha})`);
	}
	return color;
}

function mapChartJsType(kind: ChartKind): string {
	if (kind === 'area') return 'line';
	return kind;
}

function buildConfig(payload: ChartView, dark: boolean): ChartConfiguration {
	const type = mapChartJsType(payload.kind) as ChartConfiguration['type'];
	const gridColor = dark ? 'rgba(255,255,255,0.08)' : 'rgba(0,0,0,0.06)';
	const textColor = dark ? 'rgba(255,255,255,0.7)' : 'rgba(0,0,0,0.7)';

	const xScale = payload.xAxis?.scaleType;
	const time = xScale === 'time';
	const indexed = !!payload.indices && !xScale;
	const continuous = indexed || (xScale !== undefined && xScale !== 'category');
	const width = Math.max(...payload.series.map((s) => s.values.length));
	const labels = payload.labels ?? Array.from({ length: width }, (_, i) => String(i + 1));
	const timeFormat = time
		? new Intl.DateTimeFormat(undefined, {
				dateStyle: 'medium',
				timeStyle: 'short',
				timeZone: 'UTC'
			})
		: null;
	const datasets = payload.series.map((s, i) => {
		const color = getColor(i, s.color);
		const base: Record<string, unknown> = {
			label: s.name,
			data: continuous
				? s.values.map((value, j) => ({
						x: indexed ? payload.indices![j] + 1 : chartX(payload, j),
						y: value == null ? null : Number(value)
					}))
				: s.values,
			borderColor: color,
			backgroundColor:
				payload.kind === 'pie' || payload.kind === 'doughnut' || payload.kind === 'polarArea'
					? payload.series.length === 1
						? s.values.map((_, vi) => withAlpha(getColor(vi), 0.7))
						: withAlpha(color, 0.7)
					: payload.kind === 'area'
						? withAlpha(color, 0.3)
						: payload.kind === 'bar'
							? withAlpha(color, 0.7)
							: color,
			pointRadius:
				payload.kind === 'scatter' || payload.kind === 'bubble' ? 4 : width > 150 ? 0 : 3,
			pointHoverRadius: 6,
			borderWidth: payload.kind === 'bar' ? 1 : 2,
			tension: 0
		};
		if (payload.kind === 'area') {
			base.fill = true;
		}
		return base;
	});

	const isRadial =
		payload.kind === 'pie' ||
		payload.kind === 'doughnut' ||
		payload.kind === 'radar' ||
		payload.kind === 'polarArea';

	const scales: Record<string, unknown> = {};
	if (!isRadial) {
		scales.x = {
			type: time || indexed ? 'linear' : (xScale ?? 'category'),
			title: payload.xAxis?.label
				? { display: true, text: payload.xAxis.label, color: textColor }
				: { display: false },
			min: payload.xAxis?.min,
			max: payload.xAxis?.max,
			grid: { color: gridColor },
			ticks: {
				color: textColor,
				maxRotation: 35,
				...(indexed
					? {
							precision: 0,
							callback: (value: number) => payload.sourceLabels?.[value - 1] ?? value
						}
					: timeFormat
						? { callback: (value: number) => timeFormat.format(value) }
						: {})
			}
		};
		scales.y = {
			type: payload.yAxis?.scaleType ?? 'linear',
			title: payload.yAxis?.label
				? { display: true, text: payload.yAxis.label, color: textColor }
				: { display: false },
			min: payload.yAxis?.min,
			max: payload.yAxis?.max,
			grid: { color: gridColor },
			ticks: { color: textColor }
		};
	} else if (payload.kind === 'radar') {
		scales.r = {
			grid: { color: gridColor },
			ticks: { color: textColor, backdropColor: 'transparent' },
			pointLabels: { color: textColor }
		};
	}

	return {
		type,
		data: {
			labels,
			datasets: datasets as unknown as ChartConfiguration['data']['datasets']
		},
		options: {
			responsive: true,
			maintainAspectRatio: false,
			animation: false,
			plugins: {
				title: payload.title
					? {
							display: true,
							text: payload.title,
							color: textColor,
							font: { size: 14, weight: 'bold' as const }
						}
					: { display: false },
				subtitle: payload.subtitle
					? { display: true, text: payload.subtitle, color: textColor, font: { size: 12 } }
					: { display: false },
				legend: {
					display: payload.series.length > 1 || isRadial,
					labels: { color: textColor, usePointStyle: true, padding: 12 }
				},
				tooltip: {
					enabled: true,
					mode: 'nearest' as const,
					intersect: false,
					// A linear scale would otherwise display the numeric position or epoch.
					...(continuous && payload.labels
						? {
								callbacks: {
									title: (items: { dataIndex: number }[]) =>
										items.length ? labels[items[0].dataIndex] : ''
								}
							}
						: {})
				}
			},
			scales: Object.keys(scales).length > 0 ? scales : undefined
		}
	} as ChartConfiguration;
}

export async function createChart(
	canvas: HTMLCanvasElement,
	payload: ChartView,
	dark: boolean,
	signal?: AbortSignal
): Promise<ChartInstance> {
	const mod = await getChartJs();
	signal?.throwIfAborted();
	// A previous asynchronous mount can finish between two effects on the same canvas.
	mod.Chart.getChart(canvas)?.destroy();
	const config = buildConfig(payload, dark);
	try {
		return new mod.Chart(canvas, config);
	} catch (error) {
		mod.Chart.getChart(canvas)?.destroy();
		throw error;
	}
}

export async function updateChartTheme(
	chart: ChartInstance,
	payload: ChartView,
	dark: boolean
): Promise<void> {
	const config = buildConfig(payload, dark);
	chart.data = config.data!;
	chart.options = config.options!;
	chart.update('none');
}

export function exportChartPng(canvas: HTMLCanvasElement, filename: string): void {
	const dataUrl = canvas.toDataURL('image/png');
	const a = document.createElement('a');
	a.href = dataUrl;
	a.download = filename;
	a.click();
}

export function preloadChartJs(): void {
	getChartJs();
}
