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
	import { activity, elapsedTime } from '#lib/chat/activity.ts';
	import type { ToolCallInfo, ResponsePhase } from '#lib/chat/types.ts';
	let {
		phase,
		webRequested = false,
		toolCalls,
		startedAt,
		oncancel
	}: {
		phase: ResponsePhase;
		webRequested?: boolean;
		toolCalls: ToolCallInfo[];
		startedAt: number;
		oncancel?: () => void;
	} = $props();
	const current = $derived(activity(phase, toolCalls, startedAt));
	let clock = $state(0);
	let visible = $state(false);
	// Derive elapsed time from the conversation, including time spent in another chat.
	$effect(() => {
		const operation = current;
		if (!operation) {
			visible = false;
			return;
		}
		const delay = phase === 'tools' ? 180 : 0;
		let timer: ReturnType<typeof setTimeout>;
		function tick(start: number) {
			const now = Date.now();
			const age = Math.max(0, now - start);
			visible = age >= delay;
			clock = now;
			timer = setTimeout(() => tick(start), age < delay ? delay - age : 1000 - (age % 1000));
		}
		tick(operation.start);
		return () => clearTimeout(timer);
	});
</script>

{#if current && visible}
	<div class="status-indicator" class:streaming-wait={phase !== 'tools'}>
		<span class="signal" aria-hidden="true"></span>
		<span role="status" aria-atomic="true"
			>{webRequested && (phase === 'waiting' || phase === 'slow')
				? 'Requesting web search…'
				: current.label}</span
		>
		<span class="elapsed-time" aria-live="off">{elapsedTime(clock - current.start)}</span>
		{#if phase === 'slow'}<button type="button" onclick={oncancel}>Cancel</button>{/if}
	</div>
{/if}

<style>
	.status-indicator {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		min-height: 1.6rem;
		max-width: 100%;
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
		line-height: 1.45;
		overflow-wrap: anywhere;
	}
	.signal {
		flex: none;
		width: 0.75rem;
		height: 0.75rem;
		border-radius: 50%;
		border: 2px solid color-mix(in oklch, var(--color-accent) 20%, transparent);
		border-top-color: var(--color-accent);
		border-right-color: var(--color-accent-base);
	}
	@media (prefers-reduced-motion: no-preference) {
		.signal {
			animation: orbit 1.6s linear infinite;
		}
	}
	@keyframes orbit {
		to {
			transform: rotate(1turn);
		}
	}
	.elapsed-time {
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
		flex: none;
		font-size: var(--font-size-xs);
	}
	button {
		color: var(--color-accent-base);
		font: inherit;
		cursor: pointer;
		background: none;
		border: 0;
		padding: 0;
	}
</style>
