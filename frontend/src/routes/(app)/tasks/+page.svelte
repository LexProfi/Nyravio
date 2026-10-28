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
	import { onMount } from 'svelte';
	import { goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { agentTaskStore } from '#lib/agent/store.svelte.ts';
	import { taskStateLabel } from '#lib/agent/types.ts';
	import type { AgentTaskInfo, TaskState } from '#lib/agent/types.ts';
	import { formatRelativeTime } from '#lib/utils/time.ts';
	import Spinner from '#lib/components/Spinner.svelte';
	import Button from '#lib/components/Button.svelte';

	const STATE_OPTIONS: { value: string; label: string }[] = [
		{ value: '', label: 'All states' },
		{ value: 'RUNNING', label: 'Running' },
		{ value: 'COMPLETED', label: 'Completed' },
		{ value: 'FAILED', label: 'Failed' },
		{ value: 'CANCELLED', label: 'Cancelled' },
		{ value: 'QUEUED', label: 'Queued' }
	];

	onMount(() => {
		agentTaskStore.loadTasks();
	});

	function handleStateFilter(e: Event) {
		const value = (e.target as HTMLSelectElement).value;
		agentTaskStore.setStateFilter(value);
		agentTaskStore.loadTasks(0);
	}

	function handlePageChange(page: number) {
		agentTaskStore.loadTasks(page);
	}

	function durationDisplay(task: AgentTaskInfo): string | null {
		if (!task.startedAt) return null;
		const start = new Date(task.startedAt).getTime();
		const end = task.completedAt ? new Date(task.completedAt).getTime() : Date.now();
		const ms = end - start;
		if (ms < 1000) return `${ms}ms`;
		if (ms < 60_000) return `${(ms / 1000).toFixed(1)}s`;
		return `${Math.floor(ms / 60_000)}m ${Math.round((ms % 60_000) / 1000)}s`;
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
</script>

<div class="tasks-page">
	<div class="tasks-header">
		<button
			type="button"
			class="back-btn"
			onclick={() => goto('/')}
			aria-label="Back to conversations"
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
		<div class="tasks-header-text">
			<h1 class="tasks-title">Task History</h1>
			{#if agentTaskStore.totalElements > 0}
				<span class="tasks-count">{agentTaskStore.totalElements} tasks</span>
			{/if}
		</div>
	</div>

	<div class="tasks-toolbar">
		<select
			class="state-filter"
			value={agentTaskStore.stateFilter}
			onchange={handleStateFilter}
			aria-label="Filter by state"
		>
			{#each STATE_OPTIONS as opt (opt.value)}
				<option value={opt.value}>{opt.label}</option>
			{/each}
		</select>
	</div>

	{#if agentTaskStore.isLoading && agentTaskStore.tasks.length === 0}
		<div class="tasks-loading">
			<Spinner size="md" />
		</div>
	{:else if agentTaskStore.error}
		<div class="tasks-error">{agentTaskStore.error}</div>
	{:else if agentTaskStore.tasks.length === 0}
		<div class="tasks-empty">
			<svg
				width="48"
				height="48"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="1.5"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<rect x="3" y="3" width="18" height="18" rx="2" />
				<path d="M9 12l2 2 4-4" />
			</svg>
			<p>No tasks found</p>
		</div>
	{:else}
		<div class="tasks-list">
			{#each agentTaskStore.tasks as task (task.id)}
				<a class="task-row" href={resolve('/(app)/tasks/[id]', { id: task.id })}>
					<span class="task-state {stateClass(task.state)}">
						{taskStateLabel(task.state)}
					</span>
					<div class="task-info">
						<span class="task-id" title={task.id}>{task.id.slice(0, 8)}</span>
						{#if task.modelId}
							<span class="task-model">{task.modelId}</span>
						{/if}
					</div>
					<div class="task-metrics">
						<span class="task-metric" title="Iterations">{task.iterationCount} iter</span>
						<span class="task-metric" title="Tool calls">{task.totalToolCalls} tools</span>
						{#if durationDisplay(task)}
							<span class="task-metric">{durationDisplay(task)}</span>
						{/if}
					</div>
					<span class="task-time">{formatRelativeTime(task.createdAt)}</span>
				</a>
			{/each}
		</div>

		{#if agentTaskStore.totalPages > 1}
			<div class="tasks-pagination">
				<Button
					variant="ghost"
					size="sm"
					disabled={agentTaskStore.currentPage === 0}
					onclick={() => handlePageChange(agentTaskStore.currentPage - 1)}
				>
					Previous
				</Button>
				<span class="tasks-pagination-info">
					Page {agentTaskStore.currentPage + 1} of {agentTaskStore.totalPages}
				</span>
				<Button
					variant="ghost"
					size="sm"
					disabled={agentTaskStore.currentPage >= agentTaskStore.totalPages - 1}
					onclick={() => handlePageChange(agentTaskStore.currentPage + 1)}
				>
					Next
				</Button>
			</div>
		{/if}
	{/if}
</div>

<style>
	.tasks-page {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow-y: auto;
		padding: var(--space-4);
		max-width: 800px;
		margin: 0 auto;
		width: 100%;
	}

	.tasks-header {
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

	.tasks-header-text {
		display: flex;
		align-items: baseline;
		gap: var(--space-2);
		min-width: 0;
	}

	.tasks-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.tasks-count {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		white-space: nowrap;
	}

	.tasks-toolbar {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		margin-bottom: var(--space-3);
	}

	.state-filter {
		padding: var(--space-1_5) var(--space-3);
		border-radius: var(--radius-md);
		border: 1px solid var(--color-border-default);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-size: var(--font-size-sm);
		font-family: inherit;
		cursor: pointer;
	}

	.state-filter:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.tasks-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-12) 0;
	}

	.tasks-error {
		text-align: center;
		padding: var(--space-8) 0;
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.tasks-empty {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-12) 0;
		color: var(--color-text-tertiary);
	}

	.tasks-empty p {
		margin: 0;
		font-size: var(--font-size-sm);
	}

	.tasks-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.task-row {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-3);
		border-radius: var(--radius-md);
		cursor: pointer;
		text-decoration: none;
		color: inherit;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.task-row:hover {
		background-color: var(--color-state-hover-bg);
	}

	.task-row:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.task-state {
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		white-space: nowrap;
		background: var(--color-surface-elevated);
		color: var(--color-text-tertiary);
		min-width: 5rem;
		text-align: center;
	}

	.task-state.state-active {
		background: var(--color-feedback-info-bg);
		color: var(--color-feedback-info-fg);
	}

	.task-state.state-completed {
		background: var(--color-feedback-success-bg);
		color: var(--color-feedback-success-fg);
	}

	.task-state.state-failed {
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
	}

	.task-state.state-cancelled {
		background: var(--color-surface-elevated);
		color: var(--color-text-tertiary);
	}

	.task-info {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		min-width: 0;
		flex: 1;
	}

	.task-id {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		font-family: var(--font-mono);
	}

	.task-model {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.task-metrics {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.task-metric {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
	}

	.task-time {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
		flex-shrink: 0;
	}

	.tasks-pagination {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-3);
		padding: var(--space-4) 0;
	}

	.tasks-pagination-info {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
	}

	@media (prefers-reduced-motion: reduce) {
		.back-btn,
		.task-row {
			transition: none;
		}
	}
</style>
