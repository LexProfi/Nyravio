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
	import type { UsageCounters, UsageInfo } from '#lib/chat/types.ts';

	let {
		usage,
		contextWindow,
		modelName,
		compact = false
	}: {
		modelName?: string;
		usage: UsageInfo | null;
		compact?: boolean;
		contextWindow: number | null;
	} = $props();

	const names: Record<keyof UsageCounters, string> = {
		promptTokens: 'Input',
		completionTokens: 'Output',
		reasoningTokens: 'Reasoning · included',
		cacheReadTokens: 'Cache read · included',
		cacheWriteTokens: 'Cache write · included'
	};
	const keys = Object.keys(names) as (keyof UsageCounters)[];
	let showPanel = $state(false);
	let containerEl: HTMLDivElement | undefined = $state(undefined);

	const panelId = `context-usage-panel-${Math.random().toString(36).slice(2, 9)}`;

	const percentage = $derived.by(() => {
		if (usage?.totalTokens == null || !contextWindow || contextWindow === 0) return 0;
		return Math.min(100, Math.round((usage.totalTokens / contextWindow) * 100));
	});

	const known = $derived(usage?.totalTokens != null && !!contextWindow && contextWindow > 0);
	const partial = $derived(usage?.partial?.promptTokens || usage?.partial?.completionTokens);
	const label = $derived(
		partial && usage?.reportedTokens != null
			? known
				? `Context usage ${percentage}% · Partial usage`
				: 'Partial usage'
			: known
				? `Context usage ${percentage}%`
				: usage?.reportedTokens != null
					? usage.totalTokens != null
						? 'Context usage unavailable'
						: 'Partial usage'
					: 'Usage unavailable'
	);

	const thresholdLevel = $derived<'normal' | 'warning' | 'alert'>(
		percentage >= 90 ? 'alert' : percentage >= 75 ? 'warning' : 'normal'
	);

	const warningLabel = $derived.by(() => {
		if (percentage >= 100) return 'Context full \u2014 oldest messages may be excluded';
		if (percentage >= 90) return 'Context nearly full';
		if (percentage >= 75) return 'Context filling up';
		return null;
	});

	const availableTokens = $derived.by(() => {
		if (usage?.totalTokens == null || !contextWindow) return 0;
		return Math.max(0, contextWindow - usage.totalTokens);
	});

	const availablePercentage = $derived.by(() => {
		if (!contextWindow || contextWindow === 0) return 0;
		return Math.max(0, 100 - percentage);
	});

	function componentPercentage(tokens: number): number {
		if (!contextWindow || contextWindow === 0) return 0;
		return Math.round((tokens / contextWindow) * 100);
	}

	$effect(() => {
		if (!showPanel) return;

		function handleClickOutside(e: MouseEvent) {
			if (containerEl && !containerEl.contains(e.target as Node)) {
				showPanel = false;
			}
		}

		function handleEscape(e: KeyboardEvent) {
			if (e.key === 'Escape') {
				showPanel = false;
			}
		}

		document.addEventListener('mousedown', handleClickOutside);
		document.addEventListener('keydown', handleEscape);
		return () => {
			document.removeEventListener('mousedown', handleClickOutside);
			document.removeEventListener('keydown', handleEscape);
		};
	});

	function handleFocusOut(e: FocusEvent) {
		if (containerEl && !containerEl.contains(e.relatedTarget as Node)) {
			showPanel = false;
		}
	}

	function formatNumber(n: number): string {
		return n.toLocaleString();
	}
</script>

{#if usage}
	<div class="context-usage" class:compact role="status" aria-label={label} bind:this={containerEl}>
		<button
			type="button"
			class="usage-trigger"
			aria-label={label}
			onfocusout={handleFocusOut}
			onclick={() => (showPanel = !showPanel)}
			aria-expanded={showPanel}
			aria-controls={showPanel ? panelId : undefined}
		>
			<svg
				class="meter-icon"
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
				<path d="M12 20v-6" />
				<path d="M6 20v-4" />
				<path d="M18 20V10" />
			</svg>
			{#if known}<div class="usage-bar">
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
					{partial ? 'Partial · ' : ''}{percentage}%
				</span>{:else}<span class="usage-label"
					>{usage.reportedTokens != null && usage.totalTokens == null ? 'Partial' : '—'}</span
				>{/if}
		</button>

		{#if showPanel}
			<div class="usage-panel" id={panelId}>
				{#if modelName}<div class="breakdown-key">Last call · {modelName}</div>{/if}
				<div class="panel-header">
					<span class="panel-title">Context window</span>
					<span class="panel-total"
						>{contextWindow && contextWindow > 0
							? formatNumber(contextWindow) + ' tokens'
							: 'Unknown'}</span
					>
				</div>

				{#if known}<div class="panel-bar">
						<div
							class="panel-bar-fill"
							class:normal={thresholdLevel === 'normal'}
							class:warning={thresholdLevel === 'warning'}
							class:alert={thresholdLevel === 'alert'}
							style:width="{percentage}%"
						></div>
					</div>
				{:else}<span class="panel-total">Context usage unavailable</span>{/if}
				<div class="panel-breakdown">
					{#each [['Prompt input', usage.promptTokens], ['Completion', usage.completionTokens]] as [name, value] (name)}
						<div class="breakdown-row">
							<span class="breakdown-key">{name}</span>
							<span class="breakdown-value"
								>{#if typeof value === 'number'}{formatNumber(value)}{#if known}<span
											class="breakdown-pct">{componentPercentage(value)}%</span
										>{/if}{:else}—{/if}</span
							>
						</div>
					{/each}
					{#each [['Cache read', usage.cacheReadTokens], ['Cache write', usage.cacheWriteTokens], ['Reasoning', usage.reasoningTokens]] as [label, count] (label)}
						{#if typeof count === 'number'}
							<div class="breakdown-row">
								<span class="breakdown-key"><span>{label}</span> · included</span>
								<span class="breakdown-value">{formatNumber(count)}</span>
							</div>
						{/if}
					{/each}
					{#if known}<div class="breakdown-row breakdown-row--available">
							<span class="breakdown-key">Remaining window</span>
							<span class="breakdown-value"
								>{formatNumber(availableTokens)}<span class="breakdown-pct"
									>{availablePercentage}%</span
								></span
							>
						</div>
					{/if}
				</div>

				{#if !known || partial || (usage.reportedTokens ?? 0) > (usage.totalTokens ?? 0) || (usage.callIndex ?? 0) > 0}
					<div class="breakdown-row breakdown-row--available">
						<span class="panel-title">{partial ? 'Turn usage' : 'Reported across calls'}</span>
						<span class="breakdown-value"
							>{usage.reportedTokens == null
								? 'Usage unavailable'
								: (partial ? 'At least ' : '') +
									formatNumber(usage.reportedTokens) +
									' tokens'}</span
						>
					</div>
					{#each keys as key (key)}
						{@const count = usage.totals?.[key]}
						{#if count != null}
							<div class="breakdown-row">
								<span class="breakdown-key">{names[key]}</span>
								<span class="breakdown-value"
									>{usage.partial?.[key] ? 'At least ' : ''}{formatNumber(count)}</span
								>
							</div>
						{/if}
					{/each}
				{/if}
				{#if warningLabel}
					<div class="panel-warning" class:alert={thresholdLevel === 'alert'}>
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

	.meter-icon {
		color: var(--color-text-tertiary);
		flex-shrink: 0;
		display: none;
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

	.usage-fill.normal,
	.panel-bar-fill.normal {
		background: var(--color-accent-base);
	}

	.usage-fill.warning,
	.panel-bar-fill.warning {
		background: var(--color-feedback-warning-icon);
	}

	.usage-fill.alert,
	.panel-bar-fill.alert {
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

	.usage-panel {
		position: absolute;
		top: calc(100% + var(--space-1));
		right: 0;
		min-width: 280px;
		padding: var(--space-3);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-lg);
		z-index: var(--z-tooltip);
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.panel-header {
		display: flex;
		justify-content: space-between;
		align-items: baseline;
	}

	.panel-title {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.panel-total {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
	}

	.panel-bar {
		width: 100%;
		height: 6px;
		background: var(--color-surface-sunken);
		border-radius: var(--radius-full);
		overflow: hidden;
	}

	.panel-bar-fill {
		height: 100%;
		border-radius: var(--radius-full);
		transition:
			width var(--duration-normal) var(--ease-out),
			background-color var(--duration-normal) var(--ease-out);
	}

	.panel-breakdown {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.breakdown-row {
		display: flex;
		justify-content: space-between;
		align-items: baseline;
		gap: var(--space-3);
	}

	.breakdown-row--available {
		padding-top: var(--space-1);
		border-top: 1px solid var(--color-border-subtle);
	}

	.breakdown-key {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.breakdown-value {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
	}

	.breakdown-pct {
		margin-left: var(--space-1);
		color: var(--color-text-tertiary);
		font-weight: normal;
	}

	.panel-warning {
		padding-top: var(--space-1_5);
		border-top: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-feedback-warning-fg);
		text-align: center;
	}

	.panel-warning.alert {
		color: var(--color-feedback-error-fg);
	}

	.compact .usage-bar {
		display: none;
	}
	.compact .meter-icon {
		display: block;
	}
	.compact .usage-panel {
		right: auto;
		left: 50%;
		transform: translateX(-50%);
	}
	@media (max-width: 767px) {
		.context-usage {
			position: static;
		}
		.usage-panel {
			inset-inline: var(--space-3);
			min-width: 0;
		}

		.meter-icon {
			display: block;
		}

		.usage-bar,
		.usage-label {
			display: none;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.usage-trigger,
		.usage-fill,
		.panel-bar-fill {
			transition: none;
		}
	}
</style>
