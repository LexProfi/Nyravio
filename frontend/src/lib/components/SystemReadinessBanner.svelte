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
	import { resolve } from '$app/paths';
	import { modelStore } from '#lib/model/store.svelte.ts';
	const action = $derived(modelStore.guidance);
	let dismissed = $state('');
</script>

{#if !modelStore.canGenerate && dismissed !== modelStore.readiness}
	<div class="readiness-banner" role="status">
		<div class="banner-content">
			<p class="banner-text">
				{action.message}
				{#if action.section}
					<a href={resolve(`/(app)/settings?setup=${action.section}`)} class="banner-link"
						>{action.action}</a
					>
				{:else if modelStore.readiness === 'error'}
					<button type="button" class="banner-link" onclick={() => modelStore.loadModels()}
						>{action.action}</button
					>
				{/if}
			</p>
		</div>
		<button
			class="banner-dismiss"
			onclick={() => (dismissed = modelStore.readiness)}
			aria-label="Dismiss"
		>
			<svg
				width="16"
				height="16"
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
	.readiness-banner {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-3) var(--space-4);
		border-radius: var(--radius-lg);
		background-color: var(--color-feedback-warning-bg);
		border: 1px solid var(--color-feedback-warning-border);
		width: 100%;
		max-width: 640px;
	}

	.banner-content {
		flex: 1;
		min-width: 0;
	}

	.banner-text {
		font-size: var(--font-size-sm);
		color: var(--color-feedback-warning-fg);
		margin: 0;
		line-height: var(--leading-relaxed);
	}

	.banner-link {
		color: var(--color-feedback-warning-fg);
		font-weight: var(--font-weight-semibold);
		text-decoration: underline;
		text-underline-offset: 2px;
	}

	.banner-link:hover {
		text-decoration-thickness: 2px;
	}

	.banner-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
		border-radius: var(--radius-sm);
	}

	.banner-dismiss {
		flex-shrink: 0;
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-7);
		height: var(--space-7);
		border: none;
		border-radius: var(--radius-md);
		background: none;
		color: var(--color-feedback-warning-fg);
		cursor: pointer;
		opacity: 0.7;
		transition: opacity var(--duration-fast) var(--ease-out);
	}

	.banner-dismiss:hover {
		opacity: 1;
	}

	.banner-dismiss:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.banner-dismiss {
			transition: none;
		}
	}
</style>
