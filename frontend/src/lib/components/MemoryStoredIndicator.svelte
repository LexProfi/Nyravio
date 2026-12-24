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

	interface StoredFact {
		label: string;
		fact: string;
		category?: string;
	}

	const storedFacts: StoredFact[] = $derived.by(() => {
		const facts: StoredFact[] = [];
		for (const tc of toolCalls) {
			const label = memoryOutcome(tc)?.change;
			if (label && tc.status === 'completed') {
				try {
					const args = JSON.parse(tc.arguments);
					const fact = tc.name === 'forget' ? args.description : args.fact;
					if (typeof fact === 'string' && fact) {
						facts.push({
							fact,
							label,
							category: typeof args.category === 'string' ? args.category : undefined
						});
					}
				} catch {
					// malformed args, skip
				}
			}
		}
		return facts;
	});

	let expandedIndex = $state(-1);

	function toggleExpand(index: number) {
		expandedIndex = expandedIndex === index ? -1 : index;
	}

	function truncate(text: string, maxLen: number): string {
		if (text.length <= maxLen) return text;
		return text.slice(0, maxLen) + '...';
	}
</script>

{#if storedFacts.length > 0}
	<div class="memory-stored-indicators" role="status" aria-live="off" aria-label="Memory updates">
		{#each storedFacts as fact, i (i)}
			<button
				class="memory-stored-pill"
				class:expanded={expandedIndex === i}
				onclick={() => toggleExpand(i)}
				aria-expanded={expandedIndex === i}
			>
				<svg class="memory-icon" viewBox="0 0 16 16" width="14" height="14" aria-hidden="true">
					<path
						fill="currentColor"
						d="M8 1a2 2 0 0 1 2 2v1h1a2 2 0 0 1 2 2v1a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h1V3a2 2 0 0 1 2-2zM6 12h4v1.5a.5.5 0 0 1-.5.5h-3a.5.5 0 0 1-.5-.5V12zm-1-1h6a1 1 0 0 0 1-1H4a1 1 0 0 0 1 1z"
					/>
				</svg>
				<span class="memory-label">{fact.label}</span>
				{#if expandedIndex === i}
					<span class="memory-fact-full">{fact.fact}</span>
				{:else}
					<span class="memory-fact-summary">{truncate(fact.fact, 60)}</span>
				{/if}
				{#if fact.category}
					<span class="memory-category">{fact.category}</span>
				{/if}
			</button>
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
		cursor: pointer;
		text-align: left;
		width: fit-content;
		max-width: 100%;
		transition: background var(--duration-fast) var(--ease-out);
	}

	.memory-stored-pill:hover {
		background: var(--color-success-subtle-hover, rgba(34, 197, 94, 0.14));
	}

	.memory-stored-pill.expanded {
		align-items: flex-start;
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

	.memory-fact-summary,
	.memory-fact-full {
		color: var(--color-text-secondary);
		overflow-wrap: anywhere;
		min-width: 0;
	}

	.memory-fact-summary {
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.memory-category {
		flex-shrink: 0;
		padding: 0 var(--space-1);
		border-radius: var(--radius-sm);
		background: var(--color-surface-sunken);
		color: var(--color-text-tertiary);
		font-size: 0.7rem;
		text-transform: capitalize;
	}
</style>
