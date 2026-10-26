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
	import type { AgentTaskStepInfo } from '#lib/agent/types.ts';
	import { stepTypeLabel, stepTypeIcon, stepStatusLabel } from '#lib/agent/types.ts';
	import Spinner from './Spinner.svelte';

	let { step }: { step: AgentTaskStepInfo } = $props();

	let expanded = $state(false);

	const isRunning = $derived(step.status === 'STARTED');
	const isFailed = $derived(step.status === 'FAILED');
	const isCompleted = $derived(step.status === 'COMPLETED');

	const label = $derived(
		step.toolName
			? `${stepTypeLabel(step.stepType)}: ${step.toolName}`
			: stepTypeLabel(step.stepType)
	);

	const icon = $derived(stepTypeIcon(step.stepType));

	const durationDisplay = $derived.by(() => {
		if (step.durationMs == null) return null;
		if (step.durationMs < 1000) return `${step.durationMs}ms`;
		return `${(step.durationMs / 1000).toFixed(1)}s`;
	});

	const tokenDisplay = $derived.by(() => {
		if (step.inputTokens == null && step.outputTokens == null) return null;
		const parts: string[] = [];
		if (step.inputTokens != null) parts.push(`${step.inputTokens} in`);
		if (step.outputTokens != null) parts.push(`${step.outputTokens} out`);
		return parts.join(' / ');
	});

	const hasExpandableContent = $derived(
		step.argumentsSummary != null ||
			step.resultSummary != null ||
			step.content != null ||
			step.errorDetail != null
	);

	const detailId = $derived(`step-detail-${step.id}`);

	function toggle() {
		if (hasExpandableContent) {
			expanded = !expanded;
		}
	}
</script>

<div class="detail-step" class:failed={isFailed} class:running={isRunning}>
	<button
		class="detail-step-header"
		onclick={toggle}
		aria-expanded={hasExpandableContent ? expanded : undefined}
		aria-controls={hasExpandableContent ? detailId : undefined}
		disabled={!hasExpandableContent}
	>
		<span class="step-number">#{step.stepNumber}</span>

		<svg
			class="step-icon"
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
			{#if icon === 'brain'}
				<path d="M12 2a7 7 0 0 0-7 7c0 3 2 5 4 6.5V18h6v-2.5C17 14 19 12 19 9a7 7 0 0 0-7-7z" />
				<line x1="9" y1="18" x2="15" y2="18" />
				<line x1="10" y1="22" x2="14" y2="22" />
			{:else if icon === 'wrench'}
				<path
					d="M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z"
				/>
			{:else if icon === 'check'}
				<polyline points="20 6 9 17 4 12" />
			{:else if icon === 'text'}
				<line x1="17" y1="10" x2="3" y2="10" />
				<line x1="21" y1="6" x2="3" y2="6" />
				<line x1="21" y1="14" x2="3" y2="14" />
				<line x1="17" y1="18" x2="3" y2="18" />
			{:else if icon === 'shield'}
				<path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
			{:else if icon === 'alert'}
				<circle cx="12" cy="12" r="10" />
				<line x1="12" y1="8" x2="12" y2="12" />
				<line x1="12" y1="16" x2="12.01" y2="16" />
			{:else}
				<circle cx="12" cy="12" r="3" />
			{/if}
		</svg>

		<span class="step-label">{label}</span>

		<span
			class="step-status"
			class:running={isRunning}
			class:completed={isCompleted}
			class:failed={isFailed}
		>
			{#if isRunning}
				<Spinner size="sm" />
			{/if}
			{stepStatusLabel(step.status)}
		</span>

		{#if durationDisplay}
			<span class="step-duration">{durationDisplay}</span>
		{/if}

		{#if tokenDisplay}
			<span class="step-tokens">{tokenDisplay}</span>
		{/if}

		{#if hasExpandableContent}
			<svg
				class="expand-chevron"
				class:expanded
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
				<polyline points="6 9 12 15 18 9" />
			</svg>
		{/if}
	</button>

	{#if expanded && hasExpandableContent}
		<div class="detail-step-body" id={detailId}>
			{#if step.argumentsSummary}
				<div class="detail-section">
					<span class="detail-section-label">Arguments</span>
					<pre class="detail-section-content">{step.argumentsSummary}</pre>
				</div>
			{/if}
			{#if step.resultSummary}
				<div class="detail-section">
					<span class="detail-section-label">Result</span>
					<pre class="detail-section-content">{step.resultSummary}</pre>
				</div>
			{/if}
			{#if step.content}
				<div class="detail-section">
					<span class="detail-section-label">Content</span>
					<pre class="detail-section-content">{step.content}</pre>
				</div>
			{/if}
			{#if step.errorDetail}
				<div class="detail-section detail-section-error">
					<span class="detail-section-label">Error</span>
					<pre class="detail-section-content">{step.errorDetail}</pre>
				</div>
			{/if}
		</div>
	{/if}
</div>

<style>
	.detail-step {
		border-left: 2px solid var(--color-border-subtle);
		margin-left: var(--space-2);
	}

	.detail-step.failed {
		border-left-color: var(--color-feedback-error-border);
	}

	.detail-step.running {
		border-left-color: var(--color-feedback-info-border, var(--color-accent));
	}

	.detail-step-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		width: 100%;
		padding: var(--space-1_5) var(--space-3);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		min-height: var(--space-8);
		border: none;
		background: none;
		cursor: pointer;
		text-align: left;
		font-family: inherit;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.detail-step-header:hover:not(:disabled) {
		background-color: var(--color-state-hover-bg);
	}

	.detail-step-header:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.detail-step-header:disabled {
		cursor: default;
	}

	.step-number {
		font-size: var(--font-size-xs);
		font-variant-numeric: tabular-nums;
		color: var(--color-text-tertiary);
		min-width: 1.5rem;
	}

	.step-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.step-label {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		color: var(--color-text-primary);
	}

	.step-status {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-full);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		white-space: nowrap;
		background: var(--color-surface-elevated);
		color: var(--color-text-tertiary);
	}

	.step-status.running {
		background: var(--color-feedback-info-bg);
		color: var(--color-feedback-info-fg);
	}

	.step-status.completed {
		background: var(--color-feedback-success-bg);
		color: var(--color-feedback-success-fg);
	}

	.step-status.failed {
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
	}

	.step-duration {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
	}

	.step-tokens {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
	}

	.expand-chevron {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.expand-chevron.expanded {
		transform: rotate(180deg);
	}

	.detail-step-body {
		padding: var(--space-2) var(--space-3) var(--space-3) var(--space-8);
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.detail-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.detail-section-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: 0.05em;
	}

	.detail-section-content {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		background: var(--color-surface-elevated);
		border-radius: var(--radius-md);
		padding: var(--space-2) var(--space-3);
		margin: 0;
		white-space: pre-wrap;
		word-break: break-word;
		overflow-x: auto;
		font-family: var(--font-mono);
		line-height: var(--line-height-relaxed);
	}

	.detail-section-error .detail-section-content {
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
	}

	@media (prefers-reduced-motion: reduce) {
		.detail-step-header {
			transition: none;
		}

		.expand-chevron {
			transition: none;
		}
	}
</style>
