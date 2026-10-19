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

	let {
		visible = false,
		unreadCount = 0,
		onclick
	}: {
		visible: boolean;
		unreadCount?: number;
		onclick: () => void;
	} = $props();

	const reducedMotion = $derived(
		typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
	);

	const label = $derived.by(() => {
		if (unreadCount <= 0) return null;
		if (unreadCount === 1) return '1 new message';
		return `${unreadCount} new messages`;
	});
</script>

{#if visible}
	<button
		type="button"
		class="scroll-pill"
		class:has-label={!!label}
		{onclick}
		aria-label={label ?? 'Scroll to bottom'}
		in:fly={{ y: 8, duration: reducedMotion ? 0 : 100 }}
	>
		{#if label}
			<span class="pill-label">{label}</span>
		{/if}
		<svg
			width="16"
			height="16"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			aria-hidden="true"
		>
			<polyline points="6 9 12 15 18 9" />
		</svg>
	</button>
{/if}

<style>
	.scroll-pill {
		position: absolute;
		bottom: var(--space-4);
		left: 50%;
		transform: translateX(-50%);
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-1);
		min-width: var(--space-10);
		height: var(--space-10);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-full);
		background: var(--color-surface-elevated);
		color: var(--color-text-secondary);
		cursor: pointer;
		box-shadow: var(--shadow-md);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
		z-index: 10;
	}

	.scroll-pill.has-label {
		padding: 0 var(--space-3);
	}

	.pill-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		white-space: nowrap;
	}

	.scroll-pill:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.scroll-pill:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.scroll-pill {
			transition: none;
		}
	}
</style>
