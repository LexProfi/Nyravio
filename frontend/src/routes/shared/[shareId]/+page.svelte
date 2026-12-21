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
	import { resolve } from '$app/paths';
	import { api } from '#lib/api/client.ts';
	import { HttpError } from '#lib/api/types.ts';
	import type { ThreadSummary, SharedChatMessage, PageResponse } from '#lib/chat/types.ts';
	import ChatMessageComponent from '#lib/components/ChatMessage.svelte';
	import Spinner from '#lib/components/Spinner.svelte';
	import type { PageProps } from './$types';

	let { data }: PageProps = $props();

	let thread: ThreadSummary | null = $state(null);
	let messages: SharedChatMessage[] = $state([]);
	let isLoading = $state(true);
	let error: string | null = $state(null);

	onMount(async () => {
		try {
			const [threadData, messagesData] = await Promise.all([
				api.get<ThreadSummary>(`/api/shared/${data.shareId}`, true),
				api.get<PageResponse<SharedChatMessage>>(
					`/api/shared/${data.shareId}/messages?page=0&size=200&sort=createdAt,asc`,
					true
				)
			]);
			thread = threadData;
			messages = messagesData.content;
		} catch (err) {
			if (err instanceof HttpError && err.status === 404) {
				error = 'This conversation is not available or the share link has been revoked.';
			} else {
				error = 'Failed to load shared conversation.';
			}
		} finally {
			isLoading = false;
		}
	});
</script>

<div class="shared-page">
	<header class="shared-header">
		<a href={resolve('/(app)')} class="shared-brand">
			<svg class="shared-logo" width="20" height="20" viewBox="0 0 32 32" aria-hidden="true">
				<rect width="32" height="32" rx="7" fill="var(--color-accent-emphasis)" />
				<path
					d="M10 22V10l12 12V10"
					stroke="#fff"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					fill="none"
				/>
			</svg>
			Nyravio
		</a>
		{#if thread}
			<div class="shared-header-info">
				<h1 class="shared-title">{thread.title ?? 'Untitled conversation'}</h1>
				<span class="shared-badge">Shared conversation</span>
			</div>
		{/if}
	</header>

	<main class="shared-content">
		{#if isLoading}
			<div class="shared-loading">
				<Spinner size="md" />
			</div>
		{:else if error}
			<div class="shared-error">
				<p>{error}</p>
			</div>
		{:else}
			<div class="shared-messages">
				{#each messages as message (message.id)}
					<ChatMessageComponent {message} readonly />
				{/each}
			</div>
		{/if}
	</main>

	<footer class="shared-footer">
		<a href={resolve('/(app)')} class="shared-cta">Start your own conversation</a>
	</footer>
</div>

<style>
	.shared-page {
		display: flex;
		flex-direction: column;
		min-height: 100dvh;
		min-height: 100vh;
		background-color: var(--color-bg);
	}

	.shared-header {
		display: flex;
		align-items: center;
		gap: var(--space-4);
		padding: var(--space-4) var(--space-6);
		border-bottom: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		flex-shrink: 0;
	}

	.shared-brand {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		text-decoration: none;
		flex-shrink: 0;
	}

	.shared-logo {
		flex-shrink: 0;
	}

	.shared-header-info {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		min-width: 0;
	}

	.shared-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
		margin: 0;
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.shared-badge {
		font-size: var(--font-size-xs);
		color: var(--color-accent-emphasis);
		background: var(--color-accent-subtle-bg);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		white-space: nowrap;
		flex-shrink: 0;
	}

	.shared-content {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-4) 0;
	}

	.shared-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-12) 0;
	}

	.shared-error {
		display: flex;
		justify-content: center;
		padding: var(--space-12) var(--space-4);
	}

	.shared-error p {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
	}

	.shared-messages {
		display: flex;
		flex-direction: column;
	}

	.shared-footer {
		display: flex;
		justify-content: center;
		padding: var(--space-4);
		border-top: 1px solid var(--color-border-subtle);
		background: var(--color-surface);
		flex-shrink: 0;
	}

	.shared-cta {
		font-size: var(--font-size-sm);
		color: var(--color-accent-emphasis);
		text-decoration: none;
	}

	.shared-cta:hover {
		text-decoration: underline;
	}

	@supports (min-height: 100dvh) {
		.shared-page {
			min-height: 100dvh;
		}
	}
</style>
