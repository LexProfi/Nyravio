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
	import type { ToolCallInfo } from '#lib/chat/types.ts';
	import Spinner from './Spinner.svelte';

	// eslint-disable-next-line @typescript-eslint/no-unused-vars
	let { toolCall, isStreaming = false }: { toolCall: ToolCallInfo; isStreaming?: boolean } =
		$props();

	let expanded = $state(false);
	let now = $state(Date.now());

	const detailId = $derived(`tool-detail-${toolCall.id ?? toolCall.index}`);
	const isRunning = $derived(toolCall.status === 'running' || toolCall.status === 'pending');
	const isFailed = $derived(toolCall.status === 'failed');

	const elapsed = $derived.by(() => {
		const start = toolCall.startedAt || now;
		const end = toolCall.completedAt ?? now;
		return ((end - start) / 1000).toFixed(1);
	});

	const parsedArgs = $derived.by(() => {
		if (!toolCall.arguments) return null;
		try {
			return JSON.parse(toolCall.arguments);
		} catch {
			return null;
		}
	});

	$effect(() => {
		if (isFailed) expanded = true;
	});

	$effect(() => {
		if (!isRunning) return;
		const id = setInterval(() => {
			now = Date.now();
		}, 100);
		return () => clearInterval(id);
	});

	function toggle() {
		expanded = !expanded;
	}
</script>

<div class="tool-call-block" class:expanded class:failed={isFailed}>
	<button
		type="button"
		class="tool-header"
		onclick={toggle}
		aria-expanded={expanded}
		aria-controls={expanded ? detailId : undefined}
	>
		<svg
			class="toggle-chevron"
			class:expanded
			width="12"
			height="12"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			aria-hidden="true"
		>
			<polyline points="9 18 15 12 9 6" />
		</svg>

		<span class="tool-name">{toolCall.name}</span>

		<span
			class="status-badge"
			class:running={isRunning}
			class:completed={toolCall.status === 'completed'}
			class:failed={isFailed}
		>
			{#if isRunning}
				<Spinner size="sm" />
			{/if}
			{toolCall.status}
		</span>

		<span class="elapsed-time">{elapsed}s</span>
	</button>

	{#if expanded}
		<div class="tool-detail" id={detailId}>
			<div class="detail-section">
				<span class="detail-label">Input</span>
				{#if parsedArgs}
					<pre class="detail-content">{JSON.stringify(parsedArgs, null, 2)}</pre>
				{:else if toolCall.arguments}
					<pre class="detail-content">{toolCall.arguments}</pre>
				{:else}
					<span class="detail-empty">No arguments</span>
				{/if}
			</div>

			{#if toolCall.result}
				<div class="detail-section">
					<span class="detail-label">Output</span>
					<pre class="detail-content">{toolCall.result}</pre>
				</div>
			{/if}

			{#if toolCall.error}
				<div class="detail-section error-section">
					<span class="detail-label">Error</span>
					<pre class="detail-content error-content">{toolCall.error}</pre>
				</div>
			{/if}

			{#if !toolCall.result && !toolCall.error && isRunning}
				<div class="detail-section">
					<span class="detail-empty">Awaiting result…</span>
				</div>
			{/if}
		</div>
	{/if}
</div>

<style>
	.tool-call-block {
		background: var(--color-surface-sunken);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		overflow: hidden;
	}

	.tool-call-block.failed {
		border-color: var(--color-feedback-error-border);
	}

	.tool-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		width: 100%;
		padding: var(--space-2) var(--space-3);
		border: none;
		background: none;
		cursor: pointer;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		text-align: left;
		min-height: var(--space-10);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.tool-header:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.tool-header:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.toggle-chevron {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.toggle-chevron.expanded {
		transform: rotate(90deg);
	}

	.tool-name {
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.status-badge {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		white-space: nowrap;
		text-transform: capitalize;
	}

	.status-badge.running {
		background: var(--color-feedback-info-bg);
		color: var(--color-feedback-info-fg);
	}

	.status-badge.completed {
		background: var(--color-feedback-success-bg);
		color: var(--color-feedback-success-fg);
	}

	.status-badge.failed {
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
	}

	.elapsed-time {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
	}

	.tool-detail {
		border-top: 1px solid var(--color-border-subtle);
		padding: var(--space-3);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.detail-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.detail-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wide);
	}

	.detail-content {
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-primary);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
		padding: var(--space-2);
		margin: 0;
		overflow-x: auto;
		white-space: pre-wrap;
		word-break: break-word;
		max-height: 18.75rem;
		overflow-y: auto;
	}

	.error-section .detail-label {
		color: var(--color-feedback-error-fg);
	}

	.error-content {
		border-color: var(--color-feedback-error-border);
		color: var(--color-feedback-error-fg);
	}

	.detail-empty {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
		font-style: italic;
	}

	@media (prefers-reduced-motion: reduce) {
		.tool-header,
		.toggle-chevron {
			transition: none;
		}
	}
</style>
