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
	import { toast } from 'svelte-sonner';
	import { folderStore } from '#lib/folders/store.svelte.ts';
	import FolderNode from './FolderNode.svelte';
	import FolderContextMenu from './FolderContextMenu.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';

	let {
		activeThreadId,
		onthreadselect
	}: {
		activeThreadId: string | null;
		onthreadselect: (threadId: string) => void;
	} = $props();

	let creatingFolder = $state(false);
	let createInput: HTMLInputElement | undefined = $state(undefined);
	let createValue = $state('');
	let createSubmitted = false;

	let editingFolderId: string | null = $state(null);

	let contextMenu: {
		folderId: string;
		depth: number;
		position: { x: number; y: number };
	} | null = $state(null);

	let deleteConfirm: {
		folderId: string;
		folderName: string;
	} | null = $state(null);

	const hasFolders = $derived(folderStore.folders.length > 0);
	const showSection = $derived(hasFolders || creatingFolder);

	$effect(() => {
		if (creatingFolder) {
			createValue = '';
			createSubmitted = false;
			requestAnimationFrame(() => {
				createInput?.focus();
			});
		}
	});

	function handleCreateStart() {
		creatingFolder = true;
	}

	async function handleCreateSubmit() {
		createSubmitted = true;
		const trimmed = createValue.trim();
		if (!trimmed) {
			creatingFolder = false;
			return;
		}
		const result = await folderStore.createFolder(trimmed);
		if (result) {
			toast.success(`Folder "${trimmed}" created`);
		} else {
			toast.error('Failed to create folder');
		}
		creatingFolder = false;
	}

	function handleCreateKeydown(e: KeyboardEvent) {
		if (e.key === 'Enter') {
			e.preventDefault();
			handleCreateSubmit();
		} else if (e.key === 'Escape') {
			e.preventDefault();
			createSubmitted = true;
			creatingFolder = false;
		}
	}

	function handleCreateBlur() {
		if (createSubmitted) return;
		handleCreateSubmit();
	}

	function handleContextMenu(folderId: string, depth: number, pos: { x: number; y: number }) {
		contextMenu = { folderId, depth, position: pos };
	}

	function handleContextMenuClose() {
		contextMenu = null;
	}

	function handleContextRename() {
		if (!contextMenu) return;
		editingFolderId = contextMenu.folderId;
		contextMenu = null;
	}

	function handleContextNewSubfolder() {
		if (!contextMenu) return;
		const parentId = contextMenu.folderId;
		contextMenu = null;
		// Expand parent first, then create inline
		const parentFolder = folderStore.folders.find((f) => f.id === parentId);
		if (parentFolder && !parentFolder.expanded) {
			folderStore.toggleExpanded(parentId);
		}
		// Use the create flow with the parent — for simplicity, prompt name and create directly
		createSubfolder(parentId);
	}

	async function createSubfolder(parentId: string) {
		const name = 'New folder';
		const result = await folderStore.createFolder(name, parentId);
		if (result) {
			// Immediately enter edit mode on the new folder
			editingFolderId = result.id;
		} else {
			toast.error('Failed to create subfolder');
		}
	}

	function handleContextDelete() {
		if (!contextMenu) return;
		const folder = folderStore.folders.find((f) => f.id === contextMenu!.folderId);
		if (folder) {
			deleteConfirm = { folderId: folder.id, folderName: folder.name };
		}
		contextMenu = null;
	}

	async function handleDeleteConfirm() {
		if (!deleteConfirm) return;
		const { folderId, folderName } = deleteConfirm;
		deleteConfirm = null;
		const success = await folderStore.deleteFolder(folderId);
		if (success) {
			toast.success(`Folder "${folderName}" deleted`);
		} else {
			toast.error('Failed to delete folder');
		}
	}

	function handleDeleteCancel() {
		deleteConfirm = null;
	}

	function handleEditStart(folderId: string) {
		editingFolderId = folderId;
	}

	function handleEditEnd() {
		editingFolderId = null;
	}
</script>

{#if showSection}
	<div class="folder-section">
		<div class="folder-section-header">
			<span class="folder-section-label">Folders</span>
			<button
				type="button"
				class="folder-add-button"
				onclick={handleCreateStart}
				aria-label="Create new folder"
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
					<path d="M12 5v14" /><path d="M5 12h14" />
				</svg>
			</button>
		</div>

		{#if creatingFolder}
			<div class="create-folder-row">
				<svg
					class="create-folder-icon"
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
				<input
					bind:this={createInput}
					bind:value={createValue}
					type="text"
					class="create-folder-input"
					placeholder="Folder name"
					maxlength={200}
					onkeydown={handleCreateKeydown}
					onblur={handleCreateBlur}
					aria-label="New folder name"
				/>
			</div>
		{/if}

		<div class="folder-tree" role="tree">
			{#each folderStore.tree as node (node.folder.id)}
				<FolderNode
					{node}
					{activeThreadId}
					{editingFolderId}
					{onthreadselect}
					oncontextmenu={handleContextMenu}
					oneditstart={handleEditStart}
					oneditend={handleEditEnd}
				/>
			{/each}
		</div>

		<div class="folder-divider"></div>
	</div>

	{#if contextMenu}
		<FolderContextMenu
			folderId={contextMenu.folderId}
			folderDepth={contextMenu.depth}
			position={contextMenu.position}
			onclose={handleContextMenuClose}
			onrename={handleContextRename}
			onnewsubfolder={handleContextNewSubfolder}
			ondelete={handleContextDelete}
		/>
	{/if}

	<ConfirmDialog
		open={deleteConfirm !== null}
		title="Delete folder '{deleteConfirm?.folderName ?? ''}'?"
		message="All subfolders and their contents will be removed. Conversations will be unlinked but not deleted."
		confirmLabel="Delete"
		variant="destructive"
		onconfirm={handleDeleteConfirm}
		oncancel={handleDeleteCancel}
	/>
{/if}

<style>
	.folder-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.folder-section-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-1_5) var(--space-3);
	}

	.folder-section-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wider);
	}

	.folder-add-button {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-6);
		height: var(--space-6);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		border-radius: var(--radius-sm);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.folder-add-button:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.folder-add-button:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.create-folder-row {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1) var(--space-3);
	}

	.create-folder-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.create-folder-input {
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

	.create-folder-input:focus {
		outline: none;
	}

	.create-folder-input::placeholder {
		color: var(--color-text-disabled);
	}

	.folder-tree {
		display: flex;
		flex-direction: column;
	}

	.folder-divider {
		height: 1px;
		background: var(--color-border-subtle);
		margin: var(--space-2) var(--space-3);
	}

	@media (prefers-reduced-motion: reduce) {
		.folder-add-button {
			transition: none;
		}
	}
</style>
