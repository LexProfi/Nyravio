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
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import type { ThreadSummary } from '#lib/chat/types.ts';
	import { groupByDate } from '#lib/chat/dateGroups.ts';
	import ConversationListSkeleton from './ConversationListSkeleton.svelte';
	import ConversationItem from './ConversationItem.svelte';
	import ConversationGroup from './ConversationGroup.svelte';
	import ThreadContextMenu from './ThreadContextMenu.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';
	import ShareDialog from './ShareDialog.svelte';
	import SystemInstructionsDialog from './SystemInstructionsDialog.svelte';

	let {
		onselect,
		activeThreadId = null,
		projectId = null
	}: {
		onselect: (threadId: string) => void;
		activeThreadId?: string | null;
		projectId?: string | null;
	} = $props();

	let searchQuery = $state('');
	let menuThread: ThreadSummary | null = $state(null);
	let menuPosition: { x: number; y: number } = $state({ x: 0, y: 0 });
	let editingThreadId: string | null = $state(null);
	let deleteThread: ThreadSummary | null = $state(null);
	let shareDialogThread: ThreadSummary | null = $state(null);
	let instructionsThreadId: string | null = $state(null);

	const allThreads = $derived(chatStore.threads);
	const instructionsThread = $derived(
		instructionsThreadId ? (allThreads.find((t) => t.id === instructionsThreadId) ?? null) : null
	);

	const contextThreads = $derived.by(() => {
		if (projectId === null) {
			return allThreads.filter((t) => !t.projectId);
		}
		return allThreads.filter((t) => t.projectId === projectId);
	});

	const filteredThreads = $derived.by(() => {
		if (!searchQuery.trim()) return contextThreads;
		const query = searchQuery.trim().toLowerCase();
		return contextThreads.filter((t) => (t.title ?? '').toLowerCase().includes(query));
	});

	const pinnedThreads = $derived(filteredThreads.filter((t) => t.pinned));
	const recentThreads = $derived(filteredThreads.filter((t) => !t.pinned));
	const dateGroups = $derived(groupByDate(recentThreads));

	function openMenu(thread: ThreadSummary, position: { x: number; y: number }) {
		menuThread = thread;
		menuPosition = position;
	}

	function closeMenu() {
		menuThread = null;
	}

	function handleRename() {
		if (menuThread) {
			editingThreadId = menuThread.id;
		}
	}

	async function handleRenameSubmit(threadId: string, title: string) {
		editingThreadId = null;
		await chatStore.renameThread(threadId, title);
	}

	function handleCancelEdit() {
		editingThreadId = null;
	}

	async function handleTogglePin() {
		if (menuThread) {
			await chatStore.togglePinThread(menuThread.id);
		}
	}

	function handleShare() {
		if (menuThread) {
			shareDialogThread = menuThread;
		}
	}

	function handleSystemInstructions() {
		if (menuThread) {
			instructionsThreadId = menuThread.id;
		}
	}

	async function handleArchive() {
		if (menuThread) {
			await chatStore.archiveThread(menuThread.id);
		}
	}

	function handleDeleteRequest() {
		if (menuThread) {
			deleteThread = menuThread;
		}
	}

	async function confirmDelete() {
		if (deleteThread) {
			await chatStore.deleteThread(deleteThread.id);
			deleteThread = null;
		}
	}

	function cancelDelete() {
		deleteThread = null;
	}

	function clearSearch() {
		searchQuery = '';
	}
</script>

<div class="conversation-list" aria-live="polite">
	<div class="search-wrapper">
		<svg
			class="search-icon"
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
			<circle cx="11" cy="11" r="8" /><line x1="21" y1="21" x2="16.65" y2="16.65" />
		</svg>
		<input
			type="search"
			class="search-input"
			placeholder="Search conversations..."
			bind:value={searchQuery}
			aria-label="Search conversations"
		/>
		{#if searchQuery}
			<button type="button" class="search-clear" onclick={clearSearch} aria-label="Clear search">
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
					<line x1="18" y1="6" x2="6" y2="18" /><line x1="6" y1="6" x2="18" y2="18" />
				</svg>
			</button>
		{/if}
	</div>

	{#if chatStore.isLoadingThreads}
		<ConversationListSkeleton />
	{:else if contextThreads.length === 0}
		<div class="empty-state" role="status">
			<p>{projectId ? 'No conversations in this project' : 'No conversations yet'}</p>
		</div>
	{:else if filteredThreads.length === 0}
		<div class="empty-state" role="status">
			<p>No conversations match &lsquo;{searchQuery}&rsquo;</p>
		</div>
	{:else}
		<div class="thread-sections">
			{#if pinnedThreads.length > 0}
				<div class="thread-section">
					<div class="section-header">
						<svg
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
							<path d="M12 17v5" /><path
								d="M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V17h14v-1.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V5a2 2 0 0 0-2-2h-2a2 2 0 0 0-2 2v5.76Z"
							/>
						</svg>
						<span>Pinned</span>
					</div>
					<div class="thread-list" role="list">
						{#each pinnedThreads as thread (thread.id)}
							<div role="listitem">
								<ConversationItem
									{thread}
									active={thread.id === activeThreadId}
									editing={editingThreadId === thread.id}
									onclick={() => onselect(thread.id)}
									oncontextmenu={(pos) => openMenu(thread, pos)}
									onrename={(title) => handleRenameSubmit(thread.id, title)}
									oncanceledit={handleCancelEdit}
								/>
							</div>
						{/each}
					</div>
				</div>
			{/if}

			{#each dateGroups as group (group.label)}
				<ConversationGroup label={group.label} count={group.threads.length}>
					{#each group.threads as thread (thread.id)}
						<div role="listitem">
							<ConversationItem
								{thread}
								active={thread.id === activeThreadId}
								editing={editingThreadId === thread.id}
								onclick={() => onselect(thread.id)}
								oncontextmenu={(pos) => openMenu(thread, pos)}
								onrename={(title) => handleRenameSubmit(thread.id, title)}
								oncanceledit={handleCancelEdit}
							/>
						</div>
					{/each}
				</ConversationGroup>
			{/each}
		</div>
	{/if}
</div>

{#if menuThread}
	<ThreadContextMenu
		thread={menuThread}
		position={menuPosition}
		onclose={closeMenu}
		onrename={handleRename}
		ontogglepin={handleTogglePin}
		onshare={handleShare}
		onsysteminstructions={handleSystemInstructions}
		onarchive={handleArchive}
		ondelete={handleDeleteRequest}
	/>
{/if}

<ConfirmDialog
	open={deleteThread !== null}
	title="Delete conversation"
	message="This conversation will be permanently removed. This action cannot be undone."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={confirmDelete}
	oncancel={cancelDelete}
/>

<ShareDialog
	thread={shareDialogThread}
	open={shareDialogThread !== null}
	onclose={() => (shareDialogThread = null)}
/>

<SystemInstructionsDialog
	thread={instructionsThread}
	open={instructionsThreadId !== null}
	onclose={() => (instructionsThreadId = null)}
/>

<style>
	.conversation-list {
		flex: 1;
		display: flex;
		flex-direction: column;
		padding: 0 var(--space-2);
	}

	.search-wrapper {
		position: relative;
		padding: 0 var(--space-1) var(--space-2);
		flex-shrink: 0;
	}

	.search-icon {
		position: absolute;
		left: calc(var(--space-1) + var(--space-2_5));
		top: 50%;
		transform: translateY(calc(-50% - var(--space-1)));
		color: var(--color-text-disabled);
		pointer-events: none;
	}

	.search-input {
		width: 100%;
		padding: var(--space-1_5) var(--space-3);
		padding-left: var(--space-8);
		padding-right: var(--space-8);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.search-wrapper:focus-within .search-icon {
		color: var(--color-text-secondary);
	}

	.search-input::placeholder {
		color: var(--color-text-disabled);
	}

	.search-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.search-clear {
		position: absolute;
		right: var(--space-2_5);
		top: 50%;
		transform: translateY(calc(-50% - var(--space-1)));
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
	}

	.search-clear:hover {
		color: var(--color-text-primary);
	}

	.search-clear:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.empty-state {
		display: flex;
		justify-content: center;
		padding: var(--space-8) var(--space-4);
	}

	.empty-state p {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
	}

	.thread-sections {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.thread-section {
		display: flex;
		flex-direction: column;
	}

	.section-header {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1_5) var(--space-3);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wider);
	}

	.thread-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}
</style>
