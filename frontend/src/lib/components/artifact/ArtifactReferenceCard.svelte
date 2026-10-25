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
	let {
		artifact,
		onclick
	}: {
		artifact: { artifactId: string; type: string; title: string | null; version: number };
		onclick: () => void;
	} = $props();
</script>

<button type="button" class="artifact-ref-card" {onclick}>
	<span class="ref-icon" aria-hidden="true">
		{#if artifact.type === 'code'}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
			>
				<polyline points="16 18 22 12 16 6" />
				<polyline points="8 6 2 12 8 18" />
			</svg>
		{:else if artifact.type === 'document' || artifact.type === 'formatted_document' || artifact.type === 'rich_document'}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
			>
				<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
				<polyline points="14 2 14 8 20 8" />
				<line x1="16" y1="13" x2="8" y2="13" />
				<line x1="16" y1="17" x2="8" y2="17" />
				<polyline points="10 9 9 9 8 9" />
			</svg>
		{:else if artifact.type === 'data_table'}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
			>
				<rect x="3" y="3" width="18" height="18" rx="2" />
				<line x1="3" y1="9" x2="21" y2="9" />
				<line x1="3" y1="15" x2="21" y2="15" />
				<line x1="9" y1="3" x2="9" y2="21" />
			</svg>
		{:else if artifact.type === 'image'}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
			>
				<rect x="3" y="3" width="18" height="18" rx="2" />
				<circle cx="8.5" cy="8.5" r="1.5" />
				<polyline points="21 15 16 10 5 21" />
			</svg>
		{:else if artifact.type === 'diagram'}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
			>
				<rect x="3" y="3" width="6" height="4" rx="1" />
				<rect x="15" y="3" width="6" height="4" rx="1" />
				<rect x="9" y="17" width="6" height="4" rx="1" />
				<line x1="6" y1="7" x2="6" y2="12" />
				<line x1="18" y1="7" x2="18" y2="12" />
				<line x1="6" y1="12" x2="18" y2="12" />
				<line x1="12" y1="12" x2="12" y2="17" />
			</svg>
		{:else if artifact.type === 'vector_graphic'}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
			>
				<polygon points="12 2 2 7 12 12 22 7 12 2" />
				<polyline points="2 17 12 22 22 17" />
				<polyline points="2 12 12 17 22 12" />
			</svg>
		{:else if artifact.type === 'chart'}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
			>
				<line x1="18" y1="20" x2="18" y2="10" />
				<line x1="12" y1="20" x2="12" y2="4" />
				<line x1="6" y1="20" x2="6" y2="14" />
			</svg>
		{:else if artifact.type === 'spreadsheet'}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
			>
				<rect x="3" y="3" width="18" height="18" rx="2" />
				<line x1="3" y1="9" x2="21" y2="9" />
				<line x1="3" y1="15" x2="21" y2="15" />
				<line x1="9" y1="3" x2="9" y2="21" />
				<line x1="15" y1="3" x2="15" y2="21" />
			</svg>
		{:else if artifact.type === 'interactive_component'}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
			>
				<rect x="2" y="3" width="20" height="14" rx="2" />
				<line x1="8" y1="21" x2="16" y2="21" />
				<line x1="12" y1="17" x2="12" y2="21" />
			</svg>
		{:else}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
			>
				<path
					d="M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16z"
				/>
			</svg>
		{/if}
	</span>
	<span class="ref-title">{artifact.title ?? 'Untitled artifact'}</span>
	<span class="ref-version">v{artifact.version}</span>
</button>

<style>
	.artifact-ref-card {
		display: inline-flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-1_5) var(--space-3);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		cursor: pointer;
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
		max-width: 100%;
	}

	.artifact-ref-card:hover {
		border-color: var(--color-border-default);
		background: var(--color-state-hover-bg);
	}

	.artifact-ref-card:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.ref-icon {
		flex-shrink: 0;
		color: var(--color-text-secondary);
	}

	.ref-title {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		min-width: 0;
		font-weight: var(--font-weight-medium);
	}

	.ref-version {
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		padding: var(--space-0_5) var(--space-1_5);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-full);
	}

	@media (max-width: 767px) {
		.artifact-ref-card {
			display: flex;
			width: 100%;
			min-height: 44px;
		}
	}
</style>
