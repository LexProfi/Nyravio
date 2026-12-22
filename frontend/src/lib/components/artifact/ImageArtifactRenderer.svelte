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
	import { modalFocus } from '#lib/components/modal-focus.ts';
	import { onDestroy } from 'svelte';

	let {
		content,
		isStreaming
	}: {
		content: string;
		isStreaming: boolean;
	} = $props();

	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;
	let lightboxOpen = $state(false);
	let zoom = $state(1);
	let panX = $state(0);
	let panY = $state(0);
	let panning = $state(false);
	let panStartX = 0;
	let panStartY = 0;
	let panOriginX = 0;
	let panOriginY = 0;
	let naturalWidth = $state(0);
	let naturalHeight = $state(0);
	let imageLoaded = $state(false);
	let imageError = $state(false);

	const imageSrc = $derived.by(() => {
		const trimmed = content.trim();
		if (!trimmed) return null;
		if (trimmed.startsWith('data:')) return trimmed;
		if (/^https?:\/\//i.test(trimmed)) return trimmed;
		if (/^[A-Za-z0-9+/\n\r]+=*$/.test(trimmed.replace(/\s/g, ''))) {
			return `data:image/png;base64,${trimmed.replace(/\s/g, '')}`;
		}
		return null;
	});

	const formatLabel = $derived.by(() => {
		const src = imageSrc;
		if (!src) return '';
		if (src.startsWith('data:image/png')) return 'PNG';
		if (src.startsWith('data:image/jpeg') || src.startsWith('data:image/jpg')) return 'JPEG';
		if (src.startsWith('data:image/gif')) return 'GIF';
		if (src.startsWith('data:image/svg')) return 'SVG';
		if (src.startsWith('data:image/webp')) return 'WebP';
		const ext = src.split('.').pop()?.split('?')[0]?.toLowerCase();
		if (ext === 'png') return 'PNG';
		if (ext === 'jpg' || ext === 'jpeg') return 'JPEG';
		if (ext === 'gif') return 'GIF';
		if (ext === 'svg') return 'SVG';
		if (ext === 'webp') return 'WebP';
		return 'Image';
	});

	const sizeEstimate = $derived.by(() => {
		const trimmed = content.trim();
		if (
			!trimmed.startsWith('data:') &&
			!/^[A-Za-z0-9+/\n\r]+=*$/.test(trimmed.replace(/\s/g, ''))
		) {
			return '';
		}
		const b64 = trimmed.startsWith('data:')
			? (trimmed.split(',')[1] ?? '')
			: trimmed.replace(/\s/g, '');
		const bytes = Math.ceil((b64.length * 3) / 4);
		if (bytes < 1024) return `${bytes} B`;
		if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
		return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
	});

	const metaText = $derived.by(() => {
		const parts: string[] = [];
		if (naturalWidth > 0 && naturalHeight > 0) parts.push(`${naturalWidth}×${naturalHeight}`);
		if (formatLabel) parts.push(formatLabel);
		if (sizeEstimate) parts.push(sizeEstimate);
		return parts.join(' · ');
	});

	const zoomPercent = $derived(`${Math.round(zoom * 100)}%`);

	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
	});

	function onImageLoad(e: Event) {
		const img = e.target as HTMLImageElement;
		naturalWidth = img.naturalWidth;
		naturalHeight = img.naturalHeight;
		imageLoaded = true;
		imageError = false;
	}

	function onImageError() {
		imageError = true;
		imageLoaded = false;
	}

	function copyContent() {
		navigator.clipboard.writeText(content).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}

	function downloadImage() {
		if (!imageSrc) return;
		const a = document.createElement('a');
		a.href = imageSrc;
		const ext = formatLabel.toLowerCase() || 'png';
		a.download = `image.${ext === 'jpeg' ? 'jpg' : ext}`;
		a.click();
	}

	function openLightbox() {
		zoom = 1;
		panX = 0;
		panY = 0;
		lightboxOpen = true;
	}

	function closeLightbox() {
		lightboxOpen = false;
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

	function resetZoom() {
		zoom = 1;
		panX = 0;
		panY = 0;
	}
</script>

<div class="image-renderer">
	<div class="image-header">
		<div class="header-left">
			<span class="image-label">Image</span>
			{#if metaText}
				<span class="image-meta">{metaText}</span>
			{/if}
		</div>
		<div class="header-actions">
			{#if imageSrc}
				<button
					type="button"
					class="header-action-btn"
					onclick={downloadImage}
					aria-label="Download image"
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
					Download
				</button>
			{/if}
			<button
				type="button"
				class="header-action-btn"
				onclick={copyContent}
				aria-label={copied ? 'Copied' : 'Copy content'}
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

	<div class="image-content">
		{#if isStreaming && !imageSrc}
			<div class="shimmer-container">
				<div class="shimmer" aria-label="Loading image..."></div>
			</div>
		{:else if imageError}
			<div class="error-container">
				<svg
					width="24"
					height="24"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="1.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<circle cx="12" cy="12" r="10" />
					<line x1="12" y1="8" x2="12" y2="12" />
					<line x1="12" y1="16" x2="12.01" y2="16" />
				</svg>
				<p>Failed to load image</p>
			</div>
		{:else if !imageSrc}
			<div class="error-container">
				<svg
					width="24"
					height="24"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="1.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<circle cx="12" cy="12" r="10" />
					<line x1="12" y1="8" x2="12" y2="12" />
					<line x1="12" y1="16" x2="12.01" y2="16" />
				</svg>
				<p>Unrecognized image content</p>
			</div>
		{:else}
			<button
				type="button"
				class="lightbox-trigger"
				onclick={openLightbox}
				aria-label="Open in lightbox"
			>
				<img
					src={imageSrc}
					alt="Generated content"
					class="main-image"
					class:loaded={imageLoaded}
					onload={onImageLoad}
					onerror={onImageError}
				/>
			</button>
			{#if isStreaming}
				<div class="streaming-overlay">
					<span class="streaming-cursor" aria-hidden="true" aria-live="off"></span>
				</div>
			{/if}
		{/if}
	</div>
</div>

{#if lightboxOpen && imageSrc}
	<div
		class="lightbox-overlay"
		use:modalFocus={closeLightbox}
		role="dialog"
		aria-modal="true"
		aria-label="Image lightbox"
		tabindex="-1"
	>
		<!-- svelte-ignore a11y_no_static_element_interactions -->
		<div
			class="lightbox-viewport"
			onwheel={handleWheel}
			onpointerdown={handlePointerDown}
			onpointermove={handlePointerMove}
			onpointerup={handlePointerUp}
			onpointercancel={handlePointerUp}
		>
			<img
				src={imageSrc}
				alt="Lightbox view"
				class="lightbox-image"
				style="transform: translate({panX}px, {panY}px) scale({zoom})"
				draggable="false"
			/>
		</div>
		<div class="lightbox-controls">
			<button type="button" class="lightbox-btn" onclick={zoomOut} aria-label="Zoom out">
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"><line x1="5" y1="12" x2="19" y2="12" /></svg
				>
			</button>
			<span class="zoom-label">{zoomPercent}</span>
			<button type="button" class="lightbox-btn" onclick={zoomIn} aria-label="Zoom in">
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					><line x1="12" y1="5" x2="12" y2="19" /><line x1="5" y1="12" x2="19" y2="12" /></svg
				>
			</button>
			<button type="button" class="lightbox-btn" onclick={resetZoom} aria-label="Reset zoom">
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					><path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" /><path d="M3 3v5h5" /></svg
				>
			</button>
			<div class="lightbox-separator"></div>
			<button
				type="button"
				class="lightbox-btn"
				onclick={closeLightbox}
				data-initial-focus
				aria-label="Close lightbox"
			>
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					><line x1="18" y1="6" x2="6" y2="18" /><line x1="6" y1="6" x2="18" y2="18" /></svg
				>
			</button>
		</div>
	</div>
{/if}

<style>
	.image-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.image-header {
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

	.header-left {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		min-width: 0;
	}

	.image-label {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.image-meta {
		color: var(--color-text-disabled);
		font-weight: var(--font-weight-normal);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.header-actions {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		flex-shrink: 0;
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

	.image-content {
		flex: 1;
		overflow: auto;
		display: flex;
		align-items: center;
		justify-content: center;
		padding: var(--space-4);
		position: relative;
	}

	.lightbox-trigger {
		display: flex;
		max-width: 100%;
		max-height: 100%;
		align-items: center;
		justify-content: center;
		cursor: zoom-in;
		background: none;
		border: none;
		padding: 0;
	}

	.lightbox-trigger:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}
	.main-image {
		max-width: 100%;
		max-height: 100%;
		object-fit: contain;
		cursor: zoom-in;
		border-radius: var(--radius-sm);
		opacity: 0;
		transition: opacity var(--duration-normal) var(--ease-out);
	}

	.main-image.loaded {
		opacity: 1;
	}

	.shimmer-container {
		width: 200px;
		height: 200px;
	}

	.shimmer {
		width: 100%;
		height: 100%;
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
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-2);
		color: var(--color-text-tertiary);
	}

	.error-container p {
		margin: 0;
		font-size: var(--font-size-sm);
	}

	.streaming-overlay {
		position: absolute;
		bottom: var(--space-3);
		right: var(--space-3);
	}

	.streaming-cursor {
		display: inline-block;
		width: 2px;
		height: 1em;
		background: var(--color-accent-base);
		vertical-align: text-bottom;
		animation: blink 1s step-end infinite;
	}

	/* Lightbox */
	.lightbox-overlay {
		position: fixed;
		inset: 0;
		z-index: var(--z-modal);
		background: oklch(0.1 0 0 / 0.9);
		display: flex;
		flex-direction: column;
	}

	.lightbox-viewport {
		flex: 1;
		overflow: hidden;
		display: flex;
		align-items: center;
		justify-content: center;
		cursor: grab;
		touch-action: none;
	}

	.lightbox-viewport:active {
		cursor: grabbing;
	}

	.lightbox-image {
		max-width: none;
		max-height: none;
		transform-origin: center center;
		pointer-events: none;
		user-select: none;
	}

	.lightbox-controls {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-1);
		padding: var(--space-2) var(--space-3);
		background: oklch(0.15 0 0 / 0.85);
		backdrop-filter: blur(8px);
	}

	.lightbox-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 32px;
		height: 32px;
		padding: 0;
		border: none;
		background: none;
		color: oklch(0.85 0 0);
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.lightbox-btn:hover {
		background: oklch(1 0 0 / 0.1);
		color: oklch(1 0 0);
	}

	.lightbox-btn:focus-visible {
		outline: 2px solid oklch(0.7 0.15 250);
		outline-offset: 2px;
	}

	.zoom-label {
		min-width: 48px;
		text-align: center;
		color: oklch(0.7 0 0);
		font-size: var(--font-size-xs);
		font-family: var(--font-mono);
	}

	.lightbox-separator {
		width: 1px;
		height: 16px;
		background: oklch(1 0 0 / 0.15);
		margin: 0 var(--space-1);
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
