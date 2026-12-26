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
	import type { Snippet } from 'svelte';
	import Button from './Button.svelte';

	let {
		icon,
		heading,
		description,
		actionLabel,
		actions,
		onaction
	}: {
		icon?: Snippet;
		heading: string;
		description?: string;
		actionLabel?: string;
		actions?: Snippet;
		onaction?: () => void;
	} = $props();
</script>

<div class="empty-state" role="status">
	{#if icon}
		<div class="empty-state-icon">
			{@render icon()}
		</div>
	{/if}
	<h3 class="empty-state-heading">{heading}</h3>
	{#if description}
		<p class="empty-state-description">{description}</p>
	{/if}
	{#if actions}
		<div class="empty-state-action">{@render actions()}</div>
	{:else if actionLabel && onaction}
		<div class="empty-state-action">
			<Button variant="primary" size="md" onclick={onaction}>{actionLabel}</Button>
		</div>
	{/if}
</div>

<style>
	.empty-state {
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		padding: var(--space-8) var(--space-6);
		text-align: center;
		gap: var(--space-3);
	}

	.empty-state-icon {
		color: var(--color-text-disabled);
		margin-bottom: var(--space-1);
	}

	.empty-state-heading {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
		margin: 0;
	}

	.empty-state-description {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		max-width: 280px;
		line-height: var(--leading-relaxed);
		margin: 0;
	}

	.empty-state-action {
		display: flex;
		flex-wrap: wrap;
		justify-content: center;
		gap: var(--space-2);
		margin-top: var(--space-2);
	}
</style>
