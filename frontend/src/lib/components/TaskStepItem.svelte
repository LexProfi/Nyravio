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
	import type { TaskStepInfo } from '#lib/chat/types.ts';
	import Spinner from './Spinner.svelte';

	let { step }: { step: TaskStepInfo } = $props();

	let expanded = $state(false);
	const detailId = $derived(`task-step-detail-${step.taskId}-${step.step}`);

	const isRunning = $derived(step.status === 'started' || step.status === 'in_progress');
	const isFailed = $derived(step.status === 'failed');
	const isCompleted = $derived(step.status === 'completed');

	const stepIcon = $derived.by(() => {
		switch (step.type) {
			case 'thinking':
				return 'brain';
			case 'tool_call':
				return 'wrench';
			case 'tool_result':
				return 'result';
			case 'content':
				return 'text';
			case 'approval_request':
				return 'shield';
			case 'error':
				return 'alert';
			default:
				return 'dot';
		}
	});

	const durationDisplay = $derived.by(() => {
		if (step.durationMs == null) return null;
		if (step.durationMs < 1000) return `${step.durationMs}ms`;
		return `${(step.durationMs / 1000).toFixed(1)}s`;
	});

	function toggle() {
		expanded = !expanded;
	}
</script>

<div class="step-item" class:failed={isFailed} class:running={isRunning}>
	<button
		type="button"
		class="step-header"
		onclick={toggle}
		aria-expanded={expanded}
		aria-controls={expanded ? detailId : undefined}
	>
		<span class="step-number">#{step.step}</span>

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
			{#if stepIcon === 'brain'}
				<path d="M12 2a7 7 0 0 0-7 7c0 3 2 5 4 6.5V18h6v-2.5C17 14 19 12 19 9a7 7 0 0 0-7-7z" />
				<line x1="9" y1="18" x2="15" y2="18" />
				<line x1="10" y1="22" x2="14" y2="22" />
			{:else if stepIcon === 'wrench'}
				<path
					d="M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z"
				/>
			{:else if stepIcon === 'result'}
				<polyline points="20 6 9 17 4 12" />
			{:else if stepIcon === 'text'}
				<line x1="17" y1="10" x2="3" y2="10" />
				<line x1="21" y1="6" x2="3" y2="6" />
				<line x1="21" y1="14" x2="3" y2="14" />
				<line x1="17" y1="18" x2="3" y2="18" />
			{:else if stepIcon === 'shield'}
				<path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
			{:else if stepIcon === 'alert'}
				<circle cx="12" cy="12" r="10" />
				<line x1="12" y1="8" x2="12" y2="12" />
				<line x1="12" y1="16" x2="12.01" y2="16" />
			{:else}
				<circle cx="12" cy="12" r="3" />
			{/if}
		</svg>

		<span class="step-label">{step.label ?? step.type}</span>

		<span
			class="step-status"
			class:running={isRunning}
			class:completed={isCompleted}
			class:failed={isFailed}
		>
			{#if isRunning}
				<Spinner size="sm" />
			{/if}
			{step.status}
		</span>

		{#if durationDisplay}
			<span class="step-duration">{durationDisplay}</span>
		{/if}
	</button>
</div>

<style>
	.step-item {
		border-left: 2px solid var(--color-border-subtle);
		margin-left: var(--space-2);
	}

	.step-item.failed {
		border-left-color: var(--color-feedback-error-border);
	}

	.step-item.running {
		border-left-color: var(--color-feedback-info-border, var(--color-accent));
	}

	.step-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		width: 100%;
		padding: var(--space-1_5) var(--space-3);
		border: none;
		background: none;
		cursor: pointer;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		text-align: left;
		min-height: var(--space-8);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.step-header:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.step-header:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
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
		text-transform: capitalize;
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

	@media (prefers-reduced-motion: reduce) {
		.step-header {
			transition: none;
		}
	}
</style>
