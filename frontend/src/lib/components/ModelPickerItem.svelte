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
	import type { ModelInfo, HighlightMatch } from '#lib/model/types.ts';
	import {
		parseCapabilities,
		formatContextWindow,
		highlightSearchMatch
	} from '#lib/model/types.ts';
	import CapabilityBadge from './CapabilityBadge.svelte';

	let {
		model,
		active = false,
		focused = false,
		userPinned = false,
		isPersonalDefault = false,
		highlightQuery = '',
		onselect,
		ontogglepin,
		ondetail,
		onsetdefault
	}: {
		model: ModelInfo;
		active?: boolean;
		focused?: boolean;
		userPinned?: boolean;
		isPersonalDefault?: boolean;
		highlightQuery?: string;
		onselect: () => void;
		ontogglepin?: (id: string) => void;
		ondetail?: (id: string) => void;
		onsetdefault?: (id: string) => void;
	} = $props();

	const capabilities = $derived(parseCapabilities(model.capabilities));
	const contextLabel = $derived(formatContextWindow(model.contextWindow));
	const highlight: HighlightMatch | null = $derived(
		highlightSearchMatch(model.displayName, highlightQuery)
	);
	const matchingBaseModelId = $derived(
		!highlight &&
			model.baseModelId &&
			highlightSearchMatch(model.baseModelId, highlightQuery)
			? model.baseModelId
			: null
	);
	const isPinned = $derived(userPinned || model.pinned);

	function handlePinClick(e: MouseEvent) {
		e.stopPropagation();
		ontogglepin?.(model.id);
	}

	function handleDetailClick(e: MouseEvent) {
		e.stopPropagation();
		ondetail?.(model.id);
	}

	function handleSetDefaultClick(e: MouseEvent) {
		e.stopPropagation();
		onsetdefault?.(model.id);
	}
</script>

<div class="picker-item-shell" class:active class:focused>
	<button
		type="button"
		class="picker-item"
		class:active
		class:focused
		id="model-option-{model.id}"
		role="option"
		aria-selected={active}
		onclick={onselect}
	>
		<div class="item-header">
			<span class="item-name">
				{#if highlight}
					{highlight.before}<mark class="search-highlight">{highlight.match}</mark>{highlight.after}
				{:else}
					{model.displayName}
				{/if}
			</span>
		</div>
		<div class="item-meta">
			{#if model.shortDescription}
				<p class="item-desc">{model.shortDescription}</p>
			{/if}
			{#if matchingBaseModelId}
				<p class="item-model-id">ID: {matchingBaseModelId}</p>
			{/if}
			{#if contextLabel || model.costTier}
				<span class="item-meta-row">
					{#if contextLabel}
						<span class="context-label">{contextLabel}</span>
					{/if}
					{#if model.costTier}
						<span class="cost-tier-badge">{model.costTier}</span>
					{/if}
				</span>
			{/if}
		</div>
		{#if capabilities.length > 0}
			<div class="item-badges">
				{#each capabilities.slice(0, 5) as cap (cap)}
					<CapabilityBadge capability={cap} compact />
				{/each}
			</div>
		{/if}
	</button>
	<div class="item-indicators">
		{#if ontogglepin}
			<button
				type="button"
				class="pin-toggle"
				class:pinned={isPinned}
				aria-label={isPinned ? 'Unpin model' : 'Pin model'}
				onclick={handlePinClick}
			>
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill={isPinned ? 'currentColor' : 'none'}
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<polygon
						points="12 2 15.09 8.26 22 9.27 17 14.14 18.18 21.02 12 17.77 5.82 21.02 7 14.14 2 9.27 8.91 8.26 12 2"
					/>
				</svg>
			</button>
		{:else if isPinned}
			<svg
				class="pin-icon"
				width="12"
				height="12"
				viewBox="0 0 24 24"
				fill="currentColor"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
				role="img"
				aria-label="Pinned"
			>
				<polygon
					points="12 2 15.09 8.26 22 9.27 17 14.14 18.18 21.02 12 17.77 5.82 21.02 7 14.14 2 9.27 8.91 8.26 12 2"
				/>
			</svg>
		{/if}
		{#if ondetail}
			<button type="button" class="info-btn" aria-label="Model details" onclick={handleDetailClick}>
				<svg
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
					<line x1="12" y1="16" x2="12" y2="12" />
					<line x1="12" y1="8" x2="12.01" y2="8" />
				</svg>
			</button>
		{/if}
		{#if isPersonalDefault}
			<span class="personal-default-label">Your default</span>
		{:else if onsetdefault}
			<button
				type="button"
				class="set-default-btn"
				aria-label="Set as default model"
				onclick={handleSetDefaultClick}
			>
				<svg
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
					<path d="M22 11.08V12a10 10 0 1 1-5.93-9.14" />
					<polyline points="22 4 12 14.01 9 11.01" />
				</svg>
			</button>
		{/if}
		{#if model.defaultModel}
			<span class="default-label">Default</span>
		{/if}
	</div>
</div>

<style>
	.picker-item-shell {
		display: flex;
		align-items: flex-start;
		width: 100%;
		border-radius: var(--radius-md);
	}

	.picker-item-shell:hover,
	.picker-item-shell:focus-within,
	.picker-item-shell.focused {
		background: var(--color-state-hover-bg);
	}
	.picker-item-shell.active {
		background: var(--color-accent-subtle-bg);
	}
	.picker-item-shell.active:hover,
	.picker-item-shell.active:focus-within {
		background: var(--color-accent-subtle-bg);
	}

	.picker-item {
		flex: 1;
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		width: 100%;
		padding: var(--space-2_5) var(--space-3);
		min-height: var(--space-11);
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		text-align: left;
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.picker-item:hover,
	.picker-item.focused {
		background: var(--color-state-hover-bg);
	}

	.picker-item.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-emphasis);
	}

	.picker-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.item-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.item-name {
		font-weight: var(--font-weight-medium);
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.search-highlight {
		background: var(--color-accent-subtle-bg);
		color: inherit;
		border-radius: 2px;
		padding: 0 1px;
	}

	.pin-toggle,
	.info-btn,
	.set-default-btn {
		border: 0;
		background: transparent;
		padding: 0;
		font: inherit;
	}

	.item-indicators {
		margin: var(--space-2_5) var(--space-2) 0 0;
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		flex-shrink: 0;
	}

	.pin-toggle {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		width: 24px;
		height: 24px;
		border-radius: var(--radius-sm);
		color: var(--color-text-tertiary);
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			transform var(--duration-normal) var(--ease-out);
	}

	.pin-toggle:hover {
		color: var(--color-text-secondary);
	}

	.pin-toggle.pinned {
		color: var(--color-accent);
	}

	.pin-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.pin-icon {
		color: var(--color-accent);
	}

	.info-btn {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		width: 24px;
		height: 24px;
		border-radius: var(--radius-sm);
		color: var(--color-text-disabled);
		cursor: pointer;
		transition: color var(--duration-fast) var(--ease-out);
	}

	.info-btn:hover {
		color: var(--color-text-secondary);
	}

	.info-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.default-label {
		font-size: var(--font-size-xs);
		color: var(--color-accent);
		font-weight: var(--font-weight-medium);
	}

	.personal-default-label {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-success-fg);
		font-weight: var(--font-weight-medium);
	}

	.set-default-btn {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		width: 24px;
		height: 24px;
		border-radius: var(--radius-sm);
		color: var(--color-text-disabled);
		cursor: pointer;
		opacity: 0;
		transition:
			color var(--duration-fast) var(--ease-out),
			opacity var(--duration-fast) var(--ease-out);
	}

	.picker-item-shell:hover .set-default-btn,
	.picker-item-shell:focus-within .set-default-btn,
	.picker-item-shell.focused .set-default-btn {
		opacity: 1;
	}

	.set-default-btn:hover {
		color: var(--color-feedback-success-fg);
	}

	.set-default-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
		opacity: 1;
	}

	.item-meta {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.item-desc {
		margin: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.item-model-id {
		margin: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		overflow-wrap: anywhere;
	}

	.active .item-desc {
		color: var(--color-text-secondary);
	}

	.item-meta-row {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.context-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
	}

	.cost-tier-badge {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		padding: 1px var(--space-1);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-full);
		font-weight: var(--font-weight-medium);
	}

	.item-badges {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1);
		margin-top: var(--space-0_5);
	}

	@media (pointer: coarse) {
		.pin-toggle,
		.info-btn,
		.set-default-btn {
			width: var(--space-10);
			height: var(--space-10);
		}
	}

	@media (hover: none) {
		.set-default-btn {
			opacity: 1;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.picker-item,
		.pin-toggle {
			transition: none;
		}
	}
</style>
