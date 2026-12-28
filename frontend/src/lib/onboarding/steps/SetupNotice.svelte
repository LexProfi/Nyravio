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
	import { modelStore } from '#lib/model/store.svelte.ts';
	import Spinner from '#lib/components/Spinner.svelte';
</script>

<div class="setup-notice" role="status">
	{#if modelStore.readiness === 'loading'}
		<Spinner size="sm" />
	{:else}
		<svg
			width="40"
			height="40"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="1.5"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<path d="M5 3h14a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H9l-6 4V5a2 2 0 0 1 2-2Z" />
			<path d="M8 9h8M8 13h5" />
		</svg>
	{/if}
	<p>{modelStore.guidance.message}</p>
</div>

<style>
	.setup-notice {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
		flex-direction: column;
		gap: var(--space-4);
		color: var(--color-accent);
		text-align: center;
	}
	p {
		max-inline-size: 36ch;
		margin: 0;
		font-size: var(--font-size-base);
		line-height: var(--leading-relaxed);
		color: var(--color-text-secondary);
		text-wrap: balance;
	}
</style>
