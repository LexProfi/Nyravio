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
	import { renderMarkdown } from '#lib/chat/markdown.ts';

	let {
		content,
		isStreaming
	}: {
		content: string;
		isStreaming: boolean;
	} = $props();

	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;

	const rendered = $derived(renderMarkdown(content));

	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
	});

	function copyContent() {
		navigator.clipboard.writeText(content).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}
</script>

<div class="markdown-renderer">
	<div class="markdown-header">
		<span class="doc-label">Document</span>
		<button
			type="button"
			class="copy-btn"
			onclick={copyContent}
			aria-label={copied ? 'Copied' : 'Copy content'}
		>
			{#if copied}
				<svg
					width="13"
					height="13"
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
				Copied
			{:else}
				<svg
					width="13"
					height="13"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<rect x="9" y="9" width="13" height="13" rx="2" ry="2" />
					<path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" />
				</svg>
				Copy
			{/if}
		</button>
	</div>
	<div class="markdown-content">
		<!-- eslint-disable-next-line svelte/no-at-html-tags -->
		{@html rendered.html}{#if isStreaming}<span
				class="streaming-cursor"
				aria-hidden="true"
				aria-live="off"></span>{/if}
	</div>
</div>

<style>
	.markdown-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.markdown-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		font-weight: var(--font-weight-medium);
		flex-shrink: 0;
	}

	.doc-label {
		color: var(--color-text-tertiary);
	}

	.copy-btn {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		font-size: var(--font-size-xs);
		border-radius: var(--radius-sm);
		font-family: var(--font-sans);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.copy-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.copy-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.markdown-content {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-4);
		font-size: var(--font-size-base);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-primary);
	}

	.markdown-content :global(p) {
		margin: 0 0 var(--space-3) 0;
	}

	.markdown-content :global(p:last-child) {
		margin-bottom: 0;
	}

	.markdown-content :global(h1),
	.markdown-content :global(h2),
	.markdown-content :global(h3) {
		margin: var(--space-4) 0 var(--space-2) 0;
		font-weight: var(--font-weight-semibold);
	}

	.markdown-content :global(h4),
	.markdown-content :global(h5),
	.markdown-content :global(h6) {
		margin: var(--space-3) 0 var(--space-1_5) 0;
		font-weight: var(--font-weight-semibold);
	}

	.markdown-content :global(code) {
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		padding: var(--space-0_5) var(--space-1);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-sm);
	}

	.markdown-content :global(a) {
		color: var(--color-accent-text);
		text-decoration: underline;
	}

	.markdown-content :global(blockquote) {
		margin: var(--space-3) 0;
		padding: var(--space-1) var(--space-4);
		border-left: 3px solid var(--color-border-default);
		color: var(--color-text-secondary);
	}

	.markdown-content :global(ul),
	.markdown-content :global(ol) {
		margin: var(--space-2) 0;
		padding-left: var(--space-6);
	}

	.markdown-content :global(li) {
		margin-bottom: var(--space-1);
	}

	.markdown-content :global(hr) {
		border: none;
		border-top: 1px solid var(--color-border-subtle);
		margin: var(--space-4) 0;
	}

	.markdown-content :global(strong) {
		font-weight: var(--font-weight-semibold);
	}

	.streaming-cursor {
		display: inline-block;
		width: 2px;
		height: 1em;
		background: var(--color-accent-base);
		vertical-align: text-bottom;
		margin-left: 1px;
		animation: blink 1s step-end infinite;
	}

	@keyframes blink {
		0%,
		100% {
			opacity: 1;
		}
		50% {
			opacity: 0;
		}
	}
</style>
