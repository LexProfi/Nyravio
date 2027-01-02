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
	let {
		title,
		description,
		descriptionId,
		children
	}: { title: string; description: string; descriptionId?: string; children: Snippet } = $props();
</script>

<section class="settings-section">
	<div class="summary">
		<h2>{title}</h2>
		<p id={descriptionId}>{description}</p>
	</div>
	<div class="controls">{@render children()}</div>
</section>

<style>
	.settings-section {
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		align-items: start;
		gap: var(--space-3);
		padding-block: var(--space-4);
		border-bottom: 1px solid var(--color-border-subtle);
	}
	.settings-section:first-child {
		padding-top: var(--space-1);
	}
	.summary h2 {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}
	.summary p {
		font-size: var(--font-size-xs);
		line-height: var(--leading-relaxed);
		color: var(--color-text-secondary);
		margin: var(--space-1) 0 0;
		max-width: 64ch;
	}
	.controls {
		min-width: 0;
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: var(--space-2);
	}
	@container (min-width:48rem) {
		.settings-section {
			grid-template-columns: minmax(0, 30%) minmax(0, 1fr);
			gap: var(--space-6);
		}
	}
</style>
