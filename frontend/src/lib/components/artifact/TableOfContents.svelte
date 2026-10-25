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
	import type { TiptapHeading } from '#lib/artifact/tiptap-service.ts';
	let {
		headings,
		visible = false,
		onnavigate
	}: {
		headings: TiptapHeading[];
		visible?: boolean;
		onnavigate?: (pos: number) => void;
	} = $props();

	let collapsed = $state(false);

	function handleClick(pos: number) {
		onnavigate?.(pos);
	}

	function indentStyle(level: number): string {
		const indent = (level - 1) * 12;
		return `padding-left: ${indent}px`;
	}
</script>

{#if visible}
	<div class="toc-panel" class:collapsed aria-label="Table of contents">
		<div class="toc-header">
			<span class="toc-title">Contents</span>
			<button
				type="button"
				class="toc-toggle"
				aria-label={collapsed ? 'Expand table of contents' : 'Collapse table of contents'}
				aria-expanded={!collapsed}
				onclick={() => (collapsed = !collapsed)}
			>
				<svg
					width="12"
					height="12"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
					class="chevron"
					class:rotated={collapsed}
				>
					<polyline points="6 9 12 15 18 9" />
				</svg>
			</button>
		</div>
		{#if !collapsed}
			<nav class="toc-list" aria-label="Document headings">
				{#each headings as heading (heading.pos)}
					<button
						type="button"
						class="toc-item toc-h{heading.level}"
						style={indentStyle(heading.level)}
						onclick={() => handleClick(heading.pos)}
					>
						{heading.text}
					</button>
				{/each}
				{#if headings.length === 0}
					<span class="toc-empty">No headings</span>
				{/if}
			</nav>
		{/if}
	</div>
{/if}

<style>
	.toc-panel {
		width: 200px;
		min-width: 200px;
		border-right: 1px solid var(--color-border-subtle);
		background: var(--color-surface-default);
		display: flex;
		flex-direction: column;
		overflow: hidden;
		flex-shrink: 0;
	}

	.toc-panel.collapsed {
		width: auto;
		min-width: auto;
	}

	.toc-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.toc-title {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: 0.05em;
	}

	.toc-toggle {
		display: flex;
		align-items: center;
		justify-content: center;
		width: 20px;
		height: 20px;
		padding: 0;
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.toc-toggle:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-secondary);
	}

	.toc-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}

	.chevron {
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.chevron.rotated {
		transform: rotate(-90deg);
	}

	.toc-list {
		overflow-y: auto;
		padding: var(--space-1_5) var(--space-2);
		flex: 1;
	}

	.toc-item {
		display: block;
		width: 100%;
		text-align: left;
		padding: var(--space-1) var(--space-1_5);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		font-family: var(--font-sans);
		line-height: var(--line-height-snug);
		cursor: pointer;
		border-radius: var(--radius-sm);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.toc-item:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.toc-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -1px;
	}

	.toc-h1 {
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.toc-h2 {
		font-weight: var(--font-weight-medium);
	}

	.toc-empty {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		padding: var(--space-1) var(--space-1_5);
	}
</style>
