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
	import { toast } from 'svelte-sonner';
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
	import Spinner from './Spinner.svelte';
	import MoveToFolderDialog from './MoveToFolderDialog.svelte';
	import { folderStore } from '#lib/folders/store.svelte.ts';

	let {
		onselect,
		activeThreadId = null,
		projectId = null
	}: {
		onselect: (threadId: string) => void;
		activeThreadId?: string | null;
		projectId?: string | null;
	} = $props();

	let menuThread: ThreadSummary | null = $state(null);
	let menuPosition: { x: number; y: number } = $state({ x: 0, y: 0 });
	let editingThreadId: string | null = $state(null);
	let deleteThread: ThreadSummary | null = $state(null);
	let shareDialogThreadId: string | null = $state(null);
	const shareDialogThread = $derived(
		chatStore.threads.find((t) => t.id === shareDialogThreadId) ?? null
	);
	let instructionsThreadId: string | null = $state(null);
	let moveToFolderThread: ThreadSummary | null = $state(null);
	let loadMoreSentinel: HTMLDivElement | undefined = $state();
	let observer: IntersectionObserver | undefined;

	onMount(() => {
		return () => observer?.disconnect();
	});

	$effect(() => {
		observer?.disconnect();
		if (!loadMoreSentinel) return;
		observer = new IntersectionObserver(
			(entries) => {
				if (
					entries[0].isIntersecting &&
					chatStore.hasMoreThreads &&
					!chatStore.isLoadingMoreThreads
				) {
					chatStore.loadMoreThreads();
				}
			},
			{ threshold: 0.1 }
		);
		observer.observe(loadMoreSentinel);
	});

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

	const unfolderedThreads = $derived(
		contextThreads.filter((t) => !folderStore.threadFolderIndex.has(t.id))
	);

	const pinnedThreads = $derived(unfolderedThreads.filter((t) => t.pinned));
	const recentThreads = $derived(unfolderedThreads.filter((t) => !t.pinned));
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
			try {
				await chatStore.togglePinThread(menuThread.id);
			} catch {
				toast.error('Failed to update pin status');
			}
		}
	}

	function handleShare() {
		if (menuThread) {
			shareDialogThreadId = menuThread.id;
		}
	}

	function handleSystemInstructions() {
		if (menuThread) {
			instructionsThreadId = menuThread.id;
		}
	}

	async function handleArchive() {
		if (menuThread) {
			try {
				await chatStore.archiveThread(menuThread.id);
			} catch {
				toast.error('Failed to archive conversation');
			}
		}
	}

	async function handleExport() {
		if (menuThread) {
			try {
				await chatStore.exportThread(menuThread.id);
			} catch {
				toast.error('Failed to export conversation');
			}
		}
	}

	function handleMoveToFolder() {
		if (menuThread) {
			moveToFolderThread = menuThread;
		}
	}

	async function handleFolderMove(folderId: string | null) {
		if (!moveToFolderThread) return;
		const threadId = moveToFolderThread.id;
		const currentFolderId = folderStore.threadFolderIndex.get(threadId) ?? null;
		moveToFolderThread = null;
		try {
			if (folderId === null && currentFolderId) {
				await folderStore.removeThreadFromFolder(threadId, currentFolderId);
			} else if (folderId) {
				await folderStore.moveThreadToFolder(threadId, folderId);
			}
		} catch {
			toast.error('Failed to move conversation');
		}
	}

	function handleDeleteRequest() {
		if (menuThread) {
			deleteThread = menuThread;
		}
	}

	async function confirmDelete() {
		if (deleteThread) {
			try {
				await chatStore.deleteThread(deleteThread.id);
				deleteThread = null;
			} catch {
				toast.error('Failed to delete conversation');
				deleteThread = null;
			}
		}
	}

	function cancelDelete() {
		deleteThread = null;
	}
</script>

<div class="conversation-list" aria-live="polite">
	{#if chatStore.isLoadingThreads}
		<ConversationListSkeleton />
	{:else if contextThreads.length === 0}
		<div class="empty-state" role="status">
			<p>{projectId ? 'No conversations in this project' : 'No conversations yet'}</p>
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
									activity={chatStore.activityFor?.(thread.id, thread)}
									menuOpen={menuThread?.id === thread.id}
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
				<ConversationGroup
					activity={chatStore.highestActivity?.(
						group.threads.map((t) => chatStore.activityFor?.(t.id, t))
					)}
					label={group.label}
					count={group.threads.length}
				>
					{#each group.threads as thread (thread.id)}
						<div role="listitem">
							<ConversationItem
								activity={chatStore.activityFor?.(thread.id, thread)}
								menuOpen={menuThread?.id === thread.id}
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

			{#if chatStore.hasMoreThreads}
				<div class="load-more-sentinel" bind:this={loadMoreSentinel}>
					{#if chatStore.isLoadingMoreThreads}
						<Spinner size="sm" />
					{/if}
				</div>
			{/if}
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
		onexport={handleExport}
		onmovetofolder={handleMoveToFolder}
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
	onclose={() => (shareDialogThreadId = null)}
/>

<SystemInstructionsDialog
	thread={instructionsThread}
	open={instructionsThreadId !== null}
	onclose={() => (instructionsThreadId = null)}
/>

{#if moveToFolderThread}
	<MoveToFolderDialog
		open={true}
		threadId={moveToFolderThread.id}
		currentFolderId={folderStore.threadFolderIndex.get(moveToFolderThread.id) ?? null}
		onmove={handleFolderMove}
		onclose={() => (moveToFolderThread = null)}
	/>
{/if}

<style>
	.conversation-list {
		flex: 1;
		display: flex;
		flex-direction: column;
		padding: 0 var(--space-2);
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

	.load-more-sentinel {
		display: flex;
		justify-content: center;
		padding: var(--space-3) 0;
		min-height: var(--space-6);
	}
</style>
