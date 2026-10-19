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
	import type { UsageInfo } from '#lib/chat/types.ts';

	let { usage, contextWindow }: { usage: UsageInfo | null; contextWindow: number | null } =
		$props();

	let showTooltip = $state(false);
	let containerEl: HTMLDivElement | undefined = $state(undefined);

	const tooltipId = `context-usage-tooltip-${Math.random().toString(36).slice(2, 9)}`;

	const percentage = $derived.by(() => {
		if (!usage || !contextWindow || contextWindow === 0) return 0;
		return Math.min(100, Math.round((usage.totalTokens / contextWindow) * 100));
	});

	const thresholdLevel = $derived<'normal' | 'warning' | 'alert'>(
		percentage >= 90 ? 'alert' : percentage >= 75 ? 'warning' : 'normal'
	);

	const warningLabel = $derived.by(() => {
		if (percentage >= 100) return 'Context full';
		if (percentage >= 90) return 'Near limit';
		if (percentage >= 75) return 'Approaching limit';
		return null;
	});

	$effect(() => {
		if (!showTooltip) return;

		function handleClickOutside(e: MouseEvent) {
			if (containerEl && !containerEl.contains(e.target as Node)) {
				showTooltip = false;
			}
		}

		function handleEscape(e: KeyboardEvent) {
			if (e.key === 'Escape') {
				showTooltip = false;
			}
		}

		document.addEventListener('mousedown', handleClickOutside);
		document.addEventListener('keydown', handleEscape);
		return () => {
			document.removeEventListener('mousedown', handleClickOutside);
			document.removeEventListener('keydown', handleEscape);
		};
	});

	function handleFocusIn() {
		showTooltip = true;
	}

	function handleFocusOut(e: FocusEvent) {
		if (containerEl && !containerEl.contains(e.relatedTarget as Node)) {
			showTooltip = false;
		}
	}

	function formatNumber(n: number): string {
		return n.toLocaleString();
	}
</script>

{#if usage && contextWindow && contextWindow > 0}
	<div
		class="context-usage"
		role="status"
		aria-label="Context usage {percentage}%"
		bind:this={containerEl}
	>
		<button
			type="button"
			class="usage-trigger"
			onfocusin={handleFocusIn}
			onfocusout={handleFocusOut}
			onclick={() => (showTooltip = !showTooltip)}
			aria-expanded={showTooltip}
			aria-controls={showTooltip ? tooltipId : undefined}
		>
			<div class="usage-bar">
				<div
					class="usage-fill"
					class:normal={thresholdLevel === 'normal'}
					class:warning={thresholdLevel === 'warning'}
					class:alert={thresholdLevel === 'alert'}
					style:width="{percentage}%"
				></div>
			</div>
			<span
				class="usage-label"
				class:warning={thresholdLevel === 'warning'}
				class:alert={thresholdLevel === 'alert'}
			>
				{percentage}%
			</span>
		</button>

		{#if showTooltip}
			<div class="usage-tooltip" id={tooltipId}>
				<div class="tooltip-row">
					<span class="tooltip-key">Total</span>
					<span class="tooltip-value"
						>{formatNumber(usage.totalTokens)} / {formatNumber(contextWindow)}</span
					>
				</div>
				<div class="tooltip-row">
					<span class="tooltip-key">Prompt</span>
					<span class="tooltip-value">{formatNumber(usage.promptTokens)}</span>
				</div>
				<div class="tooltip-row">
					<span class="tooltip-key">Completion</span>
					<span class="tooltip-value">{formatNumber(usage.completionTokens)}</span>
				</div>
				{#if usage.reasoningTokens}
					<div class="tooltip-row">
						<span class="tooltip-key">Reasoning</span>
						<span class="tooltip-value">{formatNumber(usage.reasoningTokens)}</span>
					</div>
				{/if}
				{#if warningLabel}
					<div class="tooltip-warning" class:alert={thresholdLevel === 'alert'}>
						{warningLabel}
					</div>
				{/if}
			</div>
		{/if}
	</div>
{/if}

<style>
	.context-usage {
		position: relative;
		display: flex;
		align-items: center;
	}

	.usage-trigger {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1) var(--space-1_5);
		border: none;
		background: none;
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.usage-trigger:hover {
		background: var(--color-state-hover-bg);
	}

	.usage-trigger:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.usage-bar {
		width: var(--space-16);
		height: var(--space-1);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-full);
		overflow: hidden;
	}

	.usage-fill {
		height: 100%;
		border-radius: var(--radius-full);
		transition:
			width var(--duration-normal) var(--ease-out),
			background-color var(--duration-normal) var(--ease-out);
	}

	.usage-fill.normal {
		background: var(--color-accent-base);
	}

	.usage-fill.warning {
		background: var(--color-feedback-warning-icon);
	}

	.usage-fill.alert {
		background: var(--color-feedback-error-icon);
	}

	.usage-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
	}

	.usage-label.warning {
		color: var(--color-feedback-warning-fg);
	}

	.usage-label.alert {
		color: var(--color-feedback-error-fg);
	}

	.usage-tooltip {
		position: absolute;
		top: calc(100% + var(--space-1));
		left: 50%;
		transform: translateX(-50%);
		min-width: 200px;
		padding: var(--space-3);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-lg);
		z-index: var(--z-tooltip);
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
	}

	.tooltip-row {
		display: flex;
		justify-content: space-between;
		align-items: baseline;
		gap: var(--space-4);
	}

	.tooltip-key {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.tooltip-value {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		font-variant-numeric: tabular-nums;
	}

	.tooltip-warning {
		margin-top: var(--space-1);
		padding-top: var(--space-1_5);
		border-top: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-feedback-warning-fg);
		text-align: center;
	}

	.tooltip-warning.alert {
		color: var(--color-feedback-error-fg);
	}

	@media (prefers-reduced-motion: reduce) {
		.usage-trigger,
		.usage-fill {
			transition: none;
		}
	}
</style>
