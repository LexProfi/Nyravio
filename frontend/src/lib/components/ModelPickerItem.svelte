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
	import type { ModelInfo } from '#lib/model/types.ts';
	import { parseCapabilities } from '#lib/model/types.ts';
	import CapabilityBadge from './CapabilityBadge.svelte';

	let {
		model,
		active = false,
		focused = false,
		onselect
	}: {
		model: ModelInfo;
		active?: boolean;
		focused?: boolean;
		onselect: () => void;
	} = $props();

	const capabilities = $derived(parseCapabilities(model.capabilities));
</script>

<button
	type="button"
	class="picker-item"
	class:active
	class:focused
	id="model-option-{model.id}"
	role="option"
	aria-selected={active}
	onclick={onselect}
>
	<div class="item-header">
		<span class="item-name">{model.displayName}</span>
		<span class="item-indicators">
			{#if model.pinned}
				<svg
					class="pin-icon"
					width="12"
					height="12"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					role="img"
					aria-label="Pinned"
				>
					<line x1="12" y1="17" x2="12" y2="22" />
					<path
						d="M5 17h14v-1.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V6h1a2 2 0 0 0 0-4H8a2 2 0 0 0 0 4h1v4.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24z"
					/>
				</svg>
			{/if}
			{#if model.defaultModel}
				<span class="default-label">Default</span>
			{/if}
		</span>
	</div>
	{#if model.shortDescription}
		<p class="item-desc">{model.shortDescription}</p>
	{/if}
	{#if capabilities.length > 0}
		<div class="item-badges">
			{#each capabilities as cap (cap)}
				<CapabilityBadge capability={cap} compact />
			{/each}
		</div>
	{/if}
</button>

<style>
	.picker-item {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		width: 100%;
		padding: var(--space-2_5) var(--space-3);
		min-height: var(--space-11);
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		text-align: left;
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.picker-item:hover,
	.picker-item.focused {
		background: var(--color-state-hover-bg);
	}

	.picker-item.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent);
	}

	.picker-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.item-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.item-name {
		font-weight: var(--font-weight-medium);
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.item-indicators {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		flex-shrink: 0;
	}

	.pin-icon {
		color: var(--color-text-tertiary);
	}

	.default-label {
		font-size: var(--font-size-xs);
		color: var(--color-accent);
		font-weight: var(--font-weight-medium);
	}

	.item-desc {
		margin: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.active .item-desc {
		color: var(--color-accent);
		opacity: 0.7;
	}

	.item-badges {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1);
		margin-top: var(--space-0_5);
	}

	@media (prefers-reduced-motion: reduce) {
		.picker-item {
			transition: none;
		}
	}
</style>
