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
	import GenerationMask from './GenerationMask.svelte';
	import { api, fetchImageUrl } from '#lib/api/client.ts';
	import type { GeneratedImageInfo } from '#lib/imagegen/types.ts';

	let {
		images,
		onregenerate = undefined,
		oneditregenerate = undefined
	}: {
		images: GeneratedImageInfo[];
		onregenerate?: (prompt: string) => void;
		oneditregenerate?: (prompt: string) => void;
	} = $props();

	let blobUrls = $state<Record<string, string>>({});
	let loadErrors = $state<Set<string>>(new Set());
	let lightboxIndex = $state<number | null>(null);
	let zoom = $state(1);
	let panX = $state(0);
	let panY = $state(0);
	let panning = $state(false);
	let panStartX: number = 0;
	let panStartY: number = 0;
	let panOriginX: number = 0;
	let panOriginY: number = 0;

	const isGallery = $derived(images.length > 1);
	const lightboxImage = $derived(lightboxIndex !== null ? images[lightboxIndex] : null);
	const lightboxSrc = $derived(lightboxImage ? blobUrls[lightboxImage.imageId] : null);

	const prompt = $derived.by(() => {
		const first = images[0];
		return first?.revisedPrompt ?? '';
	});

	$effect(() => {
		const currentImages = images;
		const urls: Record<string, string> = {};
		let cancelled = false;

		blobUrls = {};
		loadErrors = new Set();
		lightboxIndex = null;
		for (const img of currentImages) {
			fetchImageUrl(img.imageId)
				.then(async (blobUrl) => {
					if (cancelled) {
						URL.revokeObjectURL(blobUrl);
						return;
					}
					urls[img.imageId] = blobUrl;
					const preview = new Image();
					preview.src = blobUrl;
					if (preview.decode) await preview.decode();
					if (!cancelled) blobUrls = { ...blobUrls, [img.imageId]: blobUrl };
				})
				.catch(() => {
					if (!cancelled) loadErrors = new Set([...loadErrors, img.imageId]);
				});
		}
		return () => {
			cancelled = true;
			for (const url of Object.values(urls)) URL.revokeObjectURL(url);
		};
	});
	const waiting = $derived(
		!images.length || images.some((i) => !blobUrls[i.imageId] && !loadErrors.has(i.imageId))
	);

	function openLightbox(index: number) {
		lightboxIndex = index;
		zoom = 1;
		panX = 0;
		panY = 0;
	}

	function closeLightbox() {
		lightboxIndex = null;
	}

	function handleLightboxKeydown(e: KeyboardEvent) {
		if (e.key === 'ArrowRight' && lightboxIndex !== null && lightboxIndex < images.length - 1) {
			lightboxIndex++;
		}
		if (e.key === 'ArrowLeft' && lightboxIndex !== null && lightboxIndex > 0) {
			lightboxIndex--;
		}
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

	let deleting = $state(false);
	let deleteError = $state(false);

	async function removeImage(id: string) {
		if (deleting || !window.confirm('Delete this image permanently? The conversation will remain.'))
			return;
		deleting = true;
		deleteError = false;
		try {
			await api.delete<void>('/api/images/' + encodeURIComponent(id));
			if (blobUrls[id]) URL.revokeObjectURL(blobUrls[id]);
			delete blobUrls[id];
			loadErrors = new Set([...loadErrors, id]);
		} catch {
			deleteError = true;
		} finally {
			deleting = false;
		}
	}

	function downloadImage(img: GeneratedImageInfo) {
		const src = blobUrls[img.imageId];
		if (!src) return;
		const a = document.createElement('a');
		a.href = src;
		const ext =
			img.mimeType === 'image/jpeg' ? 'jpg' : img.mimeType === 'image/webp' ? 'webp' : 'png';
		a.download = `generated-image.${ext}`;
		a.click();
	}

	function formatSize(bytes: number): string {
		if (bytes < 1024) return `${bytes} B`;
		if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
		return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
	}

	function handleRegenerate() {
		const originalPrompt = getOriginalPrompt();
		if (originalPrompt && onregenerate) onregenerate(originalPrompt);
	}

	function handleEditRegenerate() {
		const originalPrompt = getOriginalPrompt();
		if (originalPrompt && oneditregenerate) oneditregenerate(originalPrompt);
	}

	function getOriginalPrompt(): string | null {
		const first = images[0];
		return first?.revisedPrompt ?? null;
	}
</script>

<div class="generated-image-block" class:gallery={isGallery}>
	{#if waiting}
		<div class="image-placeholder loading"><GenerationMask label="Generating image" silent /></div>
	{:else}
		<div class="image-gallery" class:multi={isGallery}>
			{#each images as img, i (img.imageId)}
				<div class="image-card">
					{#if loadErrors.has(img.imageId)}
						<div class="image-placeholder error">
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
							<span>Image unavailable</span>
						</div>
					{:else if blobUrls[img.imageId]}
						<button
							type="button"
							class="image-btn"
							onclick={() => openLightbox(i)}
							aria-label="View full size"
						>
							<img
								src={blobUrls[img.imageId]}
								alt={img.revisedPrompt ?? 'Generated image'}
								class="gen-image"
							/>
						</button>
					{/if}
					<div class="image-meta">
						<span class="dimensions">{img.width}&times;{img.height}</span>
						<span class="size">{formatSize(img.byteSize)}</span>
						<button
							type="button"
							class="action-btn"
							onclick={() => downloadImage(img)}
							aria-label="Download image"
							disabled={!blobUrls[img.imageId]}
						>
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
								<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
								<polyline points="7 10 12 15 17 10" />
								<line x1="12" y1="15" x2="12" y2="3" />
							</svg>
						</button>
						{#if blobUrls[img.imageId]}
							<button
								type="button"
								class="action-btn text"
								disabled={deleting}
								onclick={() => removeImage(img.imageId)}>Delete image</button
							>
						{/if}
					</div>
				</div>
			{/each}
		</div>{/if}

	{#if prompt}
		<p class="caption">{prompt}</p>
	{/if}

	{#if deleteError}<small role="alert">Could not delete the image.</small>{/if}
	{#if prompt && (onregenerate || oneditregenerate)}
		<div class="actions">
			{#if onregenerate}
				<button type="button" class="action-btn text" onclick={handleRegenerate}>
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
						<path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" />
						<path d="M3 3v5h5" />
					</svg>
					Regenerate
				</button>
			{/if}
			{#if oneditregenerate}
				<button type="button" class="action-btn text" onclick={handleEditRegenerate}>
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
						<path d="M17 3a2.85 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
						<path d="m15 5 4 4" />
					</svg>
					Edit &amp; regenerate
				</button>
			{/if}
		</div>
	{/if}
</div>

{#if lightboxIndex !== null && lightboxSrc}
	<div
		class="lightbox-overlay"
		use:modalFocus={closeLightbox}
		role="dialog"
		aria-modal="true"
		aria-label="Image lightbox"
		onkeydown={handleLightboxKeydown}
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
				src={lightboxSrc}
				alt={lightboxImage?.revisedPrompt ?? 'Generated image'}
				class="lightbox-image"
				style="transform: translate({panX}px, {panY}px) scale({zoom})"
				draggable="false"
			/>
		</div>
		<div class="lightbox-controls">
			{#if isGallery}
				<button
					type="button"
					class="lightbox-btn"
					onclick={() => {
						if (lightboxIndex !== null && lightboxIndex > 0) lightboxIndex--;
					}}
					disabled={lightboxIndex === 0}
					aria-label="Previous image"
				>
					<svg
						width="16"
						height="16"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"><polyline points="15 18 9 12 15 6" /></svg
					>
				</button>
				<span class="lightbox-counter">{(lightboxIndex ?? 0) + 1}/{images.length}</span>
				<button
					type="button"
					class="lightbox-btn"
					onclick={() => {
						if (lightboxIndex !== null && lightboxIndex < images.length - 1) lightboxIndex++;
					}}
					disabled={lightboxIndex === images.length - 1}
					aria-label="Next image"
				>
					<svg
						width="16"
						height="16"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"><polyline points="9 18 15 12 9 6" /></svg
					>
				</button>
				<div class="lightbox-separator"></div>
			{/if}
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
			<span class="zoom-label">{Math.round(zoom * 100)}%</span>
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
			{#if lightboxImage}
				<button
					type="button"
					class="lightbox-btn"
					onclick={() => {
						if (lightboxImage) downloadImage(lightboxImage);
					}}
					aria-label="Download"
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
						><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" /><polyline
							points="7 10 12 15 17 10"
						/><line x1="12" y1="15" x2="12" y2="3" /></svg
					>
				</button>
			{/if}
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
	.generated-image-block {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.image-gallery {
		display: flex;
		gap: var(--space-2);
	}

	.image-gallery:not(.multi) {
		flex-direction: column;
	}

	.image-gallery.multi {
		overflow-x: auto;
		scroll-snap-type: x mandatory;
		-webkit-overflow-scrolling: touch;
		padding-bottom: var(--space-1);
	}

	.image-card {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		border-radius: var(--radius-md);
		overflow: hidden;
		background: var(--color-surface-sunken);
		border: 1px solid var(--color-border-subtle);
		scroll-snap-align: start;
	}

	.image-gallery.multi .image-card {
		min-width: 240px;
		max-width: 320px;
		flex-shrink: 0;
	}

	.image-btn {
		display: block;
		width: 100%;
		padding: 0;
		border: none;
		background: var(--color-surface);
		cursor: zoom-in;
	}

	.image-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.gen-image {
		display: block;
		width: 100%;
		max-height: 24rem;
		object-fit: contain;
	}

	.image-placeholder {
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: var(--space-1);
		min-height: 12rem;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
	}

	.image-placeholder.error {
		color: var(--color-feedback-error-fg);
	}

	.image-placeholder.loading {
		position: relative;
		overflow: hidden;
	}

	.image-meta {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-1) var(--space-2);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.image-meta .dimensions {
		font-family: var(--font-mono);
	}

	.caption {
		margin: 0;
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		line-height: var(--line-height-relaxed);
		font-style: italic;
	}

	.actions {
		display: flex;
		gap: var(--space-2);
	}

	.action-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-1_5);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.action-btn:hover:not(:disabled) {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.action-btn:disabled {
		opacity: 0.4;
		cursor: default;
	}

	.action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.action-btn.text {
		padding: var(--space-1) var(--space-2);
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

	.lightbox-btn:hover:not(:disabled) {
		background: oklch(1 0 0 / 0.1);
		color: oklch(1 0 0);
	}

	.lightbox-btn:disabled {
		opacity: 0.3;
		cursor: default;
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

	.lightbox-counter {
		min-width: 32px;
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

	@media (prefers-reduced-motion: no-preference) {
		.image-gallery {
			animation: reveal 180ms ease-out;
		}
	}
	@keyframes reveal {
		from {
			opacity: 0.25;
		}
		to {
			opacity: 1;
		}
	}
</style>
