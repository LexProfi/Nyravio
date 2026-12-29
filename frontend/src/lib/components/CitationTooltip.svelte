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

	let { source, x, y }: { source: WebSource; x: number; y: number } = $props();

	let height = $state(0);
	const snippet = $derived(
		source.content.length > 100 ? source.content.slice(0, 100) + '\u2026' : source.content
	);
</script>

<div
	class="citation-tooltip"
	role="tooltip"
	bind:clientHeight={height}
	style:left="clamp(4px, {x}px, 100vw - 244px)"
	style:top="clamp(4px, {y}px, 100vh - {height + 8}px)"
>
	<div class="tooltip-header">
		<span class="tooltip-badge">Web</span>
		<span class="tooltip-domain">{source.domain}</span>
	</div>
	<div class="tooltip-title">{source.title}</div>
	{#if snippet}
		<div class="tooltip-snippet">{snippet}</div>
	{/if}
</div>

<style>
	.citation-tooltip {
		position: fixed;
		z-index: var(--z-tooltip, 50);
		max-width: min(240px, calc(100vw - 8px));
		overflow-wrap: anywhere;
		max-height: calc(100vh - 8px);
		overflow: hidden;
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-md);
		pointer-events: none;
		animation: tooltip-fade-in var(--duration-fast, 100ms) var(--ease-out);
	}

	@keyframes tooltip-fade-in {
		from {
			opacity: 0;
		}
		to {
			opacity: 1;
		}
	}

	.tooltip-header {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		margin-bottom: var(--space-1);
	}

	.tooltip-badge {
		font-size: 0.625rem;
		font-weight: 500;
		padding: 1px 5px;
		border-radius: var(--radius-full);
		background: oklch(0.92 0.04 250);
		color: oklch(0.35 0.08 250);
	}

	:global(:root.dark) .tooltip-badge {
		background: oklch(0.28 0.04 250);
		color: oklch(0.78 0.06 250);
	}

	.tooltip-domain {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.tooltip-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		line-height: 1.3;
		display: -webkit-box;
		-webkit-line-clamp: 2;
		line-clamp: 2;
		-webkit-box-orient: vertical;
		overflow: hidden;
	}

	.tooltip-snippet {
		margin-top: var(--space-1);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		line-height: 1.4;
	}

	@media (prefers-reduced-motion: reduce) {
		.citation-tooltip {
			animation: none;
		}
	}
</style>
