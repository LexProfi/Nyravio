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
	import { goto } from '$app/navigation';
	import { toast } from 'svelte-sonner';
	import { agentTaskStore } from '#lib/agent/store.svelte.ts';
	import { taskStateLabel, isActiveState } from '#lib/agent/types.ts';
	import type { TaskState } from '#lib/agent/types.ts';
	import { formatAbsoluteTime } from '#lib/utils/time.ts';
	import Spinner from '#lib/components/Spinner.svelte';
	import Button from '#lib/components/Button.svelte';
	import TaskDetailStepItem from '#lib/components/TaskDetailStepItem.svelte';

	let { data }: { data: { taskId: string } } = $props();

	const taskId = $derived(data.taskId);
	const task = $derived(agentTaskStore.selectedTask);
	const steps = $derived(agentTaskStore.selectedTaskSteps);
	const isActive = $derived(task ? isActiveState(task.state) : false);

	let cancelling = $state(false);
	let now = $state(Date.now());

	$effect(() => {
		const id = taskId;
		agentTaskStore.loadTask(id);
		agentTaskStore.loadTaskSteps(id);
	});

	$effect(() => {
		if (!task) return;
		if (task.id !== taskId) return;
		if (!isActiveState(task.state)) return;
		const cleanup = agentTaskStore.subscribeToTaskEvents(task.id);
		return cleanup;
	});

	// Tick once per second while the task is active for live duration display
	$effect(() => {
		if (!isActive) return;
		const interval = setInterval(() => {
			now = Date.now();
		}, 1000);
		return () => clearInterval(interval);
	});

	const durationDisplay = $derived.by(() => {
		if (!task?.startedAt) return null;
		const start = new Date(task.startedAt).getTime();
		const end = task.completedAt ? new Date(task.completedAt).getTime() : now;
		const ms = end - start;
		if (ms < 1000) return `${ms}ms`;
		if (ms < 60_000) return `${(ms / 1000).toFixed(1)}s`;
		return `${Math.floor(ms / 60_000)}m ${Math.round((ms % 60_000) / 1000)}s`;
	});

	async function handleCancel() {
		if (cancelling || !task) return;
		cancelling = true;
		const success = await agentTaskStore.cancelTask(task.id);
		if (success) {
			toast.success('Task cancelled');
		} else {
			toast.error('Failed to cancel task');
		}
		cancelling = false;
	}

	function stateClass(state: TaskState): string {
		switch (state) {
			case 'RUNNING':
			case 'QUEUED':
			case 'WAITING_FOR_APPROVAL':
				return 'state-active';
			case 'COMPLETED':
				return 'state-completed';
			case 'FAILED':
				return 'state-failed';
			case 'CANCELLED':
				return 'state-cancelled';
			default:
				return '';
		}
	}
	const inputTokens = $derived(task && reportedCount(task.totalInputTokens, task.inputUsage));
	const outputTokens = $derived(task && reportedCount(task.totalOutputTokens, task.outputUsage));
	function reportedCount(value: number, coverage?: string) {
		if (coverage === 'UNAVAILABLE' || (!coverage && value === 0)) return null;
		return (coverage === 'COMPLETE' ? '' : '≥') + value.toLocaleString();
	}
</script>

<div class="task-detail-page">
	<div class="task-detail-header">
		<button
			type="button"
			class="back-btn"
			onclick={() => goto('/tasks')}
			aria-label="Back to task history"
		>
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
				<line x1="19" y1="12" x2="5" y2="12" />
				<polyline points="12 19 5 12 12 5" />
			</svg>
		</button>
		<h1 class="task-detail-title">Task Detail</h1>
	</div>

	{#if agentTaskStore.isLoading && !task}
		<div class="task-detail-loading">
			<Spinner size="md" />
		</div>
	{:else if agentTaskStore.error && !task}
		<div class="task-detail-error">{agentTaskStore.error}</div>
	{:else if task}
		<div class="task-summary">
			<div class="task-summary-row">
				<span class="task-state-badge {stateClass(task.state)}">
					{#if isActive}
						<Spinner size="sm" />
					{/if}
					{taskStateLabel(task.state)}
				</span>
				<span class="task-id-display" title={task.id}>{task.id.slice(0, 12)}</span>
			</div>

			<div class="task-meta">
				{#if task.modelId}
					<div class="meta-item">
						<span class="meta-label">Model</span>
						<span class="meta-value">{task.modelId}</span>
					</div>
				{/if}
				<div class="meta-item">
					<span class="meta-label">Mode</span>
					<span class="meta-value">{task.executionMode}</span>
				</div>
				<div class="meta-item">
					<span class="meta-label">Iterations</span>
					<span class="meta-value">{task.iterationCount} / {task.maxIterations}</span>
				</div>
				<div class="meta-item">
					<span class="meta-label">Tool calls</span>
					<span class="meta-value">{task.totalToolCalls} / {task.maxToolCalls}</span>
				</div>
				{#if inputTokens || outputTokens}
					<div class="meta-item">
						<span class="meta-label">Tokens</span>
						<span class="meta-value token-counts">
							<span title="Input tokens">{inputTokens ?? '—'} in</span>
							<span class="token-sep">/</span>
							<span title="Output tokens">{outputTokens ?? '—'} out</span>
						</span>
					</div>
				{/if}
				{#if durationDisplay}
					<div class="meta-item">
						<span class="meta-label">Duration</span>
						<span class="meta-value">{durationDisplay}</span>
					</div>
				{/if}
				{#if task.startedAt}
					<div class="meta-item">
						<span class="meta-label">Started</span>
						<span class="meta-value">{formatAbsoluteTime(task.startedAt)}</span>
					</div>
				{/if}
				{#if task.completedAt}
					<div class="meta-item">
						<span class="meta-label">Finished</span>
						<span class="meta-value">{formatAbsoluteTime(task.completedAt)}</span>
					</div>
				{/if}
			</div>

			{#if task.errorDetail}
				<div class="task-error-box">
					<span class="task-error-label">Error</span>
					<pre class="task-error-content">{task.errorDetail}</pre>
				</div>
			{/if}

			{#if task.cancellationReason}
				<div class="task-cancel-box">
					<span class="task-cancel-label">Cancellation reason</span>
					<p class="task-cancel-content">{task.cancellationReason}</p>
				</div>
			{/if}

			<div class="task-actions">
				{#if isActive}
					<Button variant="destructive" size="sm" disabled={cancelling} onclick={handleCancel}>
						{cancelling ? 'Cancelling...' : 'Cancel task'}
					</Button>
				{/if}
				<Button variant="ghost" size="sm" onclick={() => goto(`/chat/${task.threadId}`)}>
					Go to thread
				</Button>
			</div>
		</div>

		<div class="steps-section">
			<h2 class="steps-title">
				Steps
				{#if steps.length > 0}
					<span class="steps-count">{steps.length}</span>
				{/if}
			</h2>

			{#if agentTaskStore.isLoadingSteps && steps.length === 0}
				<div class="steps-loading">
					<Spinner size="sm" />
				</div>
			{:else if steps.length === 0}
				<p class="steps-empty">No steps recorded yet.</p>
			{:else}
				<div class="steps-timeline">
					{#each steps as step (step.id)}
						<TaskDetailStepItem {step} />
					{/each}
				</div>
			{/if}
		</div>
	{/if}
</div>

<style>
	.task-detail-page {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow-y: auto;
		padding: var(--space-4);
		max-width: 800px;
		margin: 0 auto;
		width: 100%;
	}

	.task-detail-header {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		margin-bottom: var(--space-4);
	}

	.back-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border-radius: var(--radius-md);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		flex-shrink: 0;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.back-btn:hover {
		background-color: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.back-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.task-detail-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.task-detail-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-12) 0;
	}

	.task-detail-error {
		text-align: center;
		padding: var(--space-8) 0;
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.task-summary {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
		padding: var(--space-4);
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		border: 1px solid var(--color-border-subtle);
		margin-bottom: var(--space-4);
	}

	.task-summary-row {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}

	.task-state-badge {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-2);
		border-radius: var(--radius-full);
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		white-space: nowrap;
		background: var(--color-surface);
		color: var(--color-text-tertiary);
	}

	.task-state-badge.state-active {
		background: var(--color-feedback-info-bg);
		color: var(--color-feedback-info-fg);
	}

	.task-state-badge.state-completed {
		background: var(--color-feedback-success-bg);
		color: var(--color-feedback-success-fg);
	}

	.task-state-badge.state-failed {
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
	}

	.task-state-badge.state-cancelled {
		background: var(--color-surface);
		color: var(--color-text-tertiary);
	}

	.task-id-display {
		font-size: var(--font-size-sm);
		font-family: var(--font-mono);
		color: var(--color-text-tertiary);
	}

	.task-meta {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
		gap: var(--space-2);
	}

	.meta-item {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.meta-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: 0.05em;
		font-weight: var(--font-weight-medium);
	}

	.meta-value {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		font-variant-numeric: tabular-nums;
	}

	.token-counts {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
	}

	.token-sep {
		color: var(--color-text-tertiary);
	}

	.task-error-box {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		padding: var(--space-3);
		background: var(--color-feedback-error-bg);
		border-radius: var(--radius-md);
	}

	.task-error-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-feedback-error-fg);
		text-transform: uppercase;
		letter-spacing: 0.05em;
	}

	.task-error-content {
		font-size: var(--font-size-sm);
		color: var(--color-feedback-error-fg);
		margin: 0;
		white-space: pre-wrap;
		word-break: break-word;
		font-family: var(--font-mono);
	}

	.task-cancel-box {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		padding: var(--space-3);
		background: var(--color-surface);
		border-radius: var(--radius-md);
		border: 1px solid var(--color-border-subtle);
	}

	.task-cancel-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: 0.05em;
	}

	.task-cancel-content {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: 0;
	}

	.task-actions {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding-top: var(--space-1);
	}

	.steps-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.steps-title {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.steps-count {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		min-width: var(--space-5);
		height: var(--space-5);
		border-radius: var(--radius-full);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-bold);
		font-variant-numeric: tabular-nums;
		background: var(--color-surface-elevated);
		color: var(--color-text-tertiary);
		padding: 0 var(--space-1);
	}

	.steps-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-8) 0;
	}

	.steps-empty {
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
		text-align: center;
		padding: var(--space-8) 0;
		margin: 0;
	}

	.steps-timeline {
		display: flex;
		flex-direction: column;
	}

	@media (prefers-reduced-motion: reduce) {
		.back-btn {
			transition: none;
		}
	}
</style>
