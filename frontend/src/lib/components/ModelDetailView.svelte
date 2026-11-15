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
	import type { ModelInfo } from '#lib/model/types.ts';
	import { parseCapabilities, formatContextWindow } from '#lib/model/types.ts';
	import CapabilityBadge from './CapabilityBadge.svelte';

	let {
		model,
		onback,
		onselect,
		onsetdefault,
		isPersonalDefault = false
	}: {
		model: ModelInfo;
		onback: () => void;
		onselect: (id: string) => void;
		onsetdefault?: (id: string) => void;
		isPersonalDefault?: boolean;
	} = $props();

	const capabilities = $derived(parseCapabilities(model.capabilities));
	const contextLabel = $derived(formatContextWindow(model.contextWindow));
	const description = $derived(model.longDescription || model.shortDescription);

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape') {
			e.preventDefault();
			onback();
		}
	}
</script>

<!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
<div class="detail-view" role="region" aria-label="Model details" onkeydown={handleKeydown}>
	<div class="detail-header">
		<button type="button" class="back-btn" onclick={onback} aria-label="Back to model list">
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
				<polyline points="15 18 9 12 15 6" />
			</svg>
			<span>Back</span>
		</button>
	</div>

	<div class="detail-body">
		<h3 class="detail-name">{model.displayName}</h3>

		{#if description}
			<p class="detail-description">{description}</p>
		{/if}

		{#if capabilities.length > 0}
			<div class="detail-section">
				<span class="section-label">Capabilities</span>
				<div class="capability-list">
					{#each capabilities as cap (cap)}
						<CapabilityBadge capability={cap} />
					{/each}
				</div>
			</div>
		{/if}

		{#if contextLabel}
			<div class="detail-row">
				<span class="row-label">Context window</span>
				<span class="row-value">{contextLabel}</span>
			</div>
		{/if}

		{#if model.maxOutputTokens}
			<div class="detail-row">
				<span class="row-label">Max output</span>
				<span class="row-value">{formatContextWindow(model.maxOutputTokens)}</span>
			</div>
		{/if}

		{#if model.costTier}
			<div class="detail-row">
				<span class="row-label">Cost tier</span>
				<span class="cost-tier-value">{model.costTier}</span>
			</div>
		{/if}

		{#if model.defaultModel}
			<div class="detail-row">
				<span class="row-label">Status</span>
				<span class="row-value default-indicator">Default model</span>
			</div>
		{/if}

		{#if isPersonalDefault}
			<div class="detail-row">
				<span class="row-label">Personal default</span>
				<span class="row-value personal-default-indicator">Your default model</span>
			</div>
		{:else if onsetdefault}
			<div class="detail-row">
				<span class="row-label">Personal default</span>
				<button type="button" class="set-default-link" onclick={() => onsetdefault?.(model.id)}>
					Set as default
				</button>
			</div>
		{/if}
	</div>

	<div class="detail-footer">
		<button type="button" class="select-btn" onclick={() => onselect(model.id)}>
			Use this model
		</button>
	</div>
</div>

<style>
	.detail-view {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.detail-header {
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.back-btn {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-2);
		border: none;
		border-radius: var(--radius-md);
		background: none;
		color: var(--color-text-secondary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.back-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.back-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.detail-body {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-3) var(--space-4);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.detail-name {
		margin: 0;
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.detail-description {
		margin: 0;
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		line-height: 1.5;
	}

	.detail-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
	}

	.section-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wide);
	}

	.capability-list {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1);
	}

	.detail-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-2);
	}

	.row-label {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
	}

	.row-value {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		font-weight: var(--font-weight-medium);
	}

	.cost-tier-value {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		padding: var(--space-0_5) var(--space-1_5);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-full);
		font-weight: var(--font-weight-medium);
	}

	.default-indicator {
		color: var(--color-accent);
	}

	.personal-default-indicator {
		color: var(--color-feedback-success-fg);
	}

	.set-default-link {
		padding: 0;
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-accent);
		cursor: pointer;
		font-weight: var(--font-weight-medium);
	}

	.set-default-link:hover {
		text-decoration: underline;
	}

	.set-default-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.detail-footer {
		padding: var(--space-3) var(--space-4);
		border-top: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.select-btn {
		width: 100%;
		padding: var(--space-2) var(--space-4);
		border: none;
		border-radius: var(--radius-md);
		background: var(--color-accent-base);
		color: var(--color-accent-text);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			opacity var(--duration-fast) var(--ease-out);
	}

	.select-btn:hover {
		opacity: 0.9;
	}

	.select-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.back-btn,
		.select-btn {
			transition: none;
		}
	}
</style>
