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
	import { formatFileSize, getFileTypeIcon } from '#lib/upload/types.ts';
	import type { FileAttachment } from '#lib/upload/types.ts';

	let {
		attachment,
		onremove,
		onretry
	}: {
		attachment: FileAttachment;
		onremove: (localId: string) => void;
		onretry?: (localId: string) => void;
	} = $props();

	const truncatedName = $derived.by(() => {
		if (attachment.name.length <= 24) return attachment.name;
		const dotIndex = attachment.name.lastIndexOf('.');
		if (dotIndex > 0 && dotIndex < attachment.name.length - 1) {
			const ext = attachment.name.slice(dotIndex);
			const maxBase = 24 - ext.length - 1;
			if (maxBase > 3) {
				return attachment.name.slice(0, maxBase) + '…' + ext;
			}
		}
		return attachment.name.slice(0, 23) + '…';
	});

	const iconType = $derived(getFileTypeIcon(attachment.contentType));
	const sizeLabel = $derived(formatFileSize(attachment.size));
	const isUploading = $derived(attachment.state === 'pending' || attachment.state === 'uploading');
	const isFailed = $derived(attachment.state === 'failed');

	const removeLabel = $derived(
		isUploading ? `Cancel upload of ${attachment.name}` : `Remove ${attachment.name}`
	);
</script>

<div class="file-chip" class:failed={isFailed} role="listitem">
	<div class="chip-icon" aria-hidden="true">
		{#if iconType === 'pdf'}
			<svg
				width="16"
				height="16"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
			>
				<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
				<polyline points="14 2 14 8 20 8" />
				<line x1="16" y1="13" x2="8" y2="13" />
				<line x1="16" y1="17" x2="8" y2="17" />
			</svg>
		{:else if iconType === 'image'}
			<svg
				width="16"
				height="16"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
			>
				<rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
				<circle cx="8.5" cy="8.5" r="1.5" />
				<polyline points="21 15 16 10 5 21" />
			</svg>
		{:else if iconType === 'audio'}
			<svg
				width="16"
				height="16"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
			>
				<path d="M9 18V5l12-2v13" />
				<circle cx="6" cy="18" r="3" />
				<circle cx="18" cy="16" r="3" />
			</svg>
		{:else if iconType === 'code'}
			<svg
				width="16"
				height="16"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
			>
				<polyline points="16 18 22 12 16 6" />
				<polyline points="8 6 2 12 8 18" />
			</svg>
		{:else}
			<svg
				width="16"
				height="16"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
			>
				<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
				<polyline points="14 2 14 8 20 8" />
			</svg>
		{/if}
	</div>

	<div class="chip-info">
		<span class="chip-name" title={attachment.name}>{truncatedName}</span>
		<span class="chip-meta">
			{#if isFailed}
				<span class="chip-error">{attachment.error ?? 'Upload failed'}</span>
			{:else if isUploading}
				{Math.round(attachment.progress)}%
			{:else}
				{sizeLabel}
			{/if}
		</span>
	</div>

	{#if isUploading}
		<div class="chip-progress" style="width: {attachment.progress}%" aria-hidden="true"></div>
	{/if}

	<div class="chip-actions">
		{#if isFailed && onretry}
			<button
				type="button"
				class="chip-action-btn"
				onclick={() => onretry?.(attachment.localId)}
				aria-label="Retry upload of {attachment.name}"
			>
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					aria-hidden="true"
				>
					<polyline points="23 4 23 10 17 10" />
					<path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10" />
				</svg>
			</button>
		{/if}
		<button
			type="button"
			class="chip-action-btn"
			onclick={() => onremove(attachment.localId)}
			aria-label={removeLabel}
		>
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				aria-hidden="true"
			>
				<line x1="18" y1="6" x2="6" y2="18" />
				<line x1="6" y1="6" x2="18" y2="18" />
			</svg>
		</button>
	</div>
</div>

<style>
	.file-chip {
		position: relative;
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-1_5) var(--space-2_5);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		min-width: 0;
		max-width: 220px;
		overflow: hidden;
		flex-shrink: 0;
	}

	.file-chip.failed {
		border-color: var(--color-feedback-error);
	}

	.chip-icon {
		flex-shrink: 0;
		color: var(--color-text-secondary);
		display: flex;
	}

	.chip-info {
		display: flex;
		flex-direction: column;
		min-width: 0;
		gap: var(--space-0_5);
	}

	.chip-name {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.chip-meta {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.chip-error {
		color: var(--color-feedback-error);
	}

	.chip-progress {
		position: absolute;
		bottom: 0;
		left: 0;
		height: 2px;
		background: var(--color-accent-base);
		transition: width 150ms linear;
	}

	.chip-actions {
		display: flex;
		align-items: center;
		gap: var(--space-0_5);
		flex-shrink: 0;
		margin-left: auto;
	}

	.chip-action-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 24px;
		height: 24px;
		border: none;
		border-radius: var(--radius-sm);
		background: transparent;
		color: var(--color-text-tertiary);
		cursor: pointer;
		padding: 0;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.chip-action-btn:hover {
		color: var(--color-text-primary);
		background: var(--color-surface-sunken);
	}

	.chip-action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}
</style>
