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
	import type { FolderTreeNode } from '#lib/folders/types.ts';
	import { folderStore } from '#lib/folders/store.svelte.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import ConversationActivity from './ConversationActivity.svelte';
	import type { ConversationActivity as Activity } from '#lib/chat/store.svelte.ts';
	import FolderNode from './FolderNode.svelte';

	let {
		node,
		activeThreadId,
		editingFolderId,
		onthreadselect,
		oncontextmenu,
		oneditstart,
		oneditend
	}: {
		node: FolderTreeNode;
		activeThreadId: string | null;
		editingFolderId: string | null;
		onthreadselect: (threadId: string) => void;
		oncontextmenu: (folderId: string, depth: number, pos: { x: number; y: number }) => void;
		oneditstart: (folderId: string) => void;
		oneditend: () => void;
	} = $props();

	let editInput: HTMLInputElement | undefined = $state(undefined);
	let editValue = $state('');
	let editSubmitted = false;
	let dropHighlight = $state(false);

	const isEditing = $derived(editingFolderId === node.folder.id);
	function collapsedActivity(tree: FolderTreeNode): Activity {
		const states: Activity[] = [
			...tree.folder.items.map((item) => chatStore.activityFor?.(item.id)),
			...tree.children.map(collapsedActivity)
		];
		return chatStore.highestActivity?.(states) ?? null;
	}
	const itemCount = $derived(node.folder.items.length);
	const indentPx = $derived(12 + node.depth * 16);

	$effect(() => {
		if (isEditing) {
			editValue = node.folder.name;
			editSubmitted = false;
			requestAnimationFrame(() => {
				editInput?.focus();
				editInput?.select();
			});
		}
	});

	function handleToggle() {
		folderStore.toggleExpanded(node.folder.id);
	}

	function handleContextMenu(e: MouseEvent) {
		e.preventDefault();
		oncontextmenu(node.folder.id, node.depth, { x: e.clientX, y: e.clientY });
	}

	function handleEditKeydown(e: KeyboardEvent) {
		if (e.key === 'Enter') {
			e.preventDefault();
			editSubmitted = true;
			const trimmed = editValue.trim();
			if (trimmed && trimmed !== node.folder.name) {
				folderStore.renameFolder(node.folder.id, trimmed);
			}
			oneditend();
		} else if (e.key === 'Escape') {
			e.preventDefault();
			editSubmitted = true;
			oneditend();
		}
	}

	function handleEditBlur() {
		if (editSubmitted) return;
		const trimmed = editValue.trim();
		if (trimmed && trimmed !== node.folder.name) {
			folderStore.renameFolder(node.folder.id, trimmed);
		}
		oneditend();
	}

	function handleDragOver(e: DragEvent) {
		e.preventDefault();
		if (e.dataTransfer) {
			e.dataTransfer.dropEffect = 'move';
		}
		dropHighlight = true;
	}

	function handleDragLeave() {
		dropHighlight = false;
	}

	function handleDrop(e: DragEvent) {
		e.preventDefault();
		dropHighlight = false;
		const threadId = e.dataTransfer?.getData('text/x-thread-id');
		if (threadId) {
			folderStore.moveThreadToFolder(threadId, node.folder.id);
		}
	}

	function handleItemDragStart(e: DragEvent, itemId: string) {
		if (e.dataTransfer) {
			e.dataTransfer.setData('text/x-thread-id', itemId);
			e.dataTransfer.effectAllowed = 'move';
		}
	}

	function getThreadTitle(threadId: string): string {
		const thread = chatStore.threads.find((t) => t.id === threadId);
		return thread?.title ?? 'Untitled';
	}
</script>

<div class="folder-node">
	<button
		type="button"
		class="folder-header"
		class:drop-target={dropHighlight}
		style:padding-left="{indentPx}px"
		onclick={handleToggle}
		oncontextmenu={handleContextMenu}
		ondragover={handleDragOver}
		ondragleave={handleDragLeave}
		ondrop={handleDrop}
		aria-expanded={node.folder.expanded}
	>
		<svg
			class="chevron"
			class:expanded={node.folder.expanded}
			width="12"
			height="12"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<path d="m9 18 6-6-6-6" />
		</svg>
		<svg
			class="folder-icon"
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
			{#if node.folder.expanded}
				<path
					d="M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"
				/>
				<path d="M2 10h20" />
			{:else}
				<path
					d="M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"
				/>
			{/if}
		</svg>
		{#if isEditing}
			<input
				bind:this={editInput}
				bind:value={editValue}
				type="text"
				class="edit-input"
				maxlength={200}
				onkeydown={handleEditKeydown}
				onblur={handleEditBlur}
				onclick={(e) => e.stopPropagation()}
				aria-label="Rename folder"
			/>
		{:else}
			<span class="folder-name">{node.folder.name}</span>
			{#if !node.folder.expanded}<ConversationActivity state={collapsedActivity(node)} />{/if}
			{#if itemCount > 0}
				<span class="item-count">{itemCount}</span>
			{/if}
		{/if}
	</button>

	{#if node.folder.expanded}
		<div class="folder-children" role="group">
			{#each node.children as child (child.folder.id)}
				<FolderNode
					node={child}
					{activeThreadId}
					{editingFolderId}
					{onthreadselect}
					{oncontextmenu}
					{oneditstart}
					{oneditend}
				/>
			{/each}

			{#each node.folder.items as item (item.id)}
				<button
					type="button"
					class="folder-item"
					class:active={activeThreadId === item.id}
					style:padding-left="{indentPx + 16}px"
					draggable="true"
					ondragstart={(e) => handleItemDragStart(e, item.id)}
					onclick={() => onthreadselect(item.id)}
				>
					<svg
						class="item-icon"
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
						<path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z" />
					</svg>
					<span class="item-title">{getThreadTitle(item.id)}</span><ConversationActivity
						state={chatStore.activityFor?.(item.id)}
					/>
				</button>
			{/each}

			{#if node.children.length === 0 && node.folder.items.length === 0}
				<div class="empty-folder" style:padding-left="{indentPx + 16}px">Empty folder</div>
			{/if}
		</div>
	{/if}
</div>

<style>
	.folder-node {
		display: flex;
		flex-direction: column;
	}

	.folder-header {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding-right: var(--space-3);
		padding-top: var(--space-1_5);
		padding-bottom: var(--space-1_5);
		border: none;
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		text-align: left;
		cursor: pointer;
		border-radius: var(--radius-md);
		width: 100%;
		min-height: var(--space-8);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.folder-header:hover {
		background: var(--color-state-hover-bg);
	}

	.folder-header:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.folder-header.drop-target {
		background: var(--color-accent-subtle-bg);
		outline: 2px dashed var(--color-accent);
		outline-offset: -2px;
	}

	.chevron {
		flex-shrink: 0;
		color: var(--color-text-disabled);
		transform: rotate(0deg);
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.chevron.expanded {
		transform: rotate(90deg);
	}

	.folder-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.folder-name {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.item-count {
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
		margin-left: auto;
		padding-left: var(--space-2);
	}

	.edit-input {
		flex: 1;
		min-width: 0;
		padding: var(--space-1) var(--space-1_5);
		border: 1px solid var(--color-border-focus);
		border-radius: var(--radius-sm);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.edit-input:focus {
		outline: none;
	}

	.folder-children {
		display: flex;
		flex-direction: column;
	}

	.folder-item {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding-right: var(--space-3);
		padding-top: var(--space-2);
		padding-bottom: var(--space-2);
		border: none;
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		text-align: left;
		cursor: pointer;
		border-radius: var(--radius-md);
		width: 100%;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.folder-item:hover {
		background: var(--color-state-hover-bg);
	}

	.folder-item.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent);
	}

	.folder-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.item-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.folder-item.active .item-icon {
		color: var(--color-accent);
		opacity: 0.7;
	}

	.item-title {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.empty-folder {
		padding-top: var(--space-1_5);
		padding-bottom: var(--space-1_5);
		padding-right: var(--space-3);
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
		font-style: italic;
	}

	@media (prefers-reduced-motion: reduce) {
		.folder-header,
		.folder-item,
		.chevron {
			transition: none;
		}
	}
</style>
