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
	import { fade, fly } from 'svelte/transition';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { folderStore } from '#lib/folders/store.svelte.ts';
	import type { FolderTreeNode } from '#lib/folders/types.ts';

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);

	let {
		open,
		currentFolderId,
		onmove,
		onclose
	}: {
		open: boolean;
		threadId?: string;
		currentFolderId: string | null;
		onmove: (folderId: string | null) => void;
		onclose: () => void;
	} = $props();

	let dialogRef: HTMLDivElement | undefined = $state(undefined);
	let previouslyFocused: Element | null = $state(null);

	interface FlatEntry {
		id: string;
		name: string;
		depth: number;
	}

	function flattenTree(nodes: FolderTreeNode[]): FlatEntry[] {
		const result: FlatEntry[] = [];
		function walk(list: FolderTreeNode[]) {
			for (const node of list) {
				result.push({ id: node.folder.id, name: node.folder.name, depth: node.depth });
				walk(node.children);
			}
		}
		walk(nodes);
		return result;
	}

	const flatFolders = $derived(flattenTree(folderStore.tree));

	$effect(() => {
		if (open) {
			previouslyFocused = document.activeElement;
			requestAnimationFrame(() => {
				const firstFocusable = dialogRef?.querySelector<HTMLElement>(
					'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
				);
				firstFocusable?.focus();
			});
		} else if (previouslyFocused) {
			(previouslyFocused as HTMLElement).focus?.();
			previouslyFocused = null;
		}
	});

	$effect(() => {
		if (!open) return;
		function handleKeydown(e: KeyboardEvent) {
			if (e.key === 'Escape') {
				onclose();
				return;
			}
			if (e.key === 'Tab' && dialogRef) {
				const focusable = dialogRef.querySelectorAll<HTMLElement>(
					'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
				);
				if (focusable.length === 0) return;
				const first = focusable[0];
				const last = focusable[focusable.length - 1];
				if (e.shiftKey && document.activeElement === first) {
					e.preventDefault();
					last.focus();
				} else if (!e.shiftKey && document.activeElement === last) {
					e.preventDefault();
					first.focus();
				}
			}
		}
		document.addEventListener('keydown', handleKeydown);
		return () => document.removeEventListener('keydown', handleKeydown);
	});

	function handleBackdropClick() {
		onclose();
	}

	function handleSelectFolder(folderId: string) {
		if (folderId === currentFolderId) return;
		onmove(folderId);
	}

	function handleRemoveFromFolder() {
		onmove(null);
	}
</script>

{#if open}
	<div
		class="move-backdrop"
		onclick={handleBackdropClick}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>
	<div
		class="move-dialog"
		role="dialog"
		aria-modal="true"
		aria-labelledby="move-dialog-title"
		bind:this={dialogRef}
		transition:fly={{ y: 8, duration: transitionDuration }}
	>
		<h2 id="move-dialog-title" class="move-title">Move to folder</h2>

		<div class="move-list" role="listbox" aria-label="Folder list">
			{#if currentFolderId !== null}
				<button
					type="button"
					class="move-option remove-option"
					role="option"
					aria-selected={false}
					onclick={handleRemoveFromFolder}
				>
					<svg
						class="move-option-icon"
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
						<path d="M18 6 6 18" /><path d="m6 6 12 12" />
					</svg>
					<span class="move-option-label">Remove from folder</span>
				</button>
			{/if}

			{#each flatFolders as entry (entry.id)}
				<button
					type="button"
					class="move-option"
					class:current={entry.id === currentFolderId}
					role="option"
					aria-selected={entry.id === currentFolderId}
					style:padding-left="calc({12 + entry.depth * 16}px)"
					onclick={() => handleSelectFolder(entry.id)}
				>
					<svg
						class="move-option-icon"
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
							d="M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"
						/>
					</svg>
					<span class="move-option-label">{entry.name}</span>
					{#if entry.id === currentFolderId}
						<svg
							class="check-icon"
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
							<path d="M20 6 9 17l-5-5" />
						</svg>
					{/if}
				</button>
			{/each}

			{#if flatFolders.length === 0}
				<div class="move-empty">No folders available</div>
			{/if}
		</div>

		<div class="move-actions">
			<button type="button" class="move-cancel-button" onclick={onclose}>Cancel</button>
		</div>
	</div>
{/if}

<style>
	.move-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.move-dialog {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 360px;
		max-height: calc(100vh - var(--space-16));
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		padding: var(--space-4);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.move-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.move-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		max-height: 320px;
		overflow-y: auto;
		margin: 0 calc(-1 * var(--space-2));
		padding: 0 var(--space-2);
	}

	.move-option {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		border: none;
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		text-align: left;
		cursor: pointer;
		border-radius: var(--radius-md);
		width: 100%;
		min-height: var(--space-9);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.move-option:hover {
		background: var(--color-state-hover-bg);
	}

	.move-option:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.move-option.current {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent);
	}

	.move-option.current:hover {
		background: var(--color-accent-subtle-bg);
	}

	.remove-option {
		color: var(--color-text-secondary);
		border-bottom: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md) var(--radius-md) 0 0;
		margin-bottom: var(--space-1);
		padding-bottom: var(--space-2_5);
	}

	.remove-option:hover {
		color: var(--color-text-primary);
	}

	.move-option-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.move-option.current .move-option-icon {
		color: var(--color-accent);
	}

	.remove-option .move-option-icon {
		color: var(--color-text-disabled);
	}

	.move-option-label {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.check-icon {
		flex-shrink: 0;
		color: var(--color-accent);
		margin-left: auto;
	}

	.move-empty {
		padding: var(--space-4) var(--space-3);
		font-size: var(--font-size-sm);
		color: var(--color-text-disabled);
		text-align: center;
	}

	.move-actions {
		display: flex;
		justify-content: flex-end;
		margin-top: var(--space-1);
	}

	.move-cancel-button {
		padding: var(--space-1_5) var(--space-3);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-secondary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		cursor: pointer;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.move-cancel-button:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.move-cancel-button:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.move-backdrop,
		.move-dialog,
		.move-option,
		.move-cancel-button {
			transition: none;
		}
	}
</style>
