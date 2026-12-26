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
	import type { StreamingErrorInfo } from './types.ts';
	import CorrelationId from './CorrelationId.svelte';

	interface Props {
		error: StreamingErrorInfo;
		onretry?: () => void;
		onkeeppartial?: () => void;
	}

	let { error, onretry, onkeeppartial }: Props = $props();
</script>

{#snippet retry()}
	{#if onretry}<button type="button" class="action-btn action-retry" onclick={onretry}>Retry</button
		>
	{:else}<span>Tools may have run. Check their results before sending a new instruction.</span>{/if}
{/snippet}

{#if error.phase === 'mid-stream'}
	<div class="streaming-error mid-stream" role="alert">
		<div class="break-indicator" aria-hidden="true"></div>
		<div class="error-body">
			<svg
				class="error-icon"
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<circle cx="12" cy="12" r="10" />
				<line x1="15" y1="9" x2="9" y2="15" />
				<line x1="9" y1="9" x2="15" y2="15" />
			</svg>
			<span class="error-message">{error.message}</span>
		</div>
		{#if error.correlationId}
			<CorrelationId correlationId={error.correlationId} />
		{/if}
		<div class="error-actions">
			{@render retry()}
			{#if onkeeppartial}
				<button type="button" class="action-btn action-keep" onclick={onkeeppartial}>
					Keep partial
				</button>
			{/if}
		</div>
	</div>
{:else}
	<div class="streaming-error pre-stream" role="alert">
		<div class="error-body">
			<svg
				class="error-icon"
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
				<circle cx="12" cy="12" r="10" />
				<line x1="15" y1="9" x2="9" y2="15" />
				<line x1="9" y1="9" x2="15" y2="15" />
			</svg>
			<span class="error-message">{error.message}</span>
		</div>
		{#if error.correlationId}
			<CorrelationId correlationId={error.correlationId} />
		{/if}
		<div class="error-actions">
			{@render retry()}
		</div>
	</div>
{/if}

<style>
	.streaming-error {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
		padding: var(--space-3);
		border-radius: var(--radius-md);
		background-color: var(--color-feedback-error-bg);
		border: 1px solid var(--color-feedback-error-border);
	}

	.break-indicator {
		height: 1px;
		background-color: var(--color-feedback-error-border);
		margin: 0 calc(-1 * var(--space-3));
		margin-top: calc(-1 * var(--space-3));
	}

	.error-body {
		display: flex;
		align-items: flex-start;
		gap: var(--space-2);
	}

	.error-icon {
		flex-shrink: 0;
		color: var(--color-feedback-error-icon);
		margin-top: 1px;
	}

	.error-message {
		font-size: var(--font-size-sm);
		color: var(--color-feedback-error-fg);
		line-height: var(--line-height-normal);
	}

	.error-actions {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.mid-stream .error-actions {
		margin-left: calc(14px + var(--space-2));
	}

	.pre-stream .error-actions {
		margin-left: calc(16px + var(--space-2));
	}

	.action-btn {
		padding: var(--space-1) var(--space-3);
		border: none;
		border-radius: var(--radius-sm);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.action-retry {
		background-color: var(--color-accent);
		color: var(--color-text-inverse);
	}

	.action-retry:hover {
		background-color: var(--color-accent-hover);
	}

	.action-keep {
		background: none;
		color: var(--color-text-secondary);
	}

	.action-keep:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	@media (prefers-reduced-motion: reduce) {
		.action-btn {
			transition: none;
		}
	}
</style>
