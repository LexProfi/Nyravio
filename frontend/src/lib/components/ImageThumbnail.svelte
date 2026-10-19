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
	import type { FileAttachment } from '#lib/upload/types.ts';

	let {
		attachment,
		onremove
	}: {
		attachment: FileAttachment;
		onremove: (localId: string) => void;
	} = $props();

	const isUploading = $derived(attachment.state === 'pending' || attachment.state === 'uploading');
	const isFailed = $derived(attachment.state === 'failed');
</script>

<div class="thumbnail-container" class:failed={isFailed} role="listitem">
	{#if attachment.thumbnailUrl}
		<img src={attachment.thumbnailUrl} alt={attachment.name} class="thumbnail-image" />
	{/if}

	{#if isUploading}
		<div class="thumbnail-overlay">
			<span class="thumbnail-progress">{Math.round(attachment.progress)}%</span>
		</div>
	{/if}

	{#if isFailed}
		<div class="thumbnail-overlay failed-overlay">
			<svg
				width="16"
				height="16"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				aria-hidden="true"
			>
				<circle cx="12" cy="12" r="10" />
				<line x1="15" y1="9" x2="9" y2="15" />
				<line x1="9" y1="9" x2="15" y2="15" />
			</svg>
		</div>
	{/if}

	<button
		type="button"
		class="thumbnail-remove"
		onclick={() => onremove(attachment.localId)}
		aria-label="Remove {attachment.name}"
	>
		<svg
			width="12"
			height="12"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2.5"
			aria-hidden="true"
		>
			<line x1="18" y1="6" x2="6" y2="18" />
			<line x1="6" y1="6" x2="18" y2="18" />
		</svg>
	</button>
</div>

<style>
	.thumbnail-container {
		position: relative;
		flex-shrink: 0;
		width: 80px;
		height: 80px;
		border-radius: var(--radius-md);
		overflow: hidden;
		border: 1px solid var(--color-border-subtle);
		background: var(--color-surface-sunken);
	}

	.thumbnail-container.failed {
		border-color: var(--color-feedback-error);
	}

	.thumbnail-image {
		width: 100%;
		height: 100%;
		object-fit: cover;
	}

	.thumbnail-overlay {
		position: absolute;
		inset: 0;
		display: flex;
		align-items: center;
		justify-content: center;
		background: oklch(0 0 0 / 0.5);
	}

	.failed-overlay {
		color: var(--color-feedback-error);
	}

	.thumbnail-progress {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: white;
	}

	.thumbnail-remove {
		position: absolute;
		top: var(--space-1);
		right: var(--space-1);
		display: flex;
		align-items: center;
		justify-content: center;
		width: 20px;
		height: 20px;
		border: none;
		border-radius: var(--radius-full);
		background: oklch(0 0 0 / 0.6);
		color: white;
		cursor: pointer;
		padding: 0;
		opacity: 0;
		transition: opacity var(--duration-fast) var(--ease-out);
	}

	.thumbnail-container:hover .thumbnail-remove,
	.thumbnail-remove:focus-visible {
		opacity: 1;
	}

	.thumbnail-remove:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}

	@media (hover: none) {
		.thumbnail-remove {
			opacity: 1;
			width: 28px;
			height: 28px;
		}
	}
</style>
