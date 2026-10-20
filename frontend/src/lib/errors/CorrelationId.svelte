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
	interface Props {
		correlationId: string;
	}

	let { correlationId }: Props = $props();

	let copied = $state(false);
	let copyTimerId: ReturnType<typeof setTimeout> | null = null;

	$effect(() => {
		return () => {
			if (copyTimerId !== null) {
				clearTimeout(copyTimerId);
				copyTimerId = null;
			}
		};
	});

	async function handleCopy() {
		try {
			await navigator.clipboard.writeText(correlationId);
			console.debug(`Correlation ID: ${correlationId}`);
			copied = true;
			if (copyTimerId !== null) clearTimeout(copyTimerId);
			copyTimerId = setTimeout(() => {
				copied = false;
				copyTimerId = null;
			}, 2000);
		} catch {
			console.error(`Correlation ID (copy failed): ${correlationId}`);
		}
	}
</script>

<span class="correlation-id">
	<span class="correlation-label">Error ID: {correlationId}</span>
	<button type="button" class="correlation-copy" onclick={handleCopy} aria-label="Copy error ID">
		{#if copied}
			<span class="copy-feedback">Copied</span>
		{:else}
			<svg
				width="12"
				height="12"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<rect x="9" y="9" width="13" height="13" rx="2" ry="2" />
				<path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
			</svg>
		{/if}
	</button>
</span>

<style>
	.correlation-id {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
	}

	.correlation-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		line-height: var(--line-height-tight);
		font-family: var(--font-mono);
	}

	.correlation-copy {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		padding: var(--space-0_5);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.correlation-copy:hover {
		color: var(--color-text-secondary);
		background-color: var(--color-state-hover-bg);
	}

	.correlation-copy:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.copy-feedback {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-success-fg);
		line-height: 1;
	}

	@media (prefers-reduced-motion: reduce) {
		.correlation-copy {
			transition: none;
		}
	}
</style>
