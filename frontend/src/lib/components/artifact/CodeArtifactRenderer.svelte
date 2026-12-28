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
	import { themeStore } from '#lib/theme/store.svelte.ts';

	let {
		code,
		source,
		language,
		isStreaming,
		isEditing = false,
		onstartedit,
		oncontentchange
	}: {
		code: string;
		source?: string;
		language: string | null;
		isStreaming: boolean;
		isEditing?: boolean;
		onstartedit?: () => void;
		oncontentchange?: (content: string) => void;
	} = $props();

	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;
	let highlightedHtml = $state<string | null>(null);
	let wordWrap = $state(false);

	const lines = $derived(code.split('\n'));
	const isDark = $derived(themeStore.resolved === 'dark');
	const canEdit = $derived(!isStreaming && onstartedit !== undefined);

	$effect(() => {
		const currentCode = code;
		const currentLang = language;
		const streaming = isStreaming;
		const editing = isEditing;
		let cancelled = false;

		if (streaming || !currentLang || editing) {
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
		navigator.clipboard.writeText(source ?? code).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}

	function toggleWordWrap() {
		wordWrap = !wordWrap;
	}
</script>

<div class="code-renderer">
	<div class="code-header">
		<span class="lang-label">{language ?? 'plaintext'}</span>
		<div class="header-controls">
			{#if isEditing}
				<button
					type="button"
					class="header-action-btn"
					onclick={toggleWordWrap}
					aria-label={wordWrap ? 'Disable word wrap' : 'Enable word wrap'}
					title={wordWrap ? 'Disable word wrap' : 'Word wrap'}
					class:active={wordWrap}
				>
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
						<polyline points="4 7 4 4 20 4 20 7" />
						<line x1="9" y1="20" x2="15" y2="20" />
						<line x1="12" y1="4" x2="12" y2="20" />
					</svg>
				</button>
			{/if}
			{#if canEdit && !isEditing}
				<button
					type="button"
					class="header-action-btn edit-btn"
					onclick={onstartedit}
					aria-label="Edit code"
					title="Edit"
				>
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
						<path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7" />
						<path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z" />
					</svg>
					Edit
				</button>
			{/if}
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
	</div>
	{#if isEditing}
		{#await import('./CodeEditor.svelte')}
			<div class="editor-loading-fallback" aria-label="Loading editor" aria-busy="true">
				<div class="shimmer" style="width: 80%"></div>
				<div class="shimmer" style="width: 60%"></div>
				<div class="shimmer" style="width: 70%"></div>
			</div>
		{:then CodeEditorModule}
			<CodeEditorModule.default
				code={source ?? code}
				{language}
				dark={isDark}
				{wordWrap}
				onchange={oncontentchange}
			/>
		{/await}
	{:else}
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
	{/if}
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

	.header-controls {
		display: flex;
		align-items: center;
		gap: var(--space-1);
	}

	.header-action-btn {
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

	.header-action-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.header-action-btn.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-base);
	}

	.header-action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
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

	.edit-btn {
		color: var(--color-accent-emphasis);
	}

	.edit-btn:hover {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-base);
	}

	.editor-loading-fallback {
		display: flex;
		flex-direction: column;
		padding: var(--space-4);
		gap: var(--space-3);
		flex: 1;
	}

	.shimmer {
		height: var(--space-4);
		background: linear-gradient(
			90deg,
			var(--color-surface-sunken) 25%,
			var(--color-surface-elevated) 50%,
			var(--color-surface-sunken) 75%
		);
		background-size: 200% 100%;
		animation: shimmer 1.5s ease-in-out infinite;
		border-radius: var(--radius-sm);
	}

	@keyframes shimmer {
		0% {
			background-position: 200% 0;
		}
		100% {
			background-position: -200% 0;
		}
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
