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
	import { onMount } from 'svelte';
	import type { Editor } from '@tiptap/core';
	import { createTiptapEditor } from '#lib/artifact/tiptap-service.ts';
	import { themeStore } from '#lib/theme/store.svelte.ts';

	let {
		content,
		editable = false,
		isStreaming = false,
		onchange,
		onfocus,
		onblur,
		oneditor
	}: {
		content: string;
		editable?: boolean;
		isStreaming?: boolean;
		onchange?: (markdown: string) => void;
		onfocus?: () => void;
		onblur?: () => void;
		oneditor?: (editor: Editor | null) => void;
	} = $props();

	let containerEl: HTMLDivElement | undefined = $state();
	let editor: Editor | null = $state(null);
	let loading = $state(true);
	let lastContentFromProp = '';

	const isDark = $derived(themeStore.resolved === 'dark');
	const effectiveEditable = $derived(editable && !isStreaming);

	onMount(() => {
		let destroyed = false;

		if (!containerEl) return;

		const initial = content;
		createTiptapEditor({
			element: containerEl,
			content: initial,
			editable: effectiveEditable,
			onUpdate: (md) => {
				lastContentFromProp = md;
				onchange?.(md);
			},
			onFocus: () => {
				onfocus?.();
			},
			onBlur: () => {
				onblur?.();
			}
		}).then((ed) => {
			if (destroyed) {
				ed.destroy();
				return;
			}
			editor = ed;
			lastContentFromProp = initial;
			loading = false;
			oneditor?.(ed);
		});

		return () => {
			destroyed = true;
			if (editor) {
				oneditor?.(null);
				editor.destroy();
				editor = null;
			}
		};
	});

	// Sync content prop into editor (streaming updates, external changes)
	$effect(() => {
		const c = content;
		const ed = editor;
		if (!ed) return;
		// Only update if content came from outside (not from our own onUpdate)
		if (c !== lastContentFromProp) {
			lastContentFromProp = c;
			const { from, to } = ed.state.selection;
			ed.commands.setContent(c, { emitUpdate: false });
			// Restore selection if still in range (prevents cursor jump during streaming)
			const maxPos = ed.state.doc.content.size;
			if (from <= maxPos && to <= maxPos) {
				ed.commands.setTextSelection({ from, to });
			}
		}
	});

	// Sync editable state
	$effect(() => {
		const want = effectiveEditable;
		const ed = editor;
		if (ed && ed.isEditable !== want) {
			ed.setEditable(want, false);
		}
	});

	// Sync dark mode class
	$effect(() => {
		const dark = isDark;
		const el = containerEl;
		if (!el) return;
		el.classList.toggle('dark', dark);
	});

	function handleKeyDown(e: KeyboardEvent) {
		e.stopPropagation();
	}
</script>

<!-- svelte-ignore a11y_no_static_element_interactions -->
<div
	class="rich-doc-editor"
	class:streaming={isStreaming}
	class:dark={isDark}
	onkeydown={handleKeyDown}
>
	{#if loading}
		<div class="editor-loading" aria-label="Loading editor" aria-busy="true">
			<div class="shimmer" style="width: 85%"></div>
			<div class="shimmer" style="width: 65%"></div>
			<div class="shimmer" style="width: 75%"></div>
			<div class="shimmer" style="width: 55%"></div>
			<div class="shimmer" style="width: 70%"></div>
		</div>
	{/if}
	<div class="editor-container" class:hidden={loading} bind:this={containerEl}></div>
	{#if isStreaming && !loading}
		<span class="streaming-cursor" aria-hidden="true" aria-live="off"></span>
	{/if}
</div>

<style>
	.rich-doc-editor {
		display: flex;
		flex-direction: column;
		flex: 1;
		min-height: 0;
		overflow: hidden;
		position: relative;
	}

	.editor-container {
		flex: 1;
		min-height: 0;
		overflow-y: auto;
	}

	.editor-container.hidden {
		display: none;
	}

	/* ProseMirror core styles */
	.editor-container :global(.ProseMirror) {
		padding: var(--space-4) var(--space-5);
		outline: none;
		min-height: 100%;
		font-size: var(--font-size-base);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
	}

	.editor-container :global(.ProseMirror p) {
		margin: 0 0 var(--space-3) 0;
	}

	.editor-container :global(.ProseMirror p:last-child) {
		margin-bottom: 0;
	}

	/* Headings */
	.editor-container :global(.ProseMirror h1) {
		font-size: var(--font-size-2xl);
		margin: var(--space-5) 0 var(--space-3) 0;
		font-weight: var(--font-weight-bold);
		line-height: var(--line-height-tight);
	}

	.editor-container :global(.ProseMirror h2) {
		font-size: var(--font-size-xl);
		margin: var(--space-5) 0 var(--space-2) 0;
		font-weight: var(--font-weight-semibold);
		line-height: var(--line-height-tight);
	}

	.editor-container :global(.ProseMirror h3) {
		font-size: var(--font-size-lg);
		margin: var(--space-4) 0 var(--space-2) 0;
		font-weight: var(--font-weight-semibold);
		line-height: var(--line-height-snug);
	}

	.editor-container :global(.ProseMirror h4),
	.editor-container :global(.ProseMirror h5),
	.editor-container :global(.ProseMirror h6) {
		font-size: var(--font-size-base);
		margin: var(--space-3) 0 var(--space-1_5) 0;
		font-weight: var(--font-weight-semibold);
	}

	.editor-container :global(.ProseMirror h1:first-child),
	.editor-container :global(.ProseMirror h2:first-child),
	.editor-container :global(.ProseMirror h3:first-child) {
		margin-top: 0;
	}

	/* Inline formatting */
	.editor-container :global(.ProseMirror strong) {
		font-weight: var(--font-weight-semibold);
	}

	.editor-container :global(.ProseMirror code) {
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		padding: var(--space-0_5) var(--space-1);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-sm);
	}

	.editor-container :global(.ProseMirror a) {
		color: var(--color-link);
		text-decoration: underline;
		cursor: pointer;
	}

	.editor-container :global(.ProseMirror a:hover) {
		color: var(--color-accent-base);
	}

	/* Lists */
	.editor-container :global(.ProseMirror ul),
	.editor-container :global(.ProseMirror ol) {
		margin: var(--space-2) 0;
		padding-left: var(--space-6);
	}

	.editor-container :global(.ProseMirror li) {
		margin-bottom: var(--space-1);
	}

	.editor-container :global(.ProseMirror li p) {
		margin: 0;
	}

	/* Blockquotes */
	.editor-container :global(.ProseMirror blockquote) {
		margin: var(--space-3) 0;
		padding: var(--space-1) var(--space-4);
		border-left: 3px solid var(--color-border-default);
		color: var(--color-text-secondary);
	}

	/* Code blocks */
	.editor-container :global(.ProseMirror .rich-doc-code-block) {
		margin: var(--space-3) 0;
		padding: var(--space-3) var(--space-4);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-relaxed);
		overflow-x: auto;
	}

	.editor-container :global(.ProseMirror .rich-doc-code-block code) {
		padding: 0;
		background: none;
		border-radius: 0;
		font-size: inherit;
	}

	/* Horizontal rules */
	.editor-container :global(.ProseMirror hr) {
		border: none;
		border-top: 1px solid var(--color-border-subtle);
		margin: var(--space-4) 0;
	}

	/* Images */
	.editor-container :global(.ProseMirror img) {
		max-width: 100%;
		height: auto;
		border-radius: var(--radius-sm);
	}

	/* Tables */
	.editor-container :global(.ProseMirror table) {
		width: 100%;
		border-collapse: collapse;
		margin: var(--space-3) 0;
		font-size: var(--font-size-sm);
	}

	.editor-container :global(.ProseMirror th),
	.editor-container :global(.ProseMirror td) {
		border: 1px solid var(--color-border-subtle);
		padding: var(--space-1_5) var(--space-2);
	}

	.editor-container :global(.ProseMirror th) {
		background: var(--color-surface-sunken);
		font-weight: var(--font-weight-semibold);
		text-align: left;
	}

	/* Placeholder */
	.editor-container :global(.ProseMirror p.is-editor-empty:first-child::before) {
		content: attr(data-placeholder);
		float: left;
		color: var(--color-text-tertiary);
		pointer-events: none;
		height: 0;
	}

	/* Streaming indicator */
	.streaming-cursor {
		display: inline-block;
		width: 2px;
		height: 1em;
		background: var(--color-accent-base);
		vertical-align: text-bottom;
		margin-left: 1px;
		position: absolute;
		bottom: var(--space-4);
		right: var(--space-5);
		animation: blink 1s step-end infinite;
	}

	/* Loading shimmer */
	.editor-loading {
		display: flex;
		flex-direction: column;
		padding: var(--space-4) var(--space-5);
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
