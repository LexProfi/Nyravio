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
	import type { Editor } from '@tiptap/core';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';

	let {
		editor,
		visible = false
	}: {
		editor: Editor | null;
		visible?: boolean;
	} = $props();

	let headingMenuOpen = $state(false);

	const reducedMotion = $derived(reducedMotionStore.active);
	const fadeDuration = $derived(reducedMotion ? '0ms' : '100ms');

	function isActive(name: string, attrs?: Record<string, unknown>): boolean {
		return editor?.isActive(name, attrs) ?? false;
	}

	function run(fn: () => boolean | undefined) {
		fn();
	}

	function toggleBold() {
		run(() => editor?.chain().focus().toggleBold().run());
	}

	function toggleItalic() {
		run(() => editor?.chain().focus().toggleItalic().run());
	}

	function toggleUnderline() {
		run(() => editor?.chain().focus().toggleUnderline().run());
	}

	function toggleStrike() {
		run(() => editor?.chain().focus().toggleStrike().run());
	}

	function toggleBulletList() {
		run(() => editor?.chain().focus().toggleBulletList().run());
	}

	function toggleOrderedList() {
		run(() => editor?.chain().focus().toggleOrderedList().run());
	}

	function toggleBlockquote() {
		run(() => editor?.chain().focus().toggleBlockquote().run());
	}

	function toggleCode() {
		run(() => editor?.chain().focus().toggleCode().run());
	}

	function toggleCodeBlock() {
		run(() => editor?.chain().focus().toggleCodeBlock().run());
	}

	function insertHorizontalRule() {
		run(() => editor?.chain().focus().setHorizontalRule().run());
	}

	function setHeading(level: 1 | 2 | 3 | 4 | 5 | 6) {
		editor?.chain().focus().toggleHeading({ level }).run();
		headingMenuOpen = false;
	}

	function setParagraph() {
		editor?.chain().focus().setParagraph().run();
		headingMenuOpen = false;
	}

	function insertLink() {
		if (!editor) return;
		const previousUrl = editor.getAttributes('link').href as string | undefined;
		const url = window.prompt('URL', previousUrl ?? 'https://');
		if (url === null) return;
		if (url === '') {
			editor.chain().focus().extendMarkRange('link').unsetLink().run();
		} else {
			editor.chain().focus().extendMarkRange('link').setLink({ href: url }).run();
		}
	}

	function insertImage() {
		if (!editor) return;
		const url = window.prompt('Image URL');
		if (!url) return;
		editor.chain().focus().setImage({ src: url }).run();
	}

	function currentHeadingLabel(): string {
		for (const level of [1, 2, 3, 4, 5, 6] as const) {
			if (isActive('heading', { level })) return `H${level}`;
		}
		return 'P';
	}
</script>

{#if visible && editor}
	<div
		class="rich-doc-toolbar"
		role="toolbar"
		aria-label="Formatting"
		tabindex={-1}
		style:--fade-duration={fadeDuration}
		onmousedown={(e) => e.preventDefault()}
	>
		<!-- Heading selector -->
		<div class="toolbar-group heading-group">
			<button
				type="button"
				class="toolbar-btn heading-btn"
				class:active={isActive('heading')}
				aria-label="Heading level"
				aria-haspopup="true"
				aria-expanded={headingMenuOpen}
				onclick={() => (headingMenuOpen = !headingMenuOpen)}
			>
				{currentHeadingLabel()}
				<svg
					width="10"
					height="10"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<polyline points="6 9 12 15 18 9" />
				</svg>
			</button>
			{#if headingMenuOpen}
				<div class="heading-menu" role="menu">
					<button
						type="button"
						role="menuitem"
						class="heading-menu-item"
						class:active={!isActive('heading')}
						onclick={setParagraph}
					>
						Paragraph
					</button>
					{#each [1, 2, 3, 4, 5, 6] as level (level)}
						<button
							type="button"
							role="menuitem"
							class="heading-menu-item"
							class:active={isActive('heading', { level })}
							onclick={() => setHeading(level as 1 | 2 | 3 | 4 | 5 | 6)}
						>
							Heading {level}
						</button>
					{/each}
				</div>
			{/if}
		</div>

		<span class="toolbar-divider" aria-hidden="true"></span>

		<!-- Text formatting -->
		<div class="toolbar-group">
			<button
				type="button"
				class="toolbar-btn"
				class:active={isActive('bold')}
				aria-label="Bold"
				aria-pressed={isActive('bold')}
				title="Bold (Ctrl+B)"
				onclick={toggleBold}
			>
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="M6 4h8a4 4 0 0 1 4 4 4 4 0 0 1-4 4H6z" />
					<path d="M6 12h9a4 4 0 0 1 4 4 4 4 0 0 1-4 4H6z" />
				</svg>
			</button>
			<button
				type="button"
				class="toolbar-btn"
				class:active={isActive('italic')}
				aria-label="Italic"
				aria-pressed={isActive('italic')}
				title="Italic (Ctrl+I)"
				onclick={toggleItalic}
			>
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<line x1="19" y1="4" x2="10" y2="4" />
					<line x1="14" y1="20" x2="5" y2="20" />
					<line x1="15" y1="4" x2="9" y2="20" />
				</svg>
			</button>
			<button
				type="button"
				class="toolbar-btn"
				class:active={isActive('underline')}
				aria-label="Underline"
				aria-pressed={isActive('underline')}
				title="Underline (Ctrl+U)"
				onclick={toggleUnderline}
			>
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="M6 3v7a6 6 0 0 0 6 6 6 6 0 0 0 6-6V3" />
					<line x1="4" y1="21" x2="20" y2="21" />
				</svg>
			</button>
			<button
				type="button"
				class="toolbar-btn"
				class:active={isActive('strike')}
				aria-label="Strikethrough"
				aria-pressed={isActive('strike')}
				title="Strikethrough"
				onclick={toggleStrike}
			>
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="M17.3 4.9c-1.1-1.1-2.7-1.6-4.5-1.6-3.6 0-5.4 2.1-5.4 4.3 0 1 .3 1.7.8 2.4" />
					<path d="M4 12h16" />
					<path d="M19.3 16.1c0 2.4-2 4.6-6.1 4.6-2 0-3.7-.6-4.9-1.6" />
				</svg>
			</button>
		</div>

		<span class="toolbar-divider" aria-hidden="true"></span>

		<!-- Lists & blockquote -->
		<div class="toolbar-group">
			<button
				type="button"
				class="toolbar-btn"
				class:active={isActive('bulletList')}
				aria-label="Bullet list"
				aria-pressed={isActive('bulletList')}
				title="Bullet list"
				onclick={toggleBulletList}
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
					<line x1="8" y1="6" x2="21" y2="6" />
					<line x1="8" y1="12" x2="21" y2="12" />
					<line x1="8" y1="18" x2="21" y2="18" />
					<circle cx="3.5" cy="6" r="1" fill="currentColor" />
					<circle cx="3.5" cy="12" r="1" fill="currentColor" />
					<circle cx="3.5" cy="18" r="1" fill="currentColor" />
				</svg>
			</button>
			<button
				type="button"
				class="toolbar-btn"
				class:active={isActive('orderedList')}
				aria-label="Ordered list"
				aria-pressed={isActive('orderedList')}
				title="Ordered list"
				onclick={toggleOrderedList}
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
					<line x1="10" y1="6" x2="21" y2="6" />
					<line x1="10" y1="12" x2="21" y2="12" />
					<line x1="10" y1="18" x2="21" y2="18" />
					<text x="3" y="7" font-size="6" font-family="sans-serif" fill="currentColor" stroke="none"
						>1</text
					>
					<text
						x="3"
						y="13"
						font-size="6"
						font-family="sans-serif"
						fill="currentColor"
						stroke="none">2</text
					>
					<text
						x="3"
						y="19"
						font-size="6"
						font-family="sans-serif"
						fill="currentColor"
						stroke="none">3</text
					>
				</svg>
			</button>
			<button
				type="button"
				class="toolbar-btn"
				class:active={isActive('blockquote')}
				aria-label="Blockquote"
				aria-pressed={isActive('blockquote')}
				title="Blockquote"
				onclick={toggleBlockquote}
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
					<path
						d="M3 21c3 0 7-1 7-8V5c0-1.25-.756-2.017-2-2H4c-1.25 0-2 .75-2 1.972V11c0 1.25.75 2 2 2 1 0 1 0 1 1v1c0 1-1 2-2 2s-1 .008-1 1.031V21z"
					/>
					<path
						d="M15 21c3 0 7-1 7-8V5c0-1.25-.757-2.017-2-2h-4c-1.25 0-2 .75-2 1.972V11c0 1.25.75 2 2 2h.75c0 2.25.25 4-2.75 4v3c0 1 0 1 1 1z"
					/>
				</svg>
			</button>
		</div>

		<span class="toolbar-divider" aria-hidden="true"></span>

		<!-- Link, image, code -->
		<div class="toolbar-group">
			<button
				type="button"
				class="toolbar-btn"
				class:active={isActive('link')}
				aria-label="Insert link"
				title="Link"
				onclick={insertLink}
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
					<path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71" />
					<path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" />
				</svg>
			</button>
			<button
				type="button"
				class="toolbar-btn"
				aria-label="Insert image"
				title="Image"
				onclick={insertImage}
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
					<rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
					<circle cx="8.5" cy="8.5" r="1.5" />
					<polyline points="21 15 16 10 5 21" />
				</svg>
			</button>
			<button
				type="button"
				class="toolbar-btn"
				class:active={isActive('code')}
				aria-label="Inline code"
				aria-pressed={isActive('code')}
				title="Inline code"
				onclick={toggleCode}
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
					<polyline points="16 18 22 12 16 6" />
					<polyline points="8 6 2 12 8 18" />
				</svg>
			</button>
			<button
				type="button"
				class="toolbar-btn"
				class:active={isActive('codeBlock')}
				aria-label="Code block"
				aria-pressed={isActive('codeBlock')}
				title="Code block"
				onclick={toggleCodeBlock}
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
					<rect x="2" y="3" width="20" height="18" rx="2" />
					<polyline points="8 10 5 13 8 16" />
					<polyline points="16 10 19 13 16 16" />
					<line x1="13" y1="8" x2="11" y2="18" />
				</svg>
			</button>
		</div>

		<span class="toolbar-divider" aria-hidden="true"></span>

		<!-- Horizontal rule -->
		<div class="toolbar-group">
			<button
				type="button"
				class="toolbar-btn"
				aria-label="Horizontal rule"
				title="Horizontal rule"
				onclick={insertHorizontalRule}
			>
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					aria-hidden="true"
				>
					<line x1="2" y1="12" x2="22" y2="12" />
				</svg>
			</button>
		</div>
	</div>
{/if}

<style>
	.rich-doc-toolbar {
		display: flex;
		align-items: center;
		gap: var(--space-0_5);
		padding: var(--space-1_5) var(--space-2);
		border-bottom: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		flex-shrink: 0;
		animation: fade-in var(--duration-fast) ease-out;
	}

	@keyframes fade-in {
		from {
			opacity: 0;
		}
		to {
			opacity: 1;
		}
	}

	.toolbar-group {
		display: flex;
		align-items: center;
		gap: 1px;
		position: relative;
	}

	.toolbar-divider {
		width: 1px;
		height: 18px;
		background: var(--color-border-subtle);
		margin: 0 var(--space-0_5);
		flex-shrink: 0;
	}

	.toolbar-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-0_5);
		width: 28px;
		height: 28px;
		padding: 0;
		border: none;
		background: none;
		color: var(--color-text-secondary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.toolbar-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.toolbar-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}

	.toolbar-btn.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-emphasis);
	}

	.heading-btn {
		width: auto;
		padding: 0 var(--space-1_5);
		gap: var(--space-0_5);
	}

	/* Heading dropdown menu */
	.heading-menu {
		position: absolute;
		top: 100%;
		left: 0;
		margin-top: var(--space-1);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		box-shadow: var(--shadow-md);
		padding: var(--space-1);
		z-index: 10;
		min-width: 140px;
		animation: fade-in 100ms ease-out;
	}

	.heading-menu-item {
		display: block;
		width: 100%;
		padding: var(--space-1) var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-primary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		text-align: left;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.heading-menu-item:hover {
		background: var(--color-state-hover-bg);
	}

	.heading-menu-item.active {
		color: var(--color-accent-emphasis);
		font-weight: var(--font-weight-medium);
	}

	.heading-menu-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -1px;
	}
</style>
