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
	import type { WebSource } from '#lib/chat/types.ts';
	import SourceCard from './SourceCard.svelte';

	let {
		sources,
		messageId = '',
		cited = 0,
		highlightIndex = -1,
		expanded = $bindable(false)
	}: {
		sources: WebSource[];
		messageId?: string;
		cited?: number;
		highlightIndex?: number;
		expanded?: boolean;
	} = $props();

	function anchorId(index: number): string {
		return messageId ? `source-${messageId}-${index}` : `source-${index}`;
	}

	let open = $state<Record<number, boolean>>({});
	function expandAll() {
		open = Object.fromEntries(sources.map((s) => [s.index, true]));
	}
</script>

{#if sources.length > 0}
	<div class="source-panel" role="region" aria-label="Sources">
		<div class="source-panel-header">
			<button
				type="button"
				class="source-toggle"
				onclick={() => (expanded = !expanded)}
				aria-expanded={expanded}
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
					<circle cx="12" cy="12" r="10" />
					<path d="M12 16v-4" />
					<path d="M12 8h.01" />
				</svg>
				<span>{sources.length} web result{sources.length !== 1 ? 's' : ''} · {cited} cited</span>
				<svg
					width="12"
					height="12"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					class="chevron"
					class:chevron-up={expanded}
					aria-hidden="true"
				>
					<path d="m6 9 6 6 6-6" />
				</svg>
			</button>

			{#if expanded && sources.some((s) => s.content.length > 200 && !open[s.index])}
				<button type="button" class="show-all-btn" onclick={expandAll}> Show all </button>
			{/if}
		</div>

		{#if expanded}
			<div class="source-cards">
				{#each sources as source (source.index)}
					<div
						id={anchorId(source.index)}
						class="source-card-wrapper"
						class:highlighted={highlightIndex === source.index}
					>
						<SourceCard {source} bind:expanded={open[source.index]} />
					</div>
				{/each}
			</div>
		{/if}
	</div>
{/if}

<style>
	.source-panel {
		margin-top: var(--space-3);
	}

	.source-panel-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.source-cards {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
		margin-top: var(--space-2);
	}

	.source-toggle {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		flex: 1;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-sunken);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			background var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.source-toggle:hover {
		background: var(--color-state-hover-bg);
		border-color: var(--color-border-focus);
	}

	.source-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.show-all-btn {
		border: none;
		background: none;
		padding: var(--space-1) var(--space-2);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-accent-base);
		cursor: pointer;
		white-space: nowrap;
		flex-shrink: 0;
	}

	.show-all-btn:hover {
		text-decoration: underline;
	}

	.chevron {
		margin-left: auto;
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.chevron-up {
		transform: rotate(180deg);
	}

	.source-card-wrapper {
		scroll-margin-top: var(--space-4);
	}

	.source-card-wrapper.highlighted {
		outline: 2px solid var(--color-accent-base);
		outline-offset: 2px;
		border-radius: var(--radius-md);
		animation: highlight-pulse 1.5s ease-out;
	}

	@keyframes highlight-pulse {
		0% {
			outline-color: var(--color-accent-base);
		}
		100% {
			outline-color: transparent;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.source-toggle,
		.chevron {
			transition: none;
		}
		.source-card-wrapper.highlighted {
			animation: none;
			outline-color: var(--color-accent-base);
		}
	}
</style>
