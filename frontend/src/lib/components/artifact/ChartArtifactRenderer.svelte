<!--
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
 -->
<script lang="ts">
	import { onDestroy } from 'svelte';
	import { parseChartContent, chartDataToCsv, chartDataToJson } from '#lib/artifact/chart-types.ts';
	import { createChart, exportChartPng } from '#lib/artifact/chart-service.ts';
	import { themeStore } from '#lib/theme/store.svelte.ts';

	let {
		content,
		isStreaming,
		isEditing = false,
		onstartedit,
		oncontentchange
	}: {
		content: string;
		isStreaming: boolean;
		isEditing?: boolean;
		onstartedit?: () => void;
		oncontentchange?: (content: string) => void;
	} = $props();

	let canvasEl: HTMLCanvasElement | null = $state(null);
	let chartInstance: Awaited<ReturnType<typeof createChart>> | null = null;
	let parsed = $state.raw<ReturnType<typeof parseChartContent> | null>(null);
	let renderError = $state<string | null>(null);
	let rendering = $state(false);
	let showSource = $state(false);
	let showExportMenu = $state(false);
	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;

	const chartTitle = $derived(parsed?.payload?.title ?? null);
	const isDark = $derived(themeStore.resolved === 'dark');
	const canEdit = $derived(!isStreaming && onstartedit !== undefined);

	$effect(() => {
		const raw = content;
		const streaming = isStreaming;

		if (streaming) {
			parsed = null;
			renderError = null;
			return;
		}

		if (!raw.trim()) {
			parsed = null;
			renderError = null;
			return;
		}

		const result = parseChartContent(raw);
		parsed = result;
		renderError = result.error;
	});

	$effect(() => {
		const payload = parsed?.view;
		const canvas = canvasEl;
		const streaming = isStreaming;
		const source = showSource;

		if (!payload || !canvas || streaming || source) return;

		const controller = new AbortController();
		rendering = true;

		if (chartInstance) {
			chartInstance.destroy();
			chartInstance = null;
		}

		const dark = isDark;
		createChart(canvas, payload, dark, controller.signal)
			.then((chart) => {
				if (controller.signal.aborted) {
					chart.destroy();
					return;
				}
				chartInstance = chart;
				rendering = false;
			})
			.catch((e) => {
				if (controller.signal.aborted) return;
				renderError = e instanceof Error ? e.message : 'Failed to render chart';
				rendering = false;
			});

		return () => {
			controller.abort();
			chartInstance?.destroy();
			chartInstance = null;
		};
	});

	onDestroy(() => {
		if (chartInstance) {
			chartInstance.destroy();
			chartInstance = null;
		}
		if (copyTimeout) clearTimeout(copyTimeout);
	});

	function copySource() {
		navigator.clipboard.writeText(content).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}

	function copyDataCsv() {
		if (!parsed?.payload) return;
		navigator.clipboard.writeText(chartDataToCsv(parsed.payload)).catch(() => {});
		showExportMenu = false;
	}

	function copyDataJson() {
		if (!parsed?.payload) return;
		navigator.clipboard.writeText(chartDataToJson(parsed.payload)).catch(() => {});
		showExportMenu = false;
	}

	function downloadCsv() {
		if (!parsed?.payload) return;
		const csv = chartDataToCsv(parsed.payload);
		const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' });
		const url = URL.createObjectURL(blob);
		const a = document.createElement('a');
		a.href = url;
		a.download = 'chart-data.csv';
		a.click();
		URL.revokeObjectURL(url);
		showExportMenu = false;
	}

	function downloadJson() {
		if (!parsed?.payload) return;
		const json = chartDataToJson(parsed.payload);
		const blob = new Blob([json], { type: 'application/json;charset=utf-8' });
		const url = URL.createObjectURL(blob);
		const a = document.createElement('a');
		a.href = url;
		a.download = 'chart-data.json';
		a.click();
		URL.revokeObjectURL(url);
		showExportMenu = false;
	}

	function downloadPng() {
		if (!canvasEl) return;
		exportChartPng(canvasEl, 'chart.png');
		showExportMenu = false;
	}

	function handleExportBlur(e: FocusEvent) {
		const related = e.relatedTarget as HTMLElement | null;
		if (!related?.closest('.export-menu')) {
			showExportMenu = false;
		}
	}
</script>

<div class="chart-renderer">
	<div class="chart-header">
		<span class="chart-label">
			{#if chartTitle}
				Chart — {chartTitle}
			{:else}
				Chart
			{/if}
		</span>
		<div class="header-actions">
			<button
				type="button"
				class="header-action-btn"
				onclick={() => (showSource = !showSource)}
				aria-label={showSource ? 'Show chart' : 'View data'}
			>
				{#if showSource}
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<line x1="18" y1="20" x2="18" y2="10" />
						<line x1="12" y1="20" x2="12" y2="4" />
						<line x1="6" y1="20" x2="6" y2="14" />
					</svg>
					Chart
				{:else}
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<polyline points="16 18 22 12 16 6" />
						<polyline points="8 6 2 12 8 18" />
					</svg>
					Data
				{/if}
			</button>
			{#if parsed?.payload && (!showSource || renderError)}
				<div class="export-wrapper">
					<button
						type="button"
						class="header-action-btn"
						onclick={() => (showExportMenu = !showExportMenu)}
						onblur={handleExportBlur}
						aria-label="Export chart"
						aria-expanded={showExportMenu}
					>
						<svg
							width="13"
							height="13"
							viewBox="0 0 24 24"
							fill="none"
							stroke="currentColor"
							stroke-width="2"
							stroke-linecap="round"
							stroke-linejoin="round"
							aria-hidden="true"
						>
							<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
							<polyline points="7 10 12 15 17 10" />
							<line x1="12" y1="15" x2="12" y2="3" />
						</svg>
						Export
					</button>
					{#if showExportMenu}
						<!-- svelte-ignore a11y_no_static_element_interactions -->
						<div class="export-menu" onmousedown={(e) => e.preventDefault()}>
							{#if !renderError && !showSource && !rendering && canvasEl}<button
									type="button"
									class="export-menu-item"
									onclick={downloadPng}
								>
									Download PNG
								</button>{/if}
							<button type="button" class="export-menu-item" onclick={downloadCsv}>
								Download CSV
							</button>
							<button type="button" class="export-menu-item" onclick={downloadJson}>
								Download JSON
							</button>
							<div class="export-menu-divider"></div>
							<button type="button" class="export-menu-item" onclick={copyDataCsv}>
								Copy as CSV
							</button>
							<button type="button" class="export-menu-item" onclick={copyDataJson}>
								Copy as JSON
							</button>
						</div>
					{/if}
				</div>
			{/if}
			{#if canEdit && !isEditing}
				<button
					type="button"
					class="header-action-btn edit-btn"
					onclick={onstartedit}
					aria-label="Edit"
					title="Edit"
				>
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7" />
						<path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z" />
					</svg>
					Edit
				</button>
			{/if}
			<button
				type="button"
				class="header-action-btn"
				onclick={copySource}
				aria-label={copied ? 'Copied' : 'Copy source'}
			>
				{#if copied}
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<polyline points="20 6 9 17 4 12" />
					</svg>
					Copied
				{:else}
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						<rect x="9" y="9" width="13" height="13" rx="2" ry="2" />
						<path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
					</svg>
					Copy
				{/if}
			</button>
		</div>
	</div>

	{#if isEditing}
		{#await import('./CodeEditor.svelte')}
			<div class="editor-loading-fallback" aria-label="Loading editor" aria-busy="true">
				<div class="shimmer-line" style="width: 80%"></div>
				<div class="shimmer-line" style="width: 60%"></div>
				<div class="shimmer-line" style="width: 70%"></div>
			</div>
		{:then CodeEditorModule}
			<CodeEditorModule.default
				code={content}
				language="json"
				dark={isDark}
				onchange={oncontentchange}
			/>
		{/await}
	{:else if showSource}
		<div class="source-content">
			<pre class="source-pre"><code>{content}</code></pre>
		</div>
	{:else if isStreaming}
		<div class="loading-container">
			{#if chartTitle}
				<span class="chart-streaming-title">{chartTitle}</span>
			{/if}
			<div class="shimmer-block" aria-label="Loading chart..."></div>
			<span class="streaming-cursor" aria-hidden="true"></span>
		</div>
	{:else if renderError}
		<div class="error-container">
			<div class="error-message">
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<circle cx="12" cy="12" r="10" />
					<line x1="12" y1="8" x2="12" y2="12" />
					<line x1="12" y1="16" x2="12.01" y2="16" />
				</svg>
				<span>{parsed?.payload ? 'Preview unavailable' : 'Invalid chart'} — {renderError}</span>
			</div>
			<pre class="error-source"><code>{content}</code></pre>
		</div>
	{:else if parsed?.payload}
		<div class="chart-viewport">
			{#if parsed.downsampled}
				<div class="downsample-notice" aria-live="polite">
					Sampled preview of {parsed.originalCount.toLocaleString()} values. Download the full dataset
					for complete data.
				</div>
			{/if}
			<div class="chart-canvas-wrapper">
				<canvas bind:this={canvasEl}></canvas>
			</div>
			{#if rendering}
				<div class="chart-rendering-overlay" aria-label="Rendering chart...">
					<div class="shimmer-block shimmer-small"></div>
				</div>
			{/if}
		</div>
	{:else}
		<div class="empty-container">
			<p>No chart content</p>
		</div>
	{/if}
</div>

<style>
	.chart-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.chart-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		font-weight: var(--font-weight-medium);
		flex-shrink: 0;
		gap: var(--space-2);
	}

	.chart-label {
		color: var(--color-text-secondary);
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.header-actions {
		flex-shrink: 0;
		max-width: 100%;
		display: flex;
		align-items: center;
		gap: var(--space-1);
		flex-wrap: wrap;
	}

	.header-action-btn {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		font-size: var(--font-size-xs);
		border-radius: var(--radius-sm);
		font-family: var(--font-sans);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.header-action-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.header-action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.export-wrapper {
		position: relative;
	}

	.export-menu {
		position: absolute;
		top: 100%;
		right: 0;
		z-index: var(--z-dropdown, 100);
		margin-top: var(--space-1);
		padding: var(--space-1);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-md);
		min-width: 160px;
	}

	.export-menu-item {
		display: block;
		width: 100%;
		padding: var(--space-1_5) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		text-align: left;
		border-radius: var(--radius-sm);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.export-menu-item:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.export-menu-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.export-menu-divider {
		height: 1px;
		background: var(--color-border-subtle);
		margin: var(--space-1) 0;
	}

	.source-content {
		flex: 1;
		overflow: auto;
	}

	.source-pre {
		margin: 0;
		padding: var(--space-4);
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-primary);
		white-space: pre-wrap;
		word-break: break-word;
	}

	.loading-container {
		flex: 1;
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: var(--space-3);
		padding: var(--space-4);
	}

	.chart-streaming-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.shimmer-block {
		width: 80%;
		max-width: 500px;
		height: 200px;
		border-radius: var(--radius-md);
		background: linear-gradient(
			90deg,
			var(--color-surface-sunken) 25%,
			var(--color-surface-elevated) 50%,
			var(--color-surface-sunken) 75%
		);
		background-size: 200% 100%;
		animation: shimmer 1.5s ease-in-out infinite;
	}

	.shimmer-small {
		width: 60%;
		height: 120px;
	}

	.error-container {
		flex: 1;
		overflow: auto;
		padding: var(--space-4);
	}

	.error-message {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
		border-radius: var(--radius-md);
		font-size: var(--font-size-sm);
		margin-bottom: var(--space-3);
	}

	.error-source {
		margin: 0;
		padding: var(--space-3);
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-secondary);
		white-space: pre-wrap;
		word-break: break-word;
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
	}

	.chart-viewport {
		flex: 1;
		overflow: hidden;
		display: flex;
		flex-direction: column;
		padding: var(--space-4);
		position: relative;
	}

	.downsample-notice {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-warning-fg);
		background: var(--color-feedback-warning-bg);
		padding: var(--space-1_5) var(--space-3);
		border-radius: var(--radius-sm);
		margin-bottom: var(--space-3);
	}

	.chart-canvas-wrapper {
		flex: 1;
		position: relative;
		min-height: 0;
	}

	.chart-canvas-wrapper canvas {
		width: 100% !important;
		height: 100% !important;
	}

	.chart-rendering-overlay {
		position: absolute;
		inset: 0;
		display: flex;
		align-items: center;
		justify-content: center;
		background: var(--color-surface);
		opacity: 0.8;
	}

	.empty-container {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
	}

	.empty-container p {
		margin: 0;
	}

	.streaming-cursor {
		display: inline-block;
		width: 2px;
		height: 1em;
		background: var(--color-accent-base);
		vertical-align: text-bottom;
		animation: blink 1s step-end infinite;
	}

	.edit-btn {
		color: var(--color-accent-emphasis);
	}

	.edit-btn:hover {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-base);
	}

	.editor-loading-fallback {
		display: flex;
		flex-direction: column;
		padding: var(--space-4);
		gap: var(--space-3);
		flex: 1;
	}

	.shimmer-line {
		height: var(--space-4);
		background: linear-gradient(
			90deg,
			var(--color-surface-sunken) 25%,
			var(--color-surface-elevated) 50%,
			var(--color-surface-sunken) 75%
		);
		background-size: 200% 100%;
		animation: shimmer 1.5s ease-in-out infinite;
		border-radius: var(--radius-sm);
	}

	@keyframes shimmer {
		0% {
			background-position: 200% 0;
		}
		100% {
			background-position: -200% 0;
		}
	}

	@keyframes blink {
		0%,
		100% {
			opacity: 1;
		}
		50% {
			opacity: 0;
		}
	}
</style>
