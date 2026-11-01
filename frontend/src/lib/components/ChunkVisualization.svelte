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
	import Spinner from './Spinner.svelte';
	import Button from './Button.svelte';
	import { corpusStore } from '#lib/corpus/store.svelte.ts';
	import type { FileIngestionStatus } from '#lib/corpus/types.ts';

	interface Props {
		corpusId: string;
		fileId: string;
		ingestionStatus: FileIngestionStatus;
	}

	let { corpusId, fileId, ingestionStatus }: Props = $props();

	let isExpanded = $state(false);
	let expandedChunkId: string | null = $state(null);
	let hasLoaded = $state(false);

	let totalChars = $derived(corpusStore.chunks.reduce((sum, c) => sum + c.charLength, 0));

	function toggleExpanded() {
		isExpanded = !isExpanded;
		if (isExpanded && !hasLoaded) {
			hasLoaded = true;
			corpusStore.loadChunks(corpusId, fileId);
		}
	}

	function toggleChunk(chunkId: string) {
		expandedChunkId = expandedChunkId === chunkId ? null : chunkId;
	}

	function handleChunkPageChange(newPage: number) {
		corpusStore.loadChunks(corpusId, fileId, newPage);
		expandedChunkId = null;
	}
</script>

{#if ingestionStatus === 'INDEXED'}
	<div class="chunks-section">
		<button type="button" class="chunks-toggle" onclick={toggleExpanded}>
			<svg
				class="chunks-chevron"
				class:chunks-chevron-open={isExpanded}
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
				<polyline points="9 18 15 12 9 6" />
			</svg>
			<span>Chunks</span>
			{#if corpusStore.chunkTotal > 0}
				<span class="chunks-count">{corpusStore.chunkTotal}</span>
			{/if}
		</button>

		{#if isExpanded}
			{#if corpusStore.isLoadingChunks}
				<div class="chunks-loading">
					<Spinner size="sm" />
				</div>
			{:else if corpusStore.chunks.length === 0}
				<div class="chunks-empty">No chunks available</div>
			{:else}
				<div class="chunks-summary">
					<span>{corpusStore.chunkTotal} chunk{corpusStore.chunkTotal === 1 ? '' : 's'}</span>
					<span class="chunks-summary-sep" aria-hidden="true">&middot;</span>
					<span>{totalChars.toLocaleString()} characters total</span>
				</div>

				<div class="chunks-list">
					{#each corpusStore.chunks as chunk (chunk.id)}
						<div class="chunk-item">
							<button
								type="button"
								class="chunk-header"
								class:chunk-header-expanded={expandedChunkId === chunk.id}
								onclick={() => toggleChunk(chunk.id)}
								aria-expanded={expandedChunkId === chunk.id}
							>
								<span class="chunk-index">#{chunk.chunkIndex + 1}</span>
								<span class="chunk-chars">{chunk.charLength} chars</span>
								<span class="chunk-preview">
									{chunk.textContent.slice(0, 120)}{chunk.textContent.length > 120 ? '...' : ''}
								</span>
							</button>
							{#if expandedChunkId === chunk.id}
								<pre class="chunk-full-text">{chunk.textContent}</pre>
							{/if}
						</div>
					{/each}
				</div>

				{#if corpusStore.chunkTotalPages > 1}
					<div class="chunks-pagination">
						<Button
							variant="ghost"
							size="sm"
							disabled={corpusStore.chunkCurrentPage === 0}
							onclick={() => handleChunkPageChange(corpusStore.chunkCurrentPage - 1)}
						>
							Previous
						</Button>
						<span class="chunks-pagination-info">
							Page {corpusStore.chunkCurrentPage + 1} of {corpusStore.chunkTotalPages}
						</span>
						<Button
							variant="ghost"
							size="sm"
							disabled={corpusStore.chunkCurrentPage >= corpusStore.chunkTotalPages - 1}
							onclick={() => handleChunkPageChange(corpusStore.chunkCurrentPage + 1)}
						>
							Next
						</Button>
					</div>
				{/if}
			{/if}
		{/if}
	</div>
{/if}

<style>
	.chunks-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
		padding-top: var(--space-2);
	}

	.chunks-toggle {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1) 0;
		border: none;
		background: none;
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		cursor: pointer;
		font-family: inherit;
	}

	.chunks-toggle:hover {
		color: var(--color-text-primary);
	}

	.chunks-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
		border-radius: var(--radius-sm);
	}

	.chunks-chevron {
		transition: transform var(--duration-fast) var(--ease-out);
		flex-shrink: 0;
	}

	.chunks-chevron-open {
		transform: rotate(90deg);
	}

	.chunks-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-elevated);
		padding: 0 var(--space-1_5);
		border-radius: var(--radius-full);
		border: 1px solid var(--color-border-subtle);
	}

	.chunks-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-3) 0;
	}

	.chunks-empty {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		padding: var(--space-2) 0;
	}

	.chunks-summary {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.chunks-summary-sep {
		color: var(--color-text-disabled);
	}

	.chunks-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.chunk-item {
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
		overflow: hidden;
	}

	.chunk-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		width: 100%;
		padding: var(--space-1_5) var(--space-2);
		border: none;
		background: var(--color-surface);
		cursor: pointer;
		text-align: left;
		font-family: inherit;
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.chunk-header:hover {
		background: var(--color-state-hover-bg);
	}

	.chunk-header-expanded {
		background: var(--color-accent-subtle-bg);
	}

	.chunk-header:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.chunk-index {
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		flex-shrink: 0;
		min-width: 28px;
	}

	.chunk-chars {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
		white-space: nowrap;
	}

	.chunk-preview {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		color: var(--color-text-tertiary);
	}

	.chunk-full-text {
		margin: 0;
		padding: var(--space-2_5) var(--space-3);
		font-family: var(--font-family-mono, monospace);
		font-size: var(--font-size-xs);
		line-height: var(--leading-relaxed);
		color: var(--color-text-primary);
		background: var(--color-surface-elevated);
		border-top: 1px solid var(--color-border-subtle);
		white-space: pre-wrap;
		word-break: break-word;
		max-height: 300px;
		overflow-y: auto;
	}

	.chunks-pagination {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-2);
		padding: var(--space-2) 0;
	}

	.chunks-pagination-info {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	@media (prefers-reduced-motion: reduce) {
		.chunks-chevron,
		.chunk-header {
			transition: none;
		}
	}
</style>
