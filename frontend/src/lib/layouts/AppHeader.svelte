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
	import ModelPicker from '#lib/components/ModelPicker.svelte';
	import ContextUsageIndicator from '#lib/components/ContextUsageIndicator.svelte';
	import ConnectionIndicator from '#lib/notifications/ConnectionIndicator.svelte';
	import NotificationBell from '#lib/notifications/NotificationBell.svelte';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';

	interface Props {
		ontogglesidebar: () => void;
	}

	let { ontogglesidebar }: Props = $props();

	const contextWindow = $derived(
		(modelStore.selectedModel ?? modelStore.defaultModel)?.contextWindow ?? null
	);
</script>

<header class="app-header">
	<button class="header-toggle" onclick={ontogglesidebar} aria-label="Toggle navigation">
		<svg
			width="20"
			height="20"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<line x1="3" y1="12" x2="21" y2="12" />
			<line x1="3" y1="6" x2="21" y2="6" />
			<line x1="3" y1="18" x2="21" y2="18" />
		</svg>
	</button>

	<span class="header-title">Nyravio</span>

	<ModelPicker />

	<ContextUsageIndicator usage={chatStore.lastUsage} {contextWindow} />

	<div class="header-spacer"></div>

	<ConnectionIndicator />
	<NotificationBell />
</header>

<style>
	.app-header {
		display: flex;
		align-items: center;
		height: var(--space-12);
		padding: 0 var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		background-color: var(--color-surface);
		flex-shrink: 0;
		gap: var(--space-2);
	}

	.header-toggle {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-11);
		height: var(--space-11);
		border-radius: var(--radius-md);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		flex-shrink: 0;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}
	.header-toggle:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}
	.header-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.header-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.header-spacer {
		flex: 1;
	}

	@media (prefers-reduced-motion: reduce) {
		.header-toggle {
			transition: none;
		}
	}
</style>
