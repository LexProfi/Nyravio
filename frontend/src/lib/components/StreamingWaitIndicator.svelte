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
	import Spinner from './Spinner.svelte';

	let {
		phase,
		oncancel
	}: {
		phase: 'waiting' | 'slow' | 'artifact';
		oncancel?: () => void;
	} = $props();
</script>

<div class="streaming-wait" role="status" aria-live="polite">
	<Spinner size="sm" />
	{#if phase === 'artifact'}
		<span class="wait-label">Generating artifact…</span>
	{:else if phase === 'waiting'}
		<span class="wait-label">Waiting for model...</span>
	{:else}
		<span class="wait-label">Still waiting — the model may be under heavy load</span>
		<button type="button" class="cancel-btn" onclick={oncancel}>Cancel</button>
	{/if}
</div>

<style>
	.streaming-wait {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
	}

	.wait-label {
		line-height: 1.4;
	}

	.cancel-btn {
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-sunken);
		padding: var(--space-1) var(--space-2);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		cursor: pointer;
		white-space: nowrap;
		transition:
			background var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.cancel-btn:hover {
		background: var(--color-state-hover-bg);
		border-color: var(--color-border-hover);
	}

	.cancel-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.cancel-btn {
			transition: none;
		}
	}
</style>
