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
	import Spinner from './Spinner.svelte';

	let {
		taskState,
		stepCount
	}: {
		taskState: string;
		stepCount: number;
	} = $props();

	const TERMINAL_STATES = new Set(['completed', 'failed', 'cancelled']);
	const isActive = $derived(!TERMINAL_STATES.has(taskState));
	const isCompleted = $derived(taskState === 'completed');
	const isFailed = $derived(taskState === 'failed');

	const label = $derived.by(() => {
		switch (taskState) {
			case 'queued':
				return 'Queued';
			case 'running':
				return 'Running';
			case 'waiting_for_approval':
				return 'Approval';
			case 'completed':
				return 'Done';
			case 'failed':
				return 'Failed';
			case 'cancelled':
				return 'Cancelled';
			default:
				return taskState;
		}
	});
</script>

<div
	class="active-task-indicator"
	class:active={isActive}
	class:completed={isCompleted}
	class:failed={isFailed}
	role="status"
	aria-label="Agent task: {label}"
>
	{#if isActive}
		<Spinner size="sm" />
	{:else if isCompleted}
		<svg
			width="14"
			height="14"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2.5"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<polyline points="20 6 9 17 4 12" />
		</svg>
	{:else if isFailed}
		<svg
			width="14"
			height="14"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2.5"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<circle cx="12" cy="12" r="10" />
			<line x1="12" y1="8" x2="12" y2="12" />
			<line x1="12" y1="16" x2="12.01" y2="16" />
		</svg>
	{:else}
		<svg
			width="14"
			height="14"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2.5"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<line x1="18" y1="6" x2="6" y2="18" />
			<line x1="6" y1="6" x2="18" y2="18" />
		</svg>
	{/if}
	<span class="indicator-label">{label}</span>
	{#if stepCount > 0}
		<span class="indicator-steps">{stepCount}</span>
	{/if}
</div>

<style>
	.active-task-indicator {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		white-space: nowrap;
		background: var(--color-surface-elevated);
		color: var(--color-text-tertiary);
		border: 1px solid var(--color-border-subtle);
	}

	.active-task-indicator.active {
		background: var(--color-feedback-info-bg);
		color: var(--color-feedback-info-fg);
		border-color: var(--color-feedback-info-border);
	}

	.active-task-indicator.completed {
		background: var(--color-feedback-success-bg);
		color: var(--color-feedback-success-fg);
		border-color: var(--color-feedback-success-border);
	}

	.active-task-indicator.failed {
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
		border-color: var(--color-feedback-error-border);
	}

	.indicator-label {
		line-height: 1;
	}

	.indicator-steps {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		min-width: var(--space-4);
		height: var(--space-4);
		border-radius: var(--radius-full);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-bold);
		font-variant-numeric: tabular-nums;
		line-height: 1;
		background: var(--color-text-tertiary);
		color: var(--color-surface);
	}

	.active .indicator-steps {
		background: var(--color-feedback-info-fg);
	}

	.completed .indicator-steps {
		background: var(--color-feedback-success-fg);
	}

	.failed .indicator-steps {
		background: var(--color-feedback-error-fg);
	}
</style>
