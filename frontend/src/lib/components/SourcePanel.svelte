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

	let { sources }: { sources: WebSource[] } = $props();

	let expanded = $state(false);

	const inlineSources = $derived(sources.length <= 3 ? sources : []);
	const collapsedSources = $derived(sources.length > 3 ? sources : []);
	const hasCollapsed = $derived(collapsedSources.length > 0);
</script>

{#if sources.length > 0}
	<div class="source-panel">
		{#if inlineSources.length > 0}
			<div class="source-cards">
				{#each inlineSources as source (source.index)}
					<SourceCard {source} />
				{/each}
			</div>
		{/if}

		{#if hasCollapsed}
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
				<span>Based on {collapsedSources.length} sources</span>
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

			{#if expanded}
				<div class="source-cards">
					{#each collapsedSources as source (source.index)}
						<SourceCard {source} />
					{/each}
				</div>
			{/if}
		{/if}
	</div>
{/if}

<style>
	.source-panel {
		margin-top: var(--space-3);
	}

	.source-cards {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.source-toggle {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		width: 100%;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-bg-secondary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		cursor: pointer;
		margin-bottom: var(--space-2);
		transition:
			background var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.source-toggle:hover {
		background: var(--color-bg-hover);
		border-color: var(--color-border-hover);
	}

	.chevron {
		margin-left: auto;
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.chevron-up {
		transform: rotate(180deg);
	}

	@media (prefers-reduced-motion: reduce) {
		.source-toggle,
		.chevron {
			transition: none;
		}
	}
</style>
