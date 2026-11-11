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
	import { fly } from 'svelte/transition';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';

	let {
		suggestions,
		onselect,
		ondismiss
	}: {
		suggestions: string[];
		onselect: (text: string) => void;
		ondismiss: () => void;
	} = $props();

	function chipsTransition(node: Element) {
		if (reducedMotionStore.active) return { duration: 0 };
		return fly(node, { y: 12, duration: 200 });
	}
</script>

{#if suggestions.length > 0}
	<div
		class="suggestion-chips"
		role="group"
		aria-label="Suggested follow-up questions"
		transition:chipsTransition
	>
		<div class="sr-only" role="status" aria-live="polite" aria-atomic="true">
			{suggestions.length} follow-up suggestion{suggestions.length !== 1 ? 's' : ''} available
		</div>
		{#each suggestions as suggestion, i (i)}
			<button
				type="button"
				class="suggestion-chip"
				title={suggestion}
				onclick={() => onselect(suggestion)}
			>
				{suggestion}
			</button>
		{/each}
		<button type="button" class="dismiss-btn" onclick={ondismiss} aria-label="Dismiss suggestions">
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
				<line x1="18" y1="6" x2="6" y2="18" />
				<line x1="6" y1="6" x2="18" y2="18" />
			</svg>
		</button>
	</div>
{/if}

<style>
	.suggestion-chips {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-2);
		max-width: 100%;
		min-width: 0;
		padding: 0 0 var(--space-2);
		align-items: center;
	}

	.suggestion-chip {
		display: inline-flex;
		align-items: center;
		max-width: 280px;
		padding: var(--space-1_5) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-full);
		background: transparent;
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-tight);
		cursor: pointer;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.suggestion-chip:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
		border-color: var(--color-border-strong);
	}

	.suggestion-chip:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.dismiss-btn {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		width: 32px;
		height: 32px;
		padding: 0;
		border: none;
		border-radius: var(--radius-full);
		background: transparent;
		color: var(--color-text-tertiary);
		cursor: pointer;
		flex-shrink: 0;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.dismiss-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-secondary);
	}

	.dismiss-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.sr-only {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		margin: -1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border: 0;
	}

	@media (pointer: coarse) {
		.dismiss-btn {
			width: var(--space-11);
			height: var(--space-11);
		}
		.suggestion-chip {
			min-height: var(--space-10);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.suggestion-chip,
		.dismiss-btn {
			transition: none;
		}
	}
</style>
