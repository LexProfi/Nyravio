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
	let { text }: { text: string } = $props();
	const previewLength = 120;
	const preview = $derived(Array.from(text).slice(0, previewLength).join(''));
	const long = $derived(preview.length < text.length);
	let expanded = $state(false);
</script>

<span class="description" class:expanded>{long && !expanded ? preview.trimEnd() + '…' : text}</span>
{#if long}
	<button type="button" aria-expanded={expanded} onclick={() => (expanded = !expanded)}
		>{expanded ? 'Show less' : 'Show more'}</button
	>
{/if}

<style>
	.description {
		overflow-wrap: anywhere;
		white-space: pre-wrap;
		line-height: var(--leading-relaxed);
	}
	.description:not(.expanded) {
		white-space: normal;
	}
	.description.expanded {
		display: block;
		overflow: auto;
		max-height: min(35dvh, 16rem);
		max-width: 72ch;
	}
	button {
		color: var(--color-accent-emphasis);
		cursor: pointer;
		font-size: var(--font-size-xs);
		min-height: 1.75rem;
		display: block;
	}
	button:hover {
		text-decoration: underline;
	}
</style>
