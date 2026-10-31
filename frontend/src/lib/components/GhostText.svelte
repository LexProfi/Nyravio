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
		value,
		completion,
		scrollTop = 0
	}: {
		value: string;
		completion: string;
		scrollTop?: number;
	} = $props();
</script>

<div class="ghost-text" aria-hidden="true" style="transform: translateY(-{scrollTop}px)">
	<span class="ghost-echo">{value}</span><span class="ghost-completion">{completion}</span>
</div>

<style>
	.ghost-text {
		position: absolute;
		top: 0;
		left: 0;
		right: 0;
		pointer-events: none;
		min-height: var(--space-10);
		padding: var(--space-2_5) var(--space-3);
		background: var(--color-surface-elevated);
		font-family: var(--font-sans);
		font-size: var(--font-size-base);
		line-height: var(--line-height-normal);
		white-space: pre-wrap;
		overflow-wrap: break-word;
		border: 1px solid transparent;
		border-radius: var(--radius-lg);
		overflow: hidden;
	}

	.ghost-echo {
		visibility: hidden;
	}

	.ghost-completion {
		color: var(--color-text-disabled);
	}
</style>
