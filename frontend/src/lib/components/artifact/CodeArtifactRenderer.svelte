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
	import { highlightCode } from '#lib/highlight/service.ts';

	let {
		code,
		language,
		isStreaming
	}: {
		code: string;
		language: string | null;
		isStreaming: boolean;
	} = $props();

	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;
	let highlightedHtml = $state<string | null>(null);

	const lines = $derived(code.split('\n'));

	$effect(() => {
		const currentCode = code;
		const currentLang = language;
		const streaming = isStreaming;
		let cancelled = false;

		if (streaming || !currentLang) {
			highlightedHtml = null;
			return;
		}

		highlightCode(currentCode, currentLang)
			.then((html) => {
				if (!cancelled) highlightedHtml = html;
			})
			.catch(() => {
				if (!cancelled) highlightedHtml = null;
			});

		return () => {
			cancelled = true;
		};
	});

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

<div class="code-renderer">
	<div class="code-header">
		<span class="lang-label">{language ?? 'plaintext'}</span>
		<button
			type="button"
			class="copy-btn"
			onclick={copyCode}
			aria-label={copied ? 'Copied' : 'Copy code'}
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
	<div class="code-content">
		<div class="code-body">
			<div class="line-numbers" aria-hidden="true">
				<!-- eslint-disable-next-line @typescript-eslint/no-unused-vars -->
				{#each Array.from({ length: lines.length }) as _, i (i)}
					<span>{i + 1}</span>
				{/each}
			</div>
			{#if highlightedHtml}
				<!-- eslint-disable-next-line svelte/no-at-html-tags -- XSS-safe: shiki generates only span tags with style attributes from code tokens -->
				<pre class="syntax-hl"><code>{@html highlightedHtml}</code></pre>
			{:else}
				<pre><code
						>{code}{#if isStreaming}<span class="streaming-cursor" aria-hidden="true"
							></span>{/if}</code
					></pre>
			{/if}
		</div>
	</div>
</div>

<style>
	.code-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
	}

	.code-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface-sunken);
		border-bottom: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		flex-shrink: 0;
	}

	.lang-label {
		text-transform: lowercase;
		color: var(--color-text-tertiary);
	}

	.code-content {
		flex: 1;
		overflow: auto;
	}

	.code-body {
		display: flex;
		min-height: 100%;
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
		font-size: var(--font-size-xs);
		line-height: var(--line-height-relaxed);
	}

	.line-numbers span {
		line-height: var(--line-height-relaxed);
	}

	pre {
		margin: 0;
		padding: var(--space-3);
		flex: 1;
		min-width: 0;
		white-space: pre;
		tab-size: 4;
		line-height: var(--line-height-relaxed);
		background: transparent;
	}

	code {
		font-family: inherit;
		font-size: inherit;
		color: var(--color-text-primary);
		white-space: pre;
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
