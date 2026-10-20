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
	import { onDestroy } from 'svelte';
	import { highlightCode } from '#lib/chat/highlight.ts';

	let {
		code,
		language = '',
		searchQuery = '',
		matchStartIndex = 0,
		activeMatchIndex = -1
	}: {
		code: string;
		language?: string;
		searchQuery?: string;
		matchStartIndex?: number;
		activeMatchIndex?: number;
	} = $props();

	const highlighted = $derived(
		searchQuery ? highlightCode(code, searchQuery, matchStartIndex, activeMatchIndex) : null
	);

	let copied = $state(false);
	let expanded = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;

	const lines = $derived(code.split('\n'));
	const showLineNumbers = $derived(lines.length >= 3);
	const isLong = $derived(lines.length > 40);

	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
	});

	function copyCode() {
		navigator.clipboard.writeText(code).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}
</script>

<div class="code-block" class:expanded class:collapsed={isLong && !expanded}>
	<div class="code-header">
		{#if language}
			<span class="code-lang">{language}</span>
		{/if}
		<button
			type="button"
			class="copy-btn"
			onclick={copyCode}
			aria-label={copied ? 'Copied' : 'Copy code'}
		>
			{#if copied}
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					aria-hidden="true"
				>
					<polyline points="20 6 9 17 4 12" />
				</svg>
			{:else}
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					aria-hidden="true"
				>
					<rect x="9" y="9" width="13" height="13" rx="2" ry="2" />
					<path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
				</svg>
			{/if}
		</button>
	</div>
	<div class="code-body">
		{#if showLineNumbers}
			<div class="line-numbers" aria-hidden="true">
				<!-- eslint-disable-next-line @typescript-eslint/no-unused-vars -->
				{#each Array.from({ length: lines.length }) as _, i (i)}
					<span>{i + 1}</span>
				{/each}
			</div>
		{/if}
		<pre><code
				>{#if highlighted}{#each highlighted.segments as seg, si (si)}{#if seg.isMatch}<mark
								class="code-search-match"
								class:code-search-match-active={seg.isActive}
								data-match-global={seg.globalIndex}>{seg.text}</mark
							>{:else}{seg.text}{/if}{/each}{:else}{code}{/if}</code
			></pre>
	</div>
	{#if isLong}
		<button
			type="button"
			class="expand-btn"
			onclick={() => (expanded = !expanded)}
			aria-expanded={expanded}
		>
			{expanded ? 'Collapse' : `Show all (${lines.length} lines)`}
		</button>
	{/if}
</div>

<style>
	.code-block {
		position: relative;
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: var(--color-surface-sunken);
		overflow: hidden;
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-relaxed);
	}

	.code-block.collapsed .code-body {
		max-height: 400px;
		overflow: hidden;
	}

	.code-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-1_5) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		min-height: var(--space-8);
	}

	.code-lang {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		text-transform: lowercase;
	}

	.copy-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		padding: var(--space-1);
		border: none;
		background: transparent;
		color: var(--color-text-tertiary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		margin-left: auto;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.copy-btn:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.copy-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.code-body {
		display: flex;
		overflow-x: auto;
	}

	.line-numbers {
		display: flex;
		flex-direction: column;
		padding: var(--space-3) 0;
		padding-left: var(--space-3);
		padding-right: var(--space-2);
		text-align: right;
		color: var(--color-text-disabled);
		user-select: none;
		flex-shrink: 0;
	}

	.line-numbers span {
		line-height: var(--line-height-relaxed);
	}

	pre {
		margin: 0;
		padding: var(--space-3);
		flex: 1;
		min-width: 0;
	}

	code {
		font-family: inherit;
		font-size: inherit;
		color: var(--color-text-primary);
		white-space: pre;
	}

	.expand-btn {
		display: block;
		width: 100%;
		padding: var(--space-2);
		border: none;
		border-top: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		color: var(--color-accent-text);
		font-size: var(--font-size-sm);
		cursor: pointer;
		font-family: var(--font-sans);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.expand-btn:hover {
		background: var(--color-state-hover-bg);
	}

	.expand-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.code-search-match {
		background: oklch(0.85 0.12 85);
		border-radius: 2px;
		color: inherit;
	}

	.code-search-match-active {
		background: oklch(0.72 0.16 55);
		color: oklch(0.15 0 0);
	}

	:global([data-theme='dark']) .code-search-match {
		background: oklch(0.45 0.1 85);
	}

	:global([data-theme='dark']) .code-search-match-active {
		background: oklch(0.6 0.14 55);
		color: oklch(0.98 0 0);
	}
</style>
