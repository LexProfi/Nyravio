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
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';

	let { content, isStreaming = false }: { content: string; isStreaming?: boolean } = $props();

	let manualToggle: boolean | null = $state(null);
	let prevStreaming = false;
	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;

	const thinkingPref = $derived(preferencesStore.preferences.thinkingBlockDefault);
	const tokenEstimate = $derived(Math.round(content.length / 4));

	const expanded = $derived.by(() => {
		if (manualToggle !== null) return manualToggle;
		if (thinkingPref === 'ALWAYS_EXPANDED') return true;
		if (thinkingPref === 'ALWAYS_COLLAPSED') return false;
		return isStreaming;
	});

	$effect(() => {
		if (isStreaming && !prevStreaming) {
			manualToggle = null;
		} else if (!isStreaming && prevStreaming) {
			manualToggle = null;
		}
		prevStreaming = isStreaming;
	});

	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
	});

	function toggle() {
		manualToggle = !expanded;
	}

	function copyContent() {
		navigator.clipboard.writeText(content).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}
</script>

<div class="thinking-block" class:expanded>
	<div class="thinking-header">
		<button
			type="button"
			class="toggle-btn"
			onclick={toggle}
			aria-expanded={expanded}
			aria-label={expanded ? 'Collapse thinking' : 'Expand thinking'}
		>
			<svg
				class="chevron"
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				aria-hidden="true"
			>
				<polyline points="9 18 15 12 9 6" />
			</svg>
			<span class="thinking-label">
				Thinking
				{#if isStreaming}
					<span class="streaming-dot"></span>
				{/if}
			</span>
			<span class="token-count">{tokenEstimate} tokens</span>
		</button>
		{#if expanded}
			<button
				type="button"
				class="copy-thinking"
				onclick={copyContent}
				aria-label="Copy thinking content"
			>
				{#if copied}
					<svg
						width="12"
						height="12"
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
						width="12"
						height="12"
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
		{/if}
	</div>
	{#if expanded}
		<div class="thinking-content">
			<pre>{content}</pre>
		</div>
	{/if}
</div>

<style>
	.thinking-block {
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: var(--color-surface-sunken);
		margin-bottom: var(--space-3);
		overflow: hidden;
		transition:
			border-color var(--duration-normal) var(--ease-in-out),
			background-color var(--duration-normal) var(--ease-in-out);
	}

	.thinking-header {
		display: flex;
		align-items: center;
		gap: var(--space-1);
	}

	.toggle-btn {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		flex: 1;
		padding: var(--space-2) var(--space-3);
		border: none;
		background: transparent;
		cursor: pointer;
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
		font-family: var(--font-sans);
		text-align: left;
		transition: color var(--duration-fast) var(--ease-out);
	}

	.toggle-btn:hover {
		color: var(--color-text-primary);
	}

	.toggle-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.chevron {
		flex-shrink: 0;
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.expanded .chevron {
		transform: rotate(90deg);
	}

	.thinking-label {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		font-weight: var(--font-weight-medium);
	}

	.streaming-dot {
		width: 6px;
		height: 6px;
		border-radius: var(--radius-full);
		background: var(--color-accent-base);
		animation: pulse 1.2s ease-in-out infinite;
	}

	@keyframes pulse {
		0%,
		100% {
			opacity: 0.4;
		}
		50% {
			opacity: 1;
		}
	}

	.token-count {
		color: var(--color-text-tertiary);
		font-size: var(--font-size-xs);
		margin-left: auto;
	}

	.copy-thinking {
		display: flex;
		align-items: center;
		justify-content: center;
		padding: var(--space-1);
		border: none;
		background: transparent;
		color: var(--color-text-tertiary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		margin-left: var(--space-1);
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.copy-thinking:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.copy-thinking:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.thinking-content {
		max-height: 25rem;
		overflow-y: auto;
		padding: 0 var(--space-3) var(--space-3);
		border-top: 1px solid var(--color-border-subtle);
	}

	.thinking-content pre {
		margin: 0;
		padding-top: var(--space-3);
		white-space: pre-wrap;
		word-break: break-word;
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-secondary);
	}

	@media (prefers-reduced-motion: reduce) {
		.streaming-dot {
			animation: none;
			opacity: 1;
		}

		.chevron {
			transition: none;
		}
	}
</style>
