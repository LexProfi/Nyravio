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
	import Spinner from './Spinner.svelte';
	import ConversationItem from './ConversationItem.svelte';

	let {
		onselect,
		activeThreadId = null
	}: {
		onselect: (threadId: string) => void;
		activeThreadId?: string | null;
	} = $props();
</script>

<div class="conversation-list" aria-live="polite">
	{#if chatStore.isLoadingThreads}
		<div class="loading-state" role="status">
			<Spinner size="md" />
		</div>
	{:else if chatStore.threads.length === 0}
		<div class="empty-state" role="status">
			<p>No conversations yet</p>
		</div>
	{:else}
		<div class="thread-list" role="list">
			{#each chatStore.threads as thread (thread.id)}
				<div role="listitem">
					<ConversationItem
						{thread}
						active={thread.id === activeThreadId}
						onclick={() => onselect(thread.id)}
					/>
				</div>
			{/each}
		</div>
	{/if}
</div>

<style>
	.conversation-list {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-1);
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-8) 0;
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

	.thread-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}
</style>
