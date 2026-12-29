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
	import { downloadSource, MAX_DISPLAY_SIZE } from './artifact-format';
	import type { Editor } from '@tiptap/core';
	import { renderMarkdown } from '#lib/chat/markdown.ts';
	import { themeStore } from '#lib/theme/store.svelte.ts';
	import { getHeadings, countWords, type TiptapHeading } from '#lib/artifact/tiptap-service.ts';
	import RichDocumentEditor from './RichDocumentEditor.svelte';
	import RichDocumentToolbar from './RichDocumentToolbar.svelte';
	import TableOfContents from './TableOfContents.svelte';

	let {
		content,
		source,
		isStreaming,
		type = 'document',
		isEditing = false,
		onstartedit,
		oncontentchange
	}: {
		content: string;
		source?: string;
		isStreaming: boolean;
		type?: string;
		isEditing?: boolean;
		onstartedit?: () => void;
		oncontentchange?: (content: string) => void;
	} = $props();

	let copied = $state(false);
	let copyTimeout: ReturnType<typeof setTimeout> | null = null;
	let showSource = $state(false);

	const isRichDocument = $derived(type === 'rich_document');
	const isFormatted = $derived(type === 'formatted_document');
	const label = $derived(
		type === 'plain_document'
			? 'Document source'
			: isRichDocument
				? 'Rich Document'
				: isFormatted
					? 'Formatted Document'
					: 'Document'
	);
	const rendered = $derived(renderMarkdown(content));
	const isDark = $derived(themeStore.resolved === 'dark');
	const canEdit = $derived(!isStreaming && onstartedit !== undefined);

	const localEditContent = $derived(source ?? content);
	const largeSource = $derived(isEditing && localEditContent.length > MAX_DISPLAY_SIZE);

	const editPreviewRendered = $derived(isEditing ? renderMarkdown(localEditContent) : null);

	// Rich document: Tiptap editor instance and toolbar visibility
	let tiptapEditor: Editor | null = $state(null);
	let toolbarVisible = $state(false);
	let blurTimeout: ReturnType<typeof setTimeout> | null = null;

	const TOC_WORD_THRESHOLD = 3000;

	const headings: TiptapHeading[] = $derived.by(() => {
		if (!isRichDocument || !tiptapEditor) return [];
		// Re-derive when content changes (content is reactive)
		void content;
		return getHeadings(tiptapEditor);
	});

	const showToc = $derived(
		isRichDocument && headings.length > 0 && countWords(content) >= TOC_WORD_THRESHOLD
	);

	function handleEditorInstance(ed: Editor | null) {
		tiptapEditor = ed;
	}

	function handleRichFocus() {
		if (blurTimeout) {
			clearTimeout(blurTimeout);
			blurTimeout = null;
		}
		toolbarVisible = true;
	}

	function handleRichBlur() {
		// Delay to prevent flicker when focus moves between editor and toolbar
		blurTimeout = setTimeout(() => {
			toolbarVisible = false;
		}, 150);
	}

	function handleTocNavigate(pos: number) {
		if (!tiptapEditor) return;
		tiptapEditor.commands.focus();
		const resolvedPos = tiptapEditor.state.doc.resolve(pos);
		const node = resolvedPos.nodeAfter;
		if (node) {
			const el = tiptapEditor.view.nodeDOM(pos) as HTMLElement | null;
			el?.scrollIntoView({ behavior: 'smooth', block: 'start' });
		}
	}

	function handleEditChange(newContent: string) {
		oncontentchange?.(newContent);
	}

	onDestroy(() => {
		if (copyTimeout) clearTimeout(copyTimeout);
		if (blurTimeout) clearTimeout(blurTimeout);
	});

	function copyContent() {
		navigator.clipboard.writeText(source ?? content).catch(() => {});
		copied = true;
		if (copyTimeout) clearTimeout(copyTimeout);
		copyTimeout = setTimeout(() => {
			copied = false;
		}, 2000);
	}

	function downloadDocument() {
		downloadSource(localEditContent, 'document', type, null, isStreaming);
	}
</script>

<div class="markdown-renderer">
	<div class="markdown-header">
		<span class="doc-label">{label}</span>
		<div class="header-actions">
			{#if isFormatted || isRichDocument}
				<button
					type="button"
					class="header-action-btn"
					disabled={largeSource}
					onclick={() => (showSource = !showSource)}
					aria-label={showSource ? 'Show preview' : 'View source'}
				>
					{#if showSource}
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
							<path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
							<circle cx="12" cy="12" r="3" />
						</svg>
						Preview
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
							<polyline points="16 18 22 12 16 6" />
							<polyline points="8 6 2 12 8 18" />
						</svg>
						Source
					{/if}
				</button>
			{/if}
			{#if isFormatted || isRichDocument || type === 'plain_document'}
				<button
					type="button"
					class="header-action-btn"
					onclick={downloadDocument}
					aria-label={type === 'plain_document' ? 'Download source' : 'Download as markdown'}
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
						<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
						<polyline points="7 10 12 15 17 10" />
						<line x1="12" y1="15" x2="12" y2="3" />
					</svg>
					Download
				</button>
			{/if}
			{#if canEdit && !isEditing}
				<button
					type="button"
					class="header-action-btn edit-btn"
					onclick={() => {
						if (isFormatted) showSource = true;
						onstartedit?.();
					}}
					aria-label="Edit"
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
				class="header-action-btn"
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
	</div>
	{#if isRichDocument}
		{#if showSource || largeSource}
			{#if isEditing}
				{#await import('./CodeEditor.svelte')}
					<div class="editor-loading-fallback" aria-label="Loading editor" aria-busy="true">
						<div class="shimmer" style="width: 80%"></div>
						<div class="shimmer" style="width: 60%"></div>
						<div class="shimmer" style="width: 70%"></div>
					</div>
				{:then CodeEditorModule}
					<CodeEditorModule.default
						code={localEditContent}
						language="markdown"
						dark={isDark}
						wordWrap={true}
						onchange={handleEditChange}
					/>
				{/await}
			{:else}
				<div class="source-content">
					<pre class="source-pre"><code>{content}</code>{#if isStreaming}<span
								class="streaming-cursor"
								aria-hidden="true"
								aria-live="off"></span>{/if}</pre>
				</div>
			{/if}
		{:else}
			{#if isEditing}
				<RichDocumentToolbar editor={tiptapEditor} visible={toolbarVisible} />
			{/if}
			<div class="rich-doc-body">
				<TableOfContents {headings} visible={showToc} onnavigate={handleTocNavigate} />
				<RichDocumentEditor
					content={isEditing ? localEditContent : content}
					editable={isEditing}
					{isStreaming}
					onchange={handleEditChange}
					onfocus={handleRichFocus}
					onblur={handleRichBlur}
					oneditor={handleEditorInstance}
				/>
			</div>
		{/if}
	{:else if isEditing}
		{#if isFormatted && !showSource && !largeSource}
			<div class="markdown-content">
				<!-- eslint-disable-next-line svelte/no-at-html-tags -->
				{@html editPreviewRendered?.html ?? ''}
			</div>
		{:else}
			{#await import('./CodeEditor.svelte')}
				<div class="editor-loading-fallback" aria-label="Loading editor" aria-busy="true">
					<div class="shimmer" style="width: 80%"></div>
					<div class="shimmer" style="width: 60%"></div>
					<div class="shimmer" style="width: 70%"></div>
				</div>
			{:then CodeEditorModule}
				<CodeEditorModule.default
					code={localEditContent}
					language="markdown"
					dark={isDark}
					wordWrap={true}
					onchange={handleEditChange}
				/>
			{/await}
		{/if}
	{:else if type === 'plain_document' || (showSource && isFormatted)}
		<div class="source-content">
			<pre class="source-pre"><code>{content}</code>{#if isStreaming}<span
						class="streaming-cursor"
						aria-hidden="true"
						aria-live="off"></span>{/if}</pre>
		</div>
	{:else}
		<div class="markdown-content">
			<!-- eslint-disable-next-line svelte/no-at-html-tags -->
			{@html rendered.html}{#if isStreaming}<span
					class="streaming-cursor"
					aria-hidden="true"
					aria-live="off"
				></span>{/if}
		</div>
	{/if}
</div>

<style>
	.markdown-renderer {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow: hidden;
	}

	.rich-doc-body {
		display: flex;
		flex: 1;
		min-height: 0;
		overflow: hidden;
	}

	.markdown-header {
		display: flex;
		flex-wrap: wrap;
		row-gap: var(--space-1);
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

	.header-actions {
		display: flex;
		flex-wrap: wrap;
		row-gap: var(--space-1);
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

	.header-action-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.source-content {
		flex: 1;
		overflow: auto;
	}

	.source-pre {
		margin: 0;
		padding: var(--space-4);
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-primary);
		white-space: pre-wrap;
		word-break: break-word;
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
		color: var(--color-link);
		text-decoration: underline;
	}

	.markdown-content :global(blockquote) {
		margin: var(--space-3) 0;
		padding: var(--space-1) var(--space-4);
		border-left: 3px solid var(--color-border-default);
		color: var(--color-text-secondary);
	}

	.markdown-content :global(ul) {
		list-style: disc;
	}
	.markdown-content :global(ol) {
		list-style: decimal;
	}
	.markdown-content :global(ul),
	.markdown-content :global(ol) {
		margin: var(--space-2) 0;
		padding-left: var(--space-6);
	}

	.markdown-content :global(li) {
		margin-bottom: var(--space-1);
	}

	.markdown-content :global(table) {
		width: 100%;
		border-collapse: collapse;
		margin: var(--space-3) 0;
		font-size: var(--font-size-sm);
	}

	.markdown-content :global(th),
	.markdown-content :global(td) {
		border: 1px solid var(--color-border-subtle);
		padding: var(--space-1_5) var(--space-2);
	}

	.markdown-content :global(th) {
		background: var(--color-surface-sunken);
		font-weight: var(--font-weight-semibold);
		text-align: left;
	}

	.markdown-content :global(tr:hover) {
		background: var(--color-state-hover-bg);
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

	.edit-btn {
		color: var(--color-link);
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
