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
	import { downloadSvgPng } from '#lib/artifact/svg-export.ts';
	import { onDestroy } from 'svelte';
	import { renderDiagram, updateMermaidTheme } from '#lib/artifact/diagram-service.ts';
	import { themeStore } from '#lib/theme/store.svelte.ts';

	let {
		content,
		isStreaming,
		isEditing = false,
		onrepair,
		onhistory,
		onstartedit,
		oncontentchange
	}: {
		content: string;
		isStreaming: boolean;
		isEditing?: boolean;
		onrepair?: () => void;
		onhistory?: () => void;
		onstartedit?: () => void;
		oncontentchange?: (content: string) => void;
	} = $props();

	let svgHtml = $state<string | null>(null);
	let renderError = $state<string | null>(null);
	let rendering = $state(false);
	let showSource = $state(false);
	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;

	let zoom = $state(1);
	let panX = $state(0);
	let panY = $state(0);
	let panning = $state(false);
	let panStartX = 0;
	let panStartY = 0;
	let panOriginX = 0;
	let panOriginY = 0;

	const zoomPercent = $derived(`${Math.round(zoom * 100)}%`);
	const isDark = $derived(themeStore.resolved === 'dark');
	const canEdit = $derived(!isStreaming && onstartedit !== undefined);

	let editBuffer = $state('');
	let debouncedSource = $state('');
	let debounceTimer: ReturnType<typeof setTimeout> | null = null;
	let wasEditingLast = false;

	$effect(() => {
		const editing = isEditing;
		if (editing && !wasEditingLast) {
			editBuffer = content;
			debouncedSource = content;
		}
		wasEditingLast = editing;
	});

	$effect(() => {
		if (!isEditing) return;
		const buf = editBuffer;
		if (debounceTimer) clearTimeout(debounceTimer);
		debounceTimer = setTimeout(() => {
			debouncedSource = buf;
		}, 400);
		return () => {
			if (debounceTimer) clearTimeout(debounceTimer);
		};
	});

	const renderSource = $derived(isEditing ? debouncedSource : content);

	function handleEditChange(newContent: string) {
		editBuffer = newContent;
		oncontentchange?.(newContent);
	}

	$effect(() => {
		const source = renderSource;
		const streaming = isStreaming;
		let cancelled = false;

		svgHtml = null;
		renderError = null;
		rendering = false;
		if (streaming || !source.trim()) return;

		rendering = true;
		updateMermaidTheme(isDark)
			.then(() => (cancelled ? { svg: null, error: null } : renderDiagram(source)))
			.then((result) => {
				if (cancelled) return;
				svgHtml = result.svg;
				renderError = result.error;
				rendering = false;
			})
			.catch(() => {
				if (cancelled) return;
				renderError = 'Unexpected render failure';
				rendering = false;
			});

		return () => {
			cancelled = true;
		};
	});

	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
		if (debounceTimer) clearTimeout(debounceTimer);
	});

	function copySource() {
		navigator.clipboard.writeText(content).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}

	function downloadSvg() {
		if (!svgHtml) return;
		const blob = new Blob([svgHtml], { type: 'image/svg+xml;charset=utf-8' });
		const url = URL.createObjectURL(blob);
		const a = document.createElement('a');
		a.href = url;
		a.download = 'diagram.svg';
		a.click();
		URL.revokeObjectURL(url);
	}

	let exportError = $state(false);
	async function downloadPng() {
		if (!svgHtml) return;
		exportError = false;
		try {
			await downloadSvgPng(svgHtml, 'diagram.png');
		} catch {
			exportError = true;
		}
	}
	function handleWheel(e: WheelEvent) {
		e.preventDefault();
		const delta = e.deltaY * -0.001;
		zoom = Math.min(5, Math.max(0.2, zoom + delta));
	}

	function handlePointerDown(e: PointerEvent) {
		if (e.button !== 0) return;
		panning = true;
		panStartX = e.clientX;
		panStartY = e.clientY;
		panOriginX = panX;
		panOriginY = panY;
		(e.target as HTMLElement).setPointerCapture(e.pointerId);
	}

	function handlePointerMove(e: PointerEvent) {
		if (!panning) return;
		panX = panOriginX + (e.clientX - panStartX);
		panY = panOriginY + (e.clientY - panStartY);
	}

	function handlePointerUp() {
		panning = false;
	}

	function zoomIn() {
		zoom = Math.min(5, zoom * 1.25);
	}

	function zoomOut() {
		zoom = Math.max(0.2, zoom / 1.25);
	}

	function resetView() {
		zoom = 1;
		panX = 0;
		panY = 0;
	}
</script>

{#if exportError}<div role="alert">PNG export failed. Download SVG instead.</div>{/if}

<div class="diagram-renderer">
	<div class="diagram-header">
		<span class="diagram-label">Diagram</span>
		<div class="header-actions">
			<button
				type="button"
				class="header-action-btn"
				onclick={() => (showSource = !showSource)}
				aria-label={showSource ? 'Show preview' : 'View source'}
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
						<path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
						<circle cx="12" cy="12" r="3" />
					</svg>
					Preview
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
					Source
				{/if}
			</button>
			{#if svgHtml && !showSource}
				<button type="button" class="header-action-btn" onclick={zoomOut} aria-label="Zoom out">
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"><line x1="5" y1="12" x2="19" y2="12" /></svg
					>
				</button>
				<span class="zoom-label">{zoomPercent}</span>
				<button type="button" class="header-action-btn" onclick={zoomIn} aria-label="Zoom in">
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						><line x1="12" y1="5" x2="12" y2="19" /><line x1="5" y1="12" x2="19" y2="12" /></svg
					>
				</button>
				<button type="button" class="header-action-btn" onclick={resetView} aria-label="Reset view">
					<svg
						width="13"
						height="13"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						><path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" /><path
							d="M3 3v5h5"
						/></svg
					>
				</button>
				<button
					type="button"
					class="header-action-btn"
					onclick={downloadSvg}
					aria-label="Download SVG"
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
					SVG
				</button>
				<button
					type="button"
					class="header-action-btn"
					onclick={downloadPng}
					aria-label="Download PNG"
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
					PNG
				</button>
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
		<div class="edit-split-view">
			<div class="edit-panel">
				{#await import('./CodeEditor.svelte')}
					<div class="editor-loading-fallback" aria-label="Loading editor" aria-busy="true">
						<div class="shimmer-line" style="width: 80%"></div>
						<div class="shimmer-line" style="width: 60%"></div>
						<div class="shimmer-line" style="width: 70%"></div>
					</div>
				{:then CodeEditorModule}
					<CodeEditorModule.default
						code={content}
						language="markdown"
						dark={isDark}
						onchange={handleEditChange}
					/>
				{/await}
			</div>
			<div class="preview-panel">
				{#if rendering}
					<div class="loading-container">
						<div class="shimmer-block" aria-label="Rendering diagram..."></div>
					</div>
				{:else if renderError}
					<div class="error-container">
						<div class="error-message" role="status">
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
								<circle cx="12" cy="12" r="10" /><line x1="12" y1="8" x2="12" y2="12" /><line
									x1="12"
									y1="16"
									x2="12.01"
									y2="16"
								/>
							</svg>
							<span>Diagram render failed: {renderError}</span>
						</div>
					</div>
				{:else if svgHtml}
					<!-- svelte-ignore a11y_no_static_element_interactions -->
					<div
						class="diagram-viewport"
						onwheel={handleWheel}
						onpointerdown={handlePointerDown}
						onpointermove={handlePointerMove}
						onpointerup={handlePointerUp}
						onpointercancel={handlePointerUp}
					>
						<div
							class="diagram-svg-wrapper"
							style="transform: translate({panX}px, {panY}px) scale({zoom})"
						>
							<img
								alt="Mermaid diagram"
								src={'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svgHtml)}
							/>
						</div>
					</div>
				{:else}
					<div class="empty-container">
						<p>No diagram content</p>
					</div>
				{/if}
			</div>
		</div>
	{:else if showSource}
		<div class="source-content">
			<pre class="source-pre"><code>{content}</code></pre>
		</div>
	{:else if isStreaming}
		<div class="loading-container">
			<div class="shimmer-block" aria-label="Loading diagram..."></div>
			<span class="streaming-cursor" aria-hidden="true" aria-live="off"></span>
		</div>
	{:else if rendering}
		<div class="loading-container">
			<div class="shimmer-block" aria-label="Rendering diagram..."></div>
		</div>
	{:else if renderError}
		<div class="error-container">
			<div class="error-message" role="status">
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
				<span>Diagram render failed: {renderError}</span>
			</div>
			{#if renderError === 'Parse error'}
				<p>Check the Mermaid arrows and quote node labels. The source is available below.</p>
			{/if}
			{#if onrepair}
				<button type="button" class="header-action-btn" onclick={onrepair}
					>Ask to fix diagram</button
				>
			{/if}
			{#if onhistory}
				<button type="button" class="header-action-btn" onclick={onhistory}
					>Browse earlier versions</button
				>
			{/if}
			<pre class="error-source"><code>{content}</code></pre>
		</div>
	{:else if svgHtml}
		<!-- svelte-ignore a11y_no_static_element_interactions -->
		<div
			class="diagram-viewport"
			onwheel={handleWheel}
			onpointerdown={handlePointerDown}
			onpointermove={handlePointerMove}
			onpointerup={handlePointerUp}
			onpointercancel={handlePointerUp}
		>
			<div
				class="diagram-svg-wrapper"
				style="transform: translate({panX}px, {panY}px) scale({zoom})"
			>
				<img
					alt="Mermaid diagram"
					src={'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svgHtml)}
				/>
			</div>
		</div>
	{:else}
		<div class="empty-container">
			<p>No diagram content</p>
		</div>
	{/if}
</div>

<style>
	.diagram-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.diagram-header {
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

	.diagram-label {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.header-actions {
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

	.zoom-label {
		min-width: 36px;
		text-align: center;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-xs);
		font-family: var(--font-mono);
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

	.shimmer-block {
		width: 60%;
		max-width: 400px;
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

	.diagram-viewport {
		flex: 1;
		overflow: hidden;
		display: flex;
		align-items: center;
		justify-content: center;
		cursor: grab;
		touch-action: none;
		padding: var(--space-4);
	}

	.diagram-viewport:active {
		cursor: grabbing;
	}

	.diagram-svg-wrapper {
		width: 100%;
		display: grid;
		place-items: center;
		transform-origin: center center;
		transition: none;
	}

	.diagram-svg-wrapper img {
		max-width: 100%;
		height: auto;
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

	.edit-split-view {
		display: flex;
		flex: 1;
		overflow: hidden;
	}

	.edit-panel {
		flex: 1;
		overflow: hidden;
		border-right: 1px solid var(--color-border-subtle);
	}

	.preview-panel {
		flex: 1;
		overflow: hidden;
		display: flex;
		flex-direction: column;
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
