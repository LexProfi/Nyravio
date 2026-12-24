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
	import ConversationActivity from './ConversationActivity.svelte';
	import type { ConversationActivity as Activity } from '#lib/chat/store.svelte.ts';
	import { slide } from 'svelte/transition';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import type { Snippet } from 'svelte';

	let {
		label,
		activity = null,
		count,
		children
	}: {
		label: string;
		activity?: Activity;
		count: number;
		children?: Snippet;
	} = $props();

	let collapsed = $state(false);
	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);

	function toggle() {
		collapsed = !collapsed;
	}

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Enter' || e.key === ' ') {
			e.preventDefault();
			toggle();
		}
	}
</script>

<div class="conversation-group">
	<button
		class="group-header"
		onclick={toggle}
		onkeydown={handleKeydown}
		aria-expanded={!collapsed}
		type="button"
	>
		<svg
			class="chevron"
			class:collapsed
			width="12"
			height="12"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<path d="m6 9 6 6 6-6" />
		</svg>
		<span class="group-label">{label}</span>
		<span class="group-count">{count}</span>
		{#if collapsed}<ConversationActivity state={activity} />{/if}
	</button>

	{#if !collapsed && children}
		<div class="group-content" role="list" transition:slide={{ duration: transitionDuration }}>
			{@render children()}
		</div>
	{/if}
</div>

<style>
	.conversation-group {
		display: flex;
		flex-direction: column;
	}

	.group-header {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1_5) var(--space-3);
		border: none;
		background: none;
		cursor: pointer;
		width: 100%;
		font-family: var(--font-sans);
		position: sticky;
		top: 0;
		z-index: 1;
		background-color: var(--color-surface);
	}

	.group-header:hover {
		background-color: var(--color-state-hover-bg);
	}

	.group-header:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.chevron {
		flex-shrink: 0;
		color: var(--color-text-disabled);
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.chevron.collapsed {
		transform: rotate(-90deg);
	}

	.group-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wider);
	}

	.group-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
		margin-left: auto;
	}

	.group-content {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	@media (prefers-reduced-motion: reduce) {
		.chevron {
			transition: none;
		}
	}
</style>
