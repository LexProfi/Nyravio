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

	let { source, expanded = $bindable() }: { source: WebSource; expanded?: boolean } = $props();

	const snippet = $derived(
		source.content.length > 200 && !expanded ? source.content.slice(0, 200) + '...' : source.content
	);
</script>

<div class="source-card">
	<div class="source-header">
		<span class="source-index">{source.index}</span>
		<svg
			class="source-icon"
			width="16"
			height="16"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			aria-hidden="true"
		>
			<circle cx="12" cy="12" r="10" />
			<line x1="2" y1="12" x2="22" y2="12" />
			<path
				d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z"
			/>
		</svg>
		<div class="source-info">
			<div class="source-title-row">
				<!-- eslint-disable svelte/no-navigation-without-resolve -- External URL, not SvelteKit route -->
				<a href={source.url} class="source-title" target="_blank" rel="noopener noreferrer">
					{source.title}
				</a>
				<!-- eslint-enable svelte/no-navigation-without-resolve -->
				<span class="source-type-badge">Web</span>
			</div>
			<span class="source-domain">{source.domain}</span>
		</div>
	</div>
	{#if source.content}
		<p class="source-snippet">
			{snippet}
			{#if source.content.length > 200}
				<button type="button" class="expand-btn" onclick={() => (expanded = !expanded)}>
					{expanded ? 'Show less' : 'Show more'}
				</button>
			{/if}
		</p>
	{/if}
</div>

<style>
	.source-card {
		padding: var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-bg-secondary);
		transition: border-color var(--duration-fast) var(--ease-out);
	}

	.source-card:hover {
		border-color: var(--color-border-hover);
	}

	.source-header {
		display: flex;
		align-items: flex-start;
		gap: var(--space-2);
	}

	.source-index {
		display: flex;
		align-items: center;
		justify-content: center;
		min-width: 20px;
		height: 20px;
		border-radius: var(--radius-full);
		background: var(--color-accent-subtle);
		color: var(--color-accent-default);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		flex-shrink: 0;
	}

	.source-icon {
		flex-shrink: 0;
		margin-top: 2px;
		border-radius: 2px;
	}

	.source-info {
		display: flex;
		flex-direction: column;
		gap: 2px;
		min-width: 0;
	}

	.source-title-row {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		min-width: 0;
	}

	.source-type-badge {
		font-size: 0.625rem;
		font-weight: 500;
		padding: 1px 5px;
		border-radius: var(--radius-full);
		background: oklch(0.92 0.04 250);
		color: oklch(0.35 0.08 250);
		flex-shrink: 0;
		white-space: nowrap;
	}

	:global(:root.dark) .source-type-badge {
		background: oklch(0.28 0.04 250);
		color: oklch(0.78 0.06 250);
	}

	.source-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-accent-default);
		text-decoration: none;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.source-title:hover {
		text-decoration: underline;
	}

	.source-domain {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.source-snippet {
		margin: var(--space-2) 0 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		line-height: 1.5;
	}

	.expand-btn {
		display: inline;
		border: none;
		background: none;
		padding: 0;
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-accent-default);
		cursor: pointer;
		margin-left: var(--space-1);
	}

	.expand-btn:hover {
		text-decoration: underline;
	}

	@media (prefers-reduced-motion: reduce) {
		.source-card {
			transition: none;
		}
	}
</style>
