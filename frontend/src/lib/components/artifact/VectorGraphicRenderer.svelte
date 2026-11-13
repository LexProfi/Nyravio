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

	const hasSvg = $derived(content.trim().length > 0);
	const isDark = $derived(themeStore.resolved === 'dark');
	const canEdit = $derived(!isStreaming && onstartedit !== undefined);

	const sanitizedSvg = $derived.by(() => {
		const raw = content.trim();
		if (!raw) return '';
		const stripped = raw
			.replace(/<script[\s\S]*?<\/script>/gi, '')
			.replace(/<foreignObject[\s\S]*?<\/foreignObject>/gi, '')
			.replace(/<animate[\s\S]*?(?:\/>|<\/animate>)/gi, '')
			.replace(/<set[\s\S]*?(?:\/>|<\/set>)/gi, '')
			.replace(/\son\w+\s*=\s*"[^"]*"/gi, '')
			.replace(/\son\w+\s*=\s*'[^']*'/gi, '')
			.replace(/\son\w+\s*=\s*[^\s>"']*/gi, '')
			.replace(/\bhref\s*=\s*["']?\s*javascript:/gi, 'href="')
			.replace(/\bxlink:href\s*=\s*["']?\s*javascript:/gi, 'xlink:href="')
			.replace(/\bhref\s*=\s*["']?\s*data:/gi, 'href="')
			.replace(/\bxlink:href\s*=\s*["']?\s*data:/gi, 'xlink:href="');
		return stripped;
	});

	onDestroy(() => {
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

	function downloadSvg() {
		const blob = new Blob([content], { type: 'image/svg+xml;charset=utf-8' });
		const url = URL.createObjectURL(blob);
		const a = document.createElement('a');
		a.href = url;
		a.download = 'graphic.svg';
		a.click();
		URL.revokeObjectURL(url);
	}

	function downloadPng() {
		const svgBlob = new Blob([content], { type: 'image/svg+xml;charset=utf-8' });
		const url = URL.createObjectURL(svgBlob);
		const img = new Image();
		img.onload = () => {
			const dpr = window.devicePixelRatio || 2;
			const canvas = document.createElement('canvas');
			canvas.width = img.naturalWidth * dpr;
			canvas.height = img.naturalHeight * dpr;
			const ctx = canvas.getContext('2d');
			if (!ctx) {
				URL.revokeObjectURL(url);
				return;
			}
			ctx.scale(dpr, dpr);
			ctx.drawImage(img, 0, 0);
			canvas.toBlob((blob) => {
				if (!blob) return;
				const pngUrl = URL.createObjectURL(blob);
				const a = document.createElement('a');
				a.href = pngUrl;
				a.download = 'graphic.png';
				a.click();
				URL.revokeObjectURL(pngUrl);
			}, 'image/png');
			URL.revokeObjectURL(url);
		};
		img.onerror = () => {
			URL.revokeObjectURL(url);
		};
		img.src = url;
	}

	function handleWheel(e: WheelEvent) {
		e.preventDefault();
		const delta = e.deltaY * -0.001;
		zoom = Math.min(10, Math.max(0.1, zoom + delta));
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
		zoom = Math.min(10, zoom * 1.25);
	}

	function zoomOut() {
		zoom = Math.max(0.1, zoom / 1.25);
	}

	function resetView() {
		zoom = 1;
		panX = 0;
		panY = 0;
	}
</script>

<div class="vector-renderer">
	<div class="vector-header">
		<span class="vector-label">Vector Graphic</span>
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
			{#if hasSvg && !showSource}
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
			{/if}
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
				language="xml"
				dark={isDark}
				onchange={oncontentchange}
			/>
		{/await}
	{:else if showSource}
		<div class="source-content">
			<pre class="source-pre"><code
					>{content}{#if isStreaming}<span class="streaming-cursor" aria-hidden="true"
						></span>{/if}</code
				></pre>
		</div>
	{:else if hasSvg}
		<!-- svelte-ignore a11y_no_static_element_interactions -->
		<div
			class="vector-viewport"
			onwheel={handleWheel}
			onpointerdown={handlePointerDown}
			onpointermove={handlePointerMove}
			onpointerup={handlePointerUp}
			onpointercancel={handlePointerUp}
		>
			<div
				class="vector-svg-wrapper"
				style="transform: translate({panX}px, {panY}px) scale({zoom})"
			>
				<!-- eslint-disable-next-line svelte/no-at-html-tags -- SVG sanitized: scripts and event handlers stripped -->
				{@html sanitizedSvg}
			</div>
			{#if isStreaming}
				<div class="streaming-indicator" aria-live="polite">Generating...</div>
			{/if}
		</div>
	{:else}
		<div class="empty-container">
			{#if isStreaming}
				<div class="shimmer-block" aria-label="Loading vector graphic..."></div>
				<span class="streaming-cursor" aria-hidden="true"></span>
			{:else}
				<p>No vector graphic content</p>
			{/if}
		</div>
	{/if}
</div>

<style>
	.vector-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.vector-header {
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

	.vector-label {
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

	.vector-viewport {
		flex: 1;
		overflow: hidden;
		display: flex;
		align-items: center;
		justify-content: center;
		cursor: grab;
		touch-action: none;
		padding: var(--space-4);
		position: relative;
	}

	.vector-viewport:active {
		cursor: grabbing;
	}

	.vector-svg-wrapper {
		transform-origin: center center;
		transition: none;
	}

	.vector-svg-wrapper :global(svg) {
		max-width: 100%;
		height: auto;
	}

	.streaming-indicator {
		position: absolute;
		bottom: var(--space-3);
		right: var(--space-3);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
		padding: var(--space-1) var(--space-2);
		border-radius: var(--radius-sm);
		border: 1px solid var(--color-border-subtle);
	}

	.empty-container {
		flex: 1;
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: var(--space-3);
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
		padding: var(--space-4);
	}

	.empty-container p {
		margin: 0;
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
