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
	import { onDestroy } from 'svelte';

	let { content }: { content: string } = $props();

	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;

	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
	});

	function copyMessage() {
		navigator.clipboard.writeText(content).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}
</script>

<div class="message-actions">
	<button
		type="button"
		class="action-btn"
		onclick={copyMessage}
		aria-label={copied ? 'Copied' : 'Copy message'}
	>
		{#if copied}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				aria-hidden="true"
			>
				<polyline points="20 6 9 17 4 12" />
			</svg>
		{:else}
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				aria-hidden="true"
			>
				<rect x="9" y="9" width="13" height="13" rx="2" ry="2" />
				<path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
			</svg>
		{/if}
	</button>
</div>

<style>
	.message-actions {
		position: absolute;
		top: var(--space-1);
		right: var(--space-1);
		display: flex;
		gap: var(--space-1);
		opacity: 0;
		transition: opacity var(--duration-fast) var(--ease-out);
		pointer-events: none;
	}

	.action-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-tertiary);
		cursor: pointer;
		box-shadow: var(--shadow-sm);
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.action-btn:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.message-actions {
			transition: none;
		}

		.action-btn {
			transition: none;
		}
	}
</style>
