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
	import { untrack } from 'svelte';
	let {
		content,
		onsave,
		oncancel
	}: {
		content: string;
		onsave: (newContent: string) => void;
		oncancel: () => void;
	} = $props();

	// Capture the initial draft once so refreshed messages cannot overwrite local edits.
	let editedContent = $state(untrack(() => content));
	let textareaEl: HTMLTextAreaElement | undefined = $state();

	const hasChanges = $derived(editedContent !== content);
	const isEmpty = $derived(editedContent.trim().length === 0);

	$effect(() => {
		if (textareaEl) {
			textareaEl.focus();
			autoResize();
		}
	});

	function autoResize() {
		if (!textareaEl) return;
		textareaEl.style.height = 'auto';
		textareaEl.style.height = textareaEl.scrollHeight + 'px';
	}

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape') {
			e.preventDefault();
			oncancel();
		} else if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
			e.preventDefault();
			if (hasChanges && !isEmpty) {
				onsave(editedContent);
			}
		}
	}

	function handleInput() {
		autoResize();
	}
</script>

<div class="inline-editor">
	<textarea
		bind:this={textareaEl}
		bind:value={editedContent}
		class="editor-textarea"
		oninput={handleInput}
		onkeydown={handleKeydown}
		aria-label="Edit response content"
		rows="3"></textarea>
	<div class="editor-actions">
		<span class="editor-hint">Ctrl+Enter to save, Escape to cancel</span>
		<div class="editor-buttons">
			<button type="button" class="editor-btn cancel-btn" onclick={oncancel}> Cancel </button>
			<button
				type="button"
				class="editor-btn save-btn"
				disabled={!hasChanges || isEmpty}
				onclick={() => onsave(editedContent)}
			>
				Save
			</button>
		</div>
	</div>
</div>

<style>
	.inline-editor {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.editor-textarea {
		width: 100%;
		min-height: 80px;
		padding: var(--space-3);
		border: 1px solid var(--color-border-focus);
		border-radius: var(--radius-md);
		background: var(--color-bg-primary);
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		line-height: 1.6;
		resize: vertical;
		outline: none;
	}

	.editor-textarea:focus {
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.editor-actions {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-2);
	}

	.editor-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
	}

	.editor-buttons {
		display: flex;
		gap: var(--space-2);
	}

	.editor-btn {
		padding: var(--space-1) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-sm);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		cursor: pointer;
		transition:
			background var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.cancel-btn {
		background: var(--color-bg-primary);
		color: var(--color-text-secondary);
	}

	.cancel-btn:hover {
		background: var(--color-bg-hover);
	}

	.save-btn {
		background: var(--color-accent-default);
		color: white;
		border-color: var(--color-accent-default);
	}

	.save-btn:hover:not(:disabled) {
		background: var(--color-accent-hover);
	}

	.save-btn:disabled {
		opacity: 0.5;
		cursor: default;
	}

	@media (prefers-reduced-motion: reduce) {
		.editor-btn {
			transition: none;
		}
	}
</style>
