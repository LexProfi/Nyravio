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
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
	import { MediaQuery } from 'svelte/reactivity';
	import { onDestroy } from 'svelte';
	import { highlightCode as searchHighlightCode } from '#lib/chat/highlight.ts';
	import { highlightHtmlText } from '#lib/chat/highlight.ts';
	import { highlightCode as syntaxHighlight } from '#lib/highlight/service.ts';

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

	let highlightedHtml = $state<string | null>(null);

	$effect(() => {
		const currentCode = code;
		const currentLang = language;
		let cancelled = false;

		if (!currentLang) {
			highlightedHtml = null;
			return;
		}

		syntaxHighlight(currentCode, currentLang)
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

	const searchHighlighted = $derived(
		searchQuery ? searchHighlightCode(code, searchQuery, matchStartIndex, activeMatchIndex) : null
	);

	const searchOverShiki = $derived.by(() => {
		if (!searchQuery || !highlightedHtml) return null;
		const result = highlightHtmlText(
			highlightedHtml,
			searchQuery,
			matchStartIndex,
			activeMatchIndex
		);
		return result.matchCount > 0 ? result : null;
	});

	let copyStatus = $state<'idle' | 'copied' | 'error'>('idle');
	let expanded = $state(false);
	const narrow =
		typeof globalThis.matchMedia === 'function' ? new MediaQuery('(max-width: 480px)') : null;
	let wrapPreference = $state<boolean>();
	const wordWrap = $derived(wrapPreference ?? narrow?.current ?? false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;

	const lines = $derived(code.split('\n'));
	const showLineNumbers = $derived(lines.length >= 3);
	const isLong = $derived(lines.length > 40);

	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
	});

	async function copyCode() {
		if (copyTimeout) clearTimeout(copyTimeout);

		if (!navigator.clipboard?.writeText) {
			copyStatus = 'error';
			copyTimeout = setTimeout(() => {
				copyStatus = 'idle';
			}, 2000);
			return;
		}

		try {
			await navigator.clipboard.writeText(code);
			copyStatus = 'copied';
		} catch {
			copyStatus = 'error';
		}

		copyTimeout = setTimeout(() => {
			copyStatus = 'idle';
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
			class="wrap-btn"
			onclick={() => (wrapPreference = !wordWrap)}
			aria-label={wordWrap ? 'Disable word wrap' : 'Enable word wrap'}
			aria-pressed={wordWrap}
			title={wordWrap ? 'Disable word wrap' : 'Enable word wrap'}
		>
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<line x1="3" y1="6" x2="21" y2="6" />
				<path d="M3 12h15a3 3 0 1 1 0 6h-4" />
				<polyline points="16 16 14 18 16 20" />
				<line x1="3" y1="18" x2="10" y2="18" />
			</svg>
		</button>
		<button
			type="button"
			class="copy-btn"
			class:copy-error={copyStatus === 'error'}
			onclick={copyCode}
			aria-label={copyStatus === 'copied'
				? 'Copied'
				: copyStatus === 'error'
					? 'Failed to copy'
					: 'Copy code'}
			title={copyStatus === 'copied'
				? 'Copied'
				: copyStatus === 'error'
					? 'Failed to copy'
					: 'Copy code'}
		>
			{#if copyStatus === 'copied'}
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
			{:else if copyStatus === 'error'}
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					aria-hidden="true"
				>
					<line x1="18" y1="6" x2="6" y2="18" />
					<line x1="6" y1="6" x2="18" y2="18" />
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
	<div
		data-code-theme={preferencesStore.preferences.codeBlockTheme}
		class="code-body"
		class:word-wrap={wordWrap}
	>
		{#if showLineNumbers}
			<div class="line-numbers" aria-hidden="true">
				<!-- eslint-disable-next-line @typescript-eslint/no-unused-vars -->
				{#each Array.from({ length: lines.length }) as _, i (i)}
					<span>{i + 1}</span>
				{/each}
			</div>
		{/if}
		<!-- eslint-disable svelte/no-at-html-tags -- XSS-safe: shiki generates only span tags with style attributes from code tokens; search marks are generated from escaped text -->
		{#if searchQuery && searchOverShiki}
			<pre class="syntax-hl"><code>{@html searchOverShiki.html}</code></pre>
		{:else if searchQuery && searchHighlighted}
			<pre><code
					>{#each searchHighlighted.segments as seg, si (si)}{#if seg.isMatch}<mark
								class="code-search-match"
								class:code-search-match-active={seg.isActive}
								data-match-global={seg.globalIndex}>{seg.text}</mark
							>{:else}{seg.text}{/if}{/each}</code
				></pre>
		{:else if highlightedHtml}
			<pre class="syntax-hl"><code>{@html highlightedHtml}</code></pre>
		{:else}
			<pre><code>{code}</code></pre>
		{/if}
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
		min-width: 0;
		max-width: 100%;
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

	.copy-btn.copy-error {
		color: var(--color-feedback-error-fg);
	}

	.code-body {
		display: flex;
		overflow-x: auto;
	}

	.code-body.word-wrap {
		overflow-x: visible;
	}

	.code-body.word-wrap code {
		white-space: pre-wrap;
		word-break: normal;
		overflow-wrap: anywhere;
	}

	.wrap-btn {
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

	.wrap-btn:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.wrap-btn[aria-pressed='true'] {
		color: var(--color-accent-base);
	}

	.wrap-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.line-numbers {
		display: flex;
		flex-direction: column;
		padding: var(--space-3) 0;
		padding-left: var(--space-3);
		padding-right: var(--space-2);
		text-align: right;
		color: var(--color-text-tertiary);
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
		background: transparent;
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
		color: var(--color-link);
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
		background: var(--color-search-match-bg);
		border-radius: var(--radius-sm);
		color: inherit;
	}

	.code-search-match-active {
		background: var(--color-search-match-active-bg);
		color: var(--color-search-match-active-fg);
	}

	@media (pointer: coarse) {
		.copy-btn {
			min-width: var(--space-10);
			min-height: var(--space-10);
		}
	}

	/* Search marks injected via {@html} from highlightHtmlText over shiki output */
	.code-body :global(.chat-search-match) {
		background: var(--color-search-match-bg);
		border-radius: var(--radius-sm);
		color: inherit;
	}

	.code-body :global(.chat-search-match-active) {
		background: var(--color-search-match-active-bg);
		color: var(--color-search-match-active-fg);
	}
</style>
