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
	import { goto } from '$app/navigation';
	import { toast } from 'svelte-sonner';
	import { SvelteSet } from 'svelte/reactivity';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import type { ThreadSummary } from '#lib/chat/types.ts';
	import Spinner from '#lib/components/Spinner.svelte';
	import Button from '#lib/components/Button.svelte';
	import ConfirmDialog from '#lib/components/ConfirmDialog.svelte';

	let deleteTarget: ThreadSummary | null = $state(null);
	let restoringIds = new SvelteSet<string>();
	let loadMoreSentinel: HTMLDivElement | undefined = $state();
	let observer: IntersectionObserver | undefined;

	onMount(() => {
		chatStore.loadArchivedThreads();
		return () => observer?.disconnect();
	});

	$effect(() => {
		observer?.disconnect();
		if (!loadMoreSentinel) return;
		observer = new IntersectionObserver(
			(entries) => {
				if (
					entries[0].isIntersecting &&
					chatStore.hasMoreArchivedThreads &&
					!chatStore.isLoadingMoreArchivedThreads
				) {
					chatStore.loadMoreArchivedThreads();
				}
			},
			{ threshold: 0.1 }
		);
		observer.observe(loadMoreSentinel);
	});

	async function handleRestore(thread: ThreadSummary) {
		restoringIds.add(thread.id);
		try {
			await chatStore.unarchiveThread(thread.id);
		} catch {
			toast.error('Failed to restore conversation');
		} finally {
			restoringIds.delete(thread.id);
		}
	}

	function handleDeleteRequest(thread: ThreadSummary) {
		deleteTarget = thread;
	}

	async function confirmDelete() {
		if (deleteTarget) {
			try {
				await chatStore.deleteThread(deleteTarget.id);
			} catch {
				toast.error('Failed to delete conversation');
			}
			deleteTarget = null;
		}
	}

	function cancelDelete() {
		deleteTarget = null;
	}
</script>

<div class="archived-page">
	<div class="archived-header">
		<button
			type="button"
			class="back-btn"
			onclick={() => goto('/')}
			aria-label="Back to conversations"
		>
			<svg
				width="16"
				height="16"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<line x1="19" y1="12" x2="5" y2="12" />
				<polyline points="12 19 5 12 12 5" />
			</svg>
		</button>
		<h1 class="archived-title">Archived conversations</h1>
	</div>

	{#if chatStore.isLoadingArchivedThreads}
		<div class="archived-loading">
			<Spinner size="md" />
		</div>
	{:else if chatStore.archivedThreads.length === 0}
		<div class="archived-empty">
			<p>No archived conversations</p>
		</div>
	{:else}
		<div class="archived-list" role="list">
			{#each chatStore.archivedThreads as thread (thread.id)}
				<div class="archived-row" role="listitem">
					<div class="archived-info">
						<span class="archived-thread-title">{thread.title ?? 'Untitled'}</span>
						<time class="archived-thread-date" datetime={thread.updatedAt}>
							{formatTimestamp(thread.updatedAt, displaySettingsStore.timestampFormat)}
						</time>
					</div>
					<div class="archived-actions">
						<Button
							variant="secondary"
							size="sm"
							loading={restoringIds.has(thread.id)}
							onclick={() => handleRestore(thread)}
						>
							Restore
						</Button>
						<Button variant="destructive" size="sm" onclick={() => handleDeleteRequest(thread)}>
							Delete
						</Button>
					</div>
				</div>
			{/each}

			{#if chatStore.hasMoreArchivedThreads}
				<div class="load-more-sentinel" bind:this={loadMoreSentinel}>
					{#if chatStore.isLoadingMoreArchivedThreads}
						<Spinner size="sm" />
					{/if}
				</div>
			{/if}
		</div>
	{/if}
</div>

<ConfirmDialog
	open={deleteTarget !== null}
	title="Delete conversation"
	message="This conversation will be permanently removed. This action cannot be undone."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={confirmDelete}
	oncancel={cancelDelete}
/>

<style>
	.archived-page {
		display: flex;
		flex-direction: column;
		height: 100%;
		overflow-y: auto;
		padding: var(--space-4);
		max-width: 640px;
		margin: 0 auto;
		width: 100%;
	}

	.archived-header {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		margin-bottom: var(--space-6);
		padding-top: var(--space-2);
	}

	.back-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-secondary);
		cursor: pointer;
		flex-shrink: 0;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.back-btn:hover {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.back-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.archived-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.archived-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-12) 0;
	}

	.archived-empty {
		display: flex;
		justify-content: center;
		padding: var(--space-12) 0;
	}

	.archived-empty p {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
	}

	.archived-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.archived-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
		padding: var(--space-3) var(--space-4);
		border-radius: var(--radius-md);
		border: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
	}

	.archived-info {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		min-width: 0;
	}

	.archived-thread-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.archived-thread-date {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.archived-actions {
		display: flex;
		gap: var(--space-2);
		flex-shrink: 0;
	}

	.load-more-sentinel {
		display: flex;
		justify-content: center;
		padding: var(--space-4) 0;
		min-height: var(--space-8);
	}

	@media (prefers-reduced-motion: reduce) {
		.back-btn {
			transition: none;
		}
	}
</style>
