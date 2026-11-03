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
	import { slide } from 'svelte/transition';
	import { resolve } from '$app/paths';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { SCOPE_LABELS, type CorpusScope, type KnowledgeSource } from '#lib/corpus/types.ts';

	let {
		sources,
		loading = false
	}: {
		sources: KnowledgeSource[];
		loading?: boolean;
	} = $props();

	let expanded = $state(false);

	const slideDuration = $derived(reducedMotionStore.active ? 0 : 150);

	const label = $derived(
		sources.length === 1 ? '1 knowledge source' : `${sources.length} knowledge sources`
	);

	function scopeClass(scope: CorpusScope): string {
		if (scope === 'TENANT_SHARED') return 'scope-shared';
		if (scope === 'PROJECT_PRIVATE') return 'scope-project';
		return 'scope-personal';
	}
</script>

{#if loading || sources.length > 0}
	<div class="knowledge-bar">
		<button
			type="button"
			class="knowledge-bar-toggle"
			onclick={() => (expanded = !expanded)}
			aria-expanded={expanded}
			aria-controls="knowledge-sources-list"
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
				<path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20" />
				<path d="M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z" />
			</svg>
			{#if loading}
				<span class="knowledge-bar-label loading-text">Loading sources…</span>
			{:else}
				<span class="knowledge-bar-label">{label}</span>
			{/if}
			<svg
				class="chevron"
				class:chevron-open={expanded}
				width="12"
				height="12"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				aria-hidden="true"
			>
				<polyline points="6 9 12 15 18 9" />
			</svg>
		</button>
		{#if expanded && !loading}
			<div
				id="knowledge-sources-list"
				class="knowledge-bar-list"
				transition:slide={{ duration: slideDuration }}
			>
				{#each sources as source (source.id)}
					<a
						href={resolve('/(app)/collections/[id]', { id: source.id })}
						class="knowledge-source-chip"
					>
						<span class="scope-dot {scopeClass(source.scope)}"></span>
						<span class="source-name">{source.name}</span>
						<span class="scope-label">{SCOPE_LABELS[source.scope]}</span>
					</a>
				{/each}
			</div>
		{/if}
	</div>
{/if}

<style>
	.knowledge-bar {
		border-bottom: 1px solid var(--color-border-subtle);
		background: var(--color-surface-elevated);
	}

	.knowledge-bar-toggle {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		width: 100%;
		padding: var(--space-1_5) var(--space-3);
		border: none;
		background: transparent;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-xs);
		font-family: inherit;
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.knowledge-bar-toggle:hover {
		color: var(--color-text-secondary);
		background: var(--color-state-hover-bg);
	}

	.knowledge-bar-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.knowledge-bar-label {
		flex: 1;
		text-align: left;
	}

	.loading-text {
		color: var(--color-text-disabled);
	}

	.chevron {
		flex-shrink: 0;
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.chevron-open {
		transform: rotate(180deg);
	}

	.knowledge-bar-list {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1_5);
		padding: 0 var(--space-3) var(--space-2);
	}

	.knowledge-source-chip {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1) var(--space-2);
		border-radius: var(--radius-full);
		background: var(--color-surface-sunken);
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		text-decoration: none;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.knowledge-source-chip:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.knowledge-source-chip:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}

	.scope-dot {
		width: 6px;
		height: 6px;
		border-radius: var(--radius-full);
		flex-shrink: 0;
	}

	.scope-dot.scope-shared {
		background: var(--color-feedback-success-fg, #16a34a);
	}

	.scope-dot.scope-personal {
		background: var(--color-accent-base);
	}

	.scope-dot.scope-project {
		background: var(--color-feedback-warning-fg);
	}

	.source-name {
		max-width: 180px;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.scope-label {
		color: var(--color-text-tertiary);
		font-size: var(--font-size-xs);
	}

	@media (prefers-reduced-motion: reduce) {
		.knowledge-bar-toggle,
		.knowledge-source-chip,
		.chevron {
			transition: none;
		}
	}
</style>
