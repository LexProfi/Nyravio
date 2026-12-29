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
	import GenerationMask from './GenerationMask.svelte';
	import { themeStore } from '#lib/theme/store.svelte.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { openVisualization } from '#lib/artifact/api.ts';
	import type { VisualLanguage } from '#lib/chat/markdown.ts';
	import { parseChartContent, chartDataToCsv } from '#lib/artifact/chart-types.ts';
	import { createChart } from '#lib/artifact/chart-service.ts';
	import { renderDiagram, updateMermaidTheme } from '#lib/artifact/diagram-service.ts';

	let {
		pending = false,
		onloading,
		language,
		code,
		line,
		messageId,
		threadId
	}: {
		pending?: boolean;
		onloading?: () => () => void;
		language: VisualLanguage;
		code: string;
		line: number;
		messageId?: string;
		threadId?: string;
	} = $props();
	let canvas = $state<HTMLCanvasElement>();
	let root = $state<HTMLElement>();
	let zoomed = $state(false);
	let diagramWidth = $state<number>();
	let source = $state(false),
		loading = $state(true),
		busy = $state(false);
	let error = $state(''),
		status = $state(''),
		svg = $state('');
	// A new Markdown parse replaces every block object, even when only trailing prose changed.
	const definition = $derived(pending ? '' : code);
	const format = $derived(language);
	const chart = $derived(format === 'chart' && !pending ? parseChartContent(definition) : null);
	const label = $derived(format === 'chart' ? 'Chart' : 'Diagram');
	const raw = $derived(source || !!error);
	const csv = $derived(!source && !!chart?.payload);
	const copyLabel = $derived(csv ? 'Copy data' : 'Copy source');
	const dark = $derived(themeStore.resolved === 'dark');
	$effect(() => {
		if (loading) return onloading?.();
	});

	const icons = {
		copy: 'M9 9h11v12H9z M15 6V3H4v12h2',
		download: 'M12 3v12m-5-5 5 5 5-5M4 16v5h16v-5',
		expand: 'M4 9V4h5m6 0h5v5M4 15v5h5m6 0h5v-5',
		canvas: 'M3 4h18v16H3zM14 4v16'
	};
	$effect(() => {
		if (pending) {
			loading = true;
			error = '';
			svg = '';
			return;
		}
		const text = definition,
			theme = dark,
			parsed = chart,
			el = canvas;
		const controller = new AbortController();
		let instance: Awaited<ReturnType<typeof createChart>> | undefined;
		async function draw() {
			if (parsed) {
				if (parsed.error || !parsed.view) throw new Error(parsed.error ?? 'Invalid chart');
				if (!el) return;
				const created = await createChart(el, parsed.view, theme, controller.signal);
				if (controller.signal.aborted) created.destroy();
				else instance = created;
			} else {
				await updateMermaidTheme(theme);
				if (controller.signal.aborted) return;
				const result = await renderDiagram(text);
				if (!result.svg) {
					if (!controller.signal.aborted)
						error = result.error ?? 'Diagram unavailable. Check the source.';
					return;
				}
				if (!controller.signal.aborted) {
					diagramWidth = result.width;
					svg = result.svg;
				}
			}
		}
		error = '';
		svg = '';
		zoomed = false;
		status = '';
		loading = true;
		draw()
			.catch(() => {
				if (!controller.signal.aborted)
					error = parsed?.error ?? 'Preview unavailable. Check the source.';
			})
			.finally(() => {
				if (!controller.signal.aborted && (parsed || !svg)) loading = false;
			});
		return () => {
			controller.abort();
			instance?.destroy();
		};
	});
	function data() {
		return csv && chart?.payload ? chartDataToCsv(chart.payload) : code;
	}
	async function copy() {
		try {
			await navigator.clipboard.writeText(data());
			status = 'Copied';
		} catch {
			status = 'Clipboard unavailable';
		}
	}
	function download() {
		const image = !raw && svg;
		const a = document.createElement('a');
		a.download = csv ? 'chart.csv' : image ? 'diagram.svg' : chart ? 'chart.json' : 'diagram.mmd';
		const url = URL.createObjectURL(
			new Blob([image || data()], {
				type: image ? 'image/svg+xml' : csv ? 'text/csv' : 'text/plain'
			})
		);
		a.href = url;
		a.click();
		setTimeout(() => URL.revokeObjectURL(url), 1000);
	}
	async function expand() {
		try {
			if (document.fullscreenElement === root) await document.exitFullscreen();
			else await root?.requestFullscreen();
		} catch {
			status = 'Fullscreen unavailable';
		}
	}
	async function open() {
		if (!threadId || !messageId || busy) return;
		const store = chatStore.artifacts;
		const thread = threadId,
			message = messageId;
		if (store.saving || store.isDirty) {
			status = 'Save or discard your Canvas edits first.';
			return;
		}
		busy = true;
		status = '';
		try {
			const item = await openVisualization(thread, message, line, code);
			if (chatStore.artifacts !== store || thread !== chatStore.activeThreadId) return;
			await store.loadArtifacts(thread);
			if (
				chatStore.artifacts !== store ||
				message !== messageId ||
				thread !== chatStore.activeThreadId ||
				!root?.isConnected
			)
				return;
			if (!store.getCurrentThreadArtifacts(thread).some((a) => a.artifactId === item.artifactId))
				throw new Error();
			if (document.fullscreenElement === root) await document.exitFullscreen();
			if (store.saving || store.isDirty) {
				status = 'Save or discard your Canvas edits first.';
				return;
			}
			// Promotion follows the latest visible revision. Historical cards keep their own version.
			if (root?.isConnected && thread === chatStore.activeThreadId && message === messageId)
				store.setActiveArtifact(item.artifactId);
		} catch {
			status = 'Unable to open Canvas. Reload the conversation and try again.';
		} finally {
			busy = false;
		}
	}
</script>

{#snippet icon(name: keyof typeof icons)}
	<svg
		aria-hidden="true"
		viewBox="0 0 24 24"
		width="16"
		height="16"
		fill="none"
		stroke="currentColor"
		stroke-width="1.7"
		stroke-linejoin="round"
		stroke-linecap="round"><path d={icons[name]} /></svg
	>
{/snippet}
<figure bind:this={root} class="inline-visual" class:fallback={!!error} aria-label={label}>
	<div class="visual-header" inert={loading} class:preparing={loading}>
		<div class="tabs">
			<button
				aria-pressed={!source && (!error || !!chart?.payload)}
				disabled={!!error && !chart?.payload}
				onclick={() => {
					source = false;
					status = '';
				}}>{error && chart?.payload ? 'CSV' : 'Preview'}</button
			>
			<button
				aria-pressed={source || (!!error && !chart?.payload)}
				onclick={() => {
					source = true;
					status = '';
				}}>{chart?.payload && error ? 'JSON' : 'Source'}</button
			>
		</div>
		<button aria-label={copyLabel} title={copyLabel} onclick={copy}>{@render icon('copy')}</button>
		<button
			aria-label="Download"
			title={csv
				? 'Download CSV'
				: chart
					? 'Download JSON'
					: raw
						? 'Download source'
						: 'Download SVG'}
			disabled={loading && !raw && !chart}
			onclick={download}>{@render icon('download')}</button
		>
		<button aria-label="Fullscreen" title="Fullscreen" onclick={expand}
			>{@render icon('expand')}</button
		>
		{#if messageId && threadId}
			<button
				aria-label="Open in Canvas"
				title="Open in Canvas"
				disabled={busy || loading || (!!error && !chart?.payload)}
				onclick={open}>{@render icon('canvas')}<span>Canvas</span></button
			>
		{/if}
	</div>
	{#if error}<figcaption>{error}</figcaption>{/if}
	{#if error && csv && chart?.payload}<pre aria-label="CSV preview"><code
				>{chartDataToCsv({
					...chart.payload,
					labels: chart.payload.labels?.slice(0, 10),
					series: chart.payload.series.map((s) => ({ ...s, values: s.values.slice(0, 10) }))
				})}</code
			></pre>
		<figcaption>First 10 rows · Copy or download all rows</figcaption>{:else if raw}<pre
			aria-label="Visualization source"><code>{code}</code></pre>{/if}
	<div hidden={raw} class="preview" class:plot={format === 'chart'} aria-busy={loading}>
		{#if chart}
			<canvas bind:this={canvas} aria-label={chart.payload?.title || 'Chart'}></canvas>
		{:else if svg}
			<button
				type="button"
				class="diagram"
				class:zoomed
				aria-label={zoomed ? 'Fit diagram' : 'Zoom in on diagram'}
				title={zoomed ? 'Fit diagram' : 'Zoom in on diagram'}
				onclick={() => (zoomed = !zoomed)}
			>
				<img
					alt="Mermaid diagram"
					onload={() => {
						loading = false;
					}}
					onerror={() => {
						error = 'Diagram unavailable. Check the source.';
						loading = false;
					}}
					width={diagramWidth && Math.ceil(diagramWidth * (zoomed ? 1.5 : 1))}
					src={'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg)}
				/>
			</button>
		{/if}
		{#if loading}<GenerationMask silent label={'Preparing ' + label.toLowerCase() + '…'} />{/if}
	</div>
	{#if !raw && chart?.downsampled}<figcaption>
			Sampled preview · {chart.originalCount.toLocaleString()} original values available to copy or download
		</figcaption>{/if}
	<div role="status">{status}</div>
</figure>

<style>
	.inline-visual {
		margin: 0.75rem 0;
		min-width: 0;
		container-type: inline-size;
		color: var(--color-text-primary);
		font: var(--font-size-sm)/1.45 var(--font-sans);
	}
	.visual-header,
	.tabs,
	button {
		display: flex;
		align-items: center;
		gap: 0.25rem;
	}
	.visual-header {
		margin-bottom: 0.25rem;
		flex-wrap: wrap;
	}
	@media (hover: hover) and (pointer: fine) and (min-width: 769px) {
		.visual-header button {
			min-height: 26px;
		}
		.visual-header {
			margin-bottom: 0;
		}
		.inline-visual:not(.fallback, :hover, :focus-within, :fullscreen)
			.visual-header:not(:has([aria-pressed='true']:last-child)) {
			opacity: 0;
		}
	}
	@media (prefers-reduced-motion: no-preference) {
		.visual-header {
			transition: opacity 120ms;
		}
	}
	.tabs {
		padding: 3px;
		border-radius: var(--radius-md);
		background: var(--color-surface-sunken);
		margin-right: auto;
	}
	button {
		justify-content: center;
		min-height: 32px;
		min-width: 32px;
		border: 0;
		border-radius: var(--radius-sm);
		background: transparent;
		color: var(--color-text-secondary);
		font: inherit;
		font-size: 12px;
		cursor: pointer;
		padding: 0 0.48rem;
	}
	button:focus-visible,
	pre:focus-visible {
		outline: 2px solid var(--color-border-focus);
	}
	button:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}
	button[aria-pressed='true'] {
		background: var(--color-surface);
		box-shadow: 0 1px 3px #0002;
		color: var(--color-text-primary);
		font-weight: 600;
	}
	button:disabled {
		opacity: 0.55;
		cursor: default;
	}
	.preview {
		position: relative;
		min-height: 0;
		overflow: auto;
	}
	.preview:not(.plot) {
		max-height: min(72dvh, 40rem);
	}
	.preview[aria-busy='true'] {
		min-height: clamp(10rem, 35cqi, 15rem);
		border-radius: var(--radius-md);
	}
	.plot {
		height: clamp(230px, 52cqi, 360px);
		overflow: hidden;
	}
	.diagram {
		display: block;
		width: 100%;
		padding: 0;
		background: transparent;
		outline-offset: -2px;
		cursor: zoom-in;
	}
	.diagram.zoomed {
		width: max-content;
		min-width: 100%;
		cursor: zoom-out;
	}
	.diagram.zoomed img {
		max-width: none;
		max-height: none;
	}
	.diagram img {
		display: block;
		margin: auto;
		max-width: 100%;
		height: auto;
		max-height: 64rem;
		object-fit: contain;
	}
	.preparing,
	.preview[aria-busy='true'] > :is(canvas, button) {
		visibility: hidden;
	}
	@media (prefers-reduced-motion: no-preference) {
		.preview[aria-busy='false'] > :is(canvas, button) {
			animation: reveal 200ms ease-out;
		}
	}
	@keyframes reveal {
		from {
			opacity: 0;
		}
	}
	figcaption,
	[role='status'] {
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
	}
	pre {
		max-height: 25rem;
		overflow: auto;
		padding: 1rem;
		border-radius: var(--radius-md);
		background: var(--color-surface-sunken);
		white-space: pre;
	}
	pre code {
		font: 13px/1.55 var(--font-mono);
	}
	.inline-visual:fullscreen {
		background: var(--color-surface);
		padding: 1rem;
		overflow: auto;
	}
	:fullscreen .preview:not(.plot),
	:fullscreen .preview,
	:fullscreen pre {
		height: calc(100dvh - 6rem);
		max-height: none;
	}
	:fullscreen .diagram:not(.zoomed),
	:fullscreen .diagram:not(.zoomed) img {
		width: 100%;
		height: 100%;
		max-width: none;
		max-height: none;
	}
	@container (max-width:380px) {
		button span {
			display: none;
		}
		.visual-header button {
			padding: 0 0.32rem;
		}
	}
</style>
