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
	import type { AttachmentInfo } from '#lib/chat/types.ts';
	import { downloadFile } from '#lib/api/client.ts';
	import { formatFileSize, getFileTypeIcon } from '#lib/upload/types.ts';
	import { toast } from 'svelte-sonner';

	let {
		attachment
	}: {
		attachment: AttachmentInfo;
	} = $props();

	const iconType = $derived(getFileTypeIcon(attachment.contentType));
	const sizeLabel = $derived(formatFileSize(attachment.fileSize));

	let downloading = $state(false);

	async function handleDownload() {
		if (downloading) return;
		downloading = true;
		try {
			await downloadFile(attachment.fileId, attachment.originalFilename);
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Download failed');
		} finally {
			downloading = false;
		}
	}
</script>

<div class="attachment-card">
	<div class="card-icon" aria-hidden="true">
		{#if iconType === 'pdf'}
			<svg
				width="18"
				height="18"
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
				width="18"
				height="18"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
			>
				<rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
				<circle cx="8.5" cy="8.5" r="1.5" />
				<polyline points="21 15 16 10 5 21" />
			</svg>
		{:else}
			<svg
				width="18"
				height="18"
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

	<div class="card-info">
		<span class="card-name" title={attachment.originalFilename}>{attachment.originalFilename}</span>
		<span class="card-size">{sizeLabel}</span>
	</div>

	<button
		type="button"
		class="card-download"
		onclick={handleDownload}
		disabled={downloading}
		aria-label="Download {attachment.originalFilename}"
	>
		<svg
			width="16"
			height="16"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			aria-hidden="true"
		>
			<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
			<polyline points="7 10 12 15 17 10" />
			<line x1="12" y1="15" x2="12" y2="3" />
		</svg>
	</button>
</div>

<style>
	.attachment-card {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-2_5) var(--space-3);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		max-width: 320px;
	}

	.card-icon {
		flex-shrink: 0;
		color: var(--color-text-secondary);
		display: flex;
	}

	.card-info {
		display: flex;
		flex-direction: column;
		min-width: 0;
		gap: var(--space-0_5);
	}

	.card-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.card-size {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.card-download {
		flex-shrink: 0;
		display: flex;
		align-items: center;
		justify-content: center;
		width: 32px;
		height: 32px;
		border: none;
		border-radius: var(--radius-sm);
		background: transparent;
		color: var(--color-text-secondary);
		cursor: pointer;
		margin-left: auto;
		padding: 0;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.card-download:hover:not(:disabled) {
		color: var(--color-accent-emphasis);
		background: var(--color-surface-sunken);
	}

	.card-download:disabled {
		opacity: var(--opacity-disabled);
		cursor: not-allowed;
	}

	.card-download:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}
</style>
