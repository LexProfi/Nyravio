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
	import TaskStepItem from './TaskStepItem.svelte';
	import Spinner from './Spinner.svelte';

	let {
		taskId,
		taskState,
		steps,
		oncancel
	}: {
		taskId: string;
		taskState: string;
		steps: TaskStepInfo[];
		oncancel?: () => void;
	} = $props();

	let stepsExpanded = $state(true);

	const isActive = $derived(
		taskState === 'running' || taskState === 'queued' || taskState === 'waiting_for_approval'
	);
	const isCompleted = $derived(taskState === 'completed');
	const isFailed = $derived(taskState === 'failed');
	const isCancelled = $derived(taskState === 'cancelled');

	const stateLabel = $derived.by(() => {
		switch (taskState) {
			case 'queued':
				return 'Queued';
			case 'running':
				return 'Running';
			case 'waiting_for_approval':
				return 'Awaiting approval';
			case 'completed':
				return 'Completed';
			case 'failed':
				return 'Failed';
			case 'cancelled':
				return 'Cancelled';
			default:
				return taskState;
		}
	});

	const completedSteps = $derived(steps.filter((s) => s.status === 'completed').length);
	const totalSteps = $derived(steps.length);

	function toggleSteps() {
		stepsExpanded = !stepsExpanded;
	}
</script>

<div
	class="agent-task-progress"
	class:active={isActive}
	class:completed={isCompleted}
	class:failed={isFailed}
	class:cancelled={isCancelled}
	role="region"
	aria-label="Agent task progress"
	data-task-id={taskId}
>
	<div class="task-header">
		<div class="task-state-indicator">
			{#if isActive}
				<Spinner size="sm" />
			{:else if isCompleted}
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
					<polyline points="20 6 9 17 4 12" />
				</svg>
			{:else if isFailed}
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
					<circle cx="12" cy="12" r="10" />
					<line x1="15" y1="9" x2="9" y2="15" />
					<line x1="9" y1="9" x2="15" y2="15" />
				</svg>
			{:else}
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
					<line x1="18" y1="6" x2="6" y2="18" />
					<line x1="6" y1="6" x2="18" y2="18" />
				</svg>
			{/if}
		</div>

		<span class="task-state-label">{stateLabel}</span>

		{#if totalSteps > 0}
			<span class="task-step-count">
				{completedSteps}/{totalSteps} steps
			</span>
		{/if}

		<div class="task-header-actions">
			{#if isActive && oncancel}
				<button
					type="button"
					class="cancel-button"
					onclick={oncancel}
					aria-label="Cancel agent task"
				>
					Cancel
				</button>
			{/if}

			{#if totalSteps > 0}
				<button
					type="button"
					class="toggle-steps-button"
					onclick={toggleSteps}
					aria-expanded={stepsExpanded}
					aria-label={stepsExpanded ? 'Collapse steps' : 'Expand steps'}
				>
					<svg
						class="toggle-chevron"
						class:expanded={stepsExpanded}
						width="12"
						height="12"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						aria-hidden="true"
					>
						<polyline points="6 9 12 15 18 9" />
					</svg>
				</button>
			{/if}
		</div>
	</div>

	{#if stepsExpanded && totalSteps > 0}
		<div class="task-steps" role="list" aria-label="Task steps">
			{#each steps as step (step.step)}
				<div role="listitem">
					<TaskStepItem {step} />
				</div>
			{/each}
		</div>
	{/if}
</div>

<style>
	.agent-task-progress {
		background: var(--color-surface-sunken);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		overflow: hidden;
	}

	.agent-task-progress.active {
		border-color: var(--color-feedback-info-border, var(--color-accent));
	}

	.agent-task-progress.completed {
		border-color: var(--color-feedback-success-border);
	}

	.agent-task-progress.failed {
		border-color: var(--color-feedback-error-border);
	}

	.agent-task-progress.cancelled {
		border-color: var(--color-feedback-warning-border, var(--color-border-default));
	}

	.task-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		min-height: var(--space-10);
	}

	.task-state-indicator {
		flex-shrink: 0;
		display: flex;
		align-items: center;
	}

	.active .task-state-indicator {
		color: var(--color-feedback-info-fg, var(--color-accent));
	}

	.completed .task-state-indicator {
		color: var(--color-feedback-success-fg);
	}

	.failed .task-state-indicator {
		color: var(--color-feedback-error-fg);
	}

	.cancelled .task-state-indicator {
		color: var(--color-text-tertiary);
	}

	.task-state-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.task-step-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
	}

	.task-header-actions {
		margin-left: auto;
		display: flex;
		align-items: center;
		gap: var(--space-1);
	}

	.cancel-button {
		padding: var(--space-1) var(--space-2);
		border: 1px solid var(--color-feedback-error-border);
		border-radius: var(--radius-sm);
		background: transparent;
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.cancel-button:hover {
		background: var(--color-feedback-error-bg);
	}

	.cancel-button:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.toggle-steps-button {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-6);
		height: var(--space-6);
		border: none;
		border-radius: var(--radius-sm);
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.toggle-steps-button:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.toggle-steps-button:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.toggle-chevron {
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.toggle-chevron.expanded {
		transform: rotate(180deg);
	}

	.task-steps {
		border-top: 1px solid var(--color-border-subtle);
		padding: var(--space-2) var(--space-1);
	}

	@media (prefers-reduced-motion: reduce) {
		.cancel-button,
		.toggle-steps-button,
		.toggle-chevron {
			transition: none;
		}
	}
</style>
