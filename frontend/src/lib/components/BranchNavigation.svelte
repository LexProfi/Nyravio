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
		currentIndex,
		totalCount,
		onprevious,
		onnext
	}: {
		currentIndex: number;
		totalCount: number;
		onprevious: () => void;
		onnext: () => void;
	} = $props();

	const hasPrevious = $derived(currentIndex > 0);
	const hasNext = $derived(currentIndex < totalCount - 1);
</script>

{#if totalCount > 1}
	<nav class="branch-nav" aria-label="Alternative responses">
		<button
			type="button"
			class="branch-btn"
			disabled={!hasPrevious}
			onclick={onprevious}
			aria-label="Previous response"
		>
			<svg
				width="12"
				height="12"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2.5"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<path d="m15 18-6-6 6-6" />
			</svg>
		</button>
		<span class="branch-counter" aria-live="polite">
			{currentIndex + 1} / {totalCount}
		</span>
		<button
			type="button"
			class="branch-btn"
			disabled={!hasNext}
			onclick={onnext}
			aria-label="Next response"
		>
			<svg
				width="12"
				height="12"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2.5"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<path d="m9 18 6-6-6-6" />
			</svg>
		</button>
	</nav>
{/if}

<style>
	.branch-nav {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
	}

	.branch-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 20px;
		height: 20px;
		padding: 0;
		border: none;
		border-radius: var(--radius-sm);
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			background var(--duration-fast) var(--ease-out);
	}

	.branch-btn:hover:not(:disabled) {
		color: var(--color-text-primary);
		background: var(--color-bg-hover);
	}

	.branch-btn:disabled {
		color: var(--color-text-disabled);
		cursor: default;
	}

	.branch-counter {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		min-width: 2.5em;
		text-align: center;
		user-select: none;
		font-variant-numeric: tabular-nums;
	}

	@media (prefers-reduced-motion: reduce) {
		.branch-btn {
			transition: none;
		}
	}
</style>
