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
	import { memoryOutcome } from '#lib/memory/outcome.ts';
	import type { ToolCallInfo } from '#lib/chat/types.ts';

	let { toolCalls = [] }: { toolCalls?: ToolCallInfo[] } = $props();

	const changes = $derived.by(() => {
		const confirmed = new Map<string, string>();
		for (const call of toolCalls) {
			const change = memoryOutcome(call)?.change;
			if (change && call.status === 'completed') confirmed.set(call.id, change);
		}
		return [...confirmed];
	});
</script>

{#if changes.length}
	<div class="memory-stored-indicators" role="status" aria-live="off" aria-label="Memory updates">
		{#each changes as [id, label] (id)}
			<span class="memory-stored-pill">
				<svg class="memory-icon" viewBox="0 0 16 16" width="14" height="14" aria-hidden="true">
					<path
						fill="currentColor"
						d="M8 1a2 2 0 0 1 2 2v1h1a2 2 0 0 1 2 2v1a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h1V3a2 2 0 0 1 2-2zM6 12h4v1.5a.5.5 0 0 1-.5.5h-3a.5.5 0 0 1-.5-.5V12zm-1-1h6a1 1 0 0 0 1-1H4a1 1 0 0 0 1 1z"
					/>
				</svg>
				<span class="memory-label">{label}</span>
			</span>
		{/each}
	</div>
{/if}

<style>
	.memory-stored-indicators {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		margin-bottom: var(--space-2);
	}

	.memory-stored-pill {
		display: inline-flex;
		align-items: flex-start;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-2);
		border-radius: var(--radius-md);
		background: var(--color-success-subtle, rgba(34, 197, 94, 0.08));
		border: 1px solid var(--color-success-border, rgba(34, 197, 94, 0.2));
		color: var(--color-success-default, #16a34a);
		font-size: var(--font-size-xs);
		line-height: var(--line-height-normal);
		text-align: left;
		width: fit-content;
		max-width: 100%;
	}

	.memory-icon {
		flex-shrink: 0;
		margin-top: 1px;
	}

	.memory-label {
		font-weight: var(--font-weight-semibold);
		white-space: nowrap;
		flex-shrink: 0;
	}
</style>
