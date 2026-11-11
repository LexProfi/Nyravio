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
	import { onMount, untrack } from 'svelte';
	import { goto } from '$app/navigation';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { corpusStore } from '#lib/corpus/store.svelte.ts';
	import { projectStore } from '#lib/projects/store.svelte.ts';
	import ChatComposer from '#lib/components/ChatComposer.svelte';
	import ModelPicker from '#lib/components/ModelPicker.svelte';
	import KnowledgeSourcesBar from '#lib/components/KnowledgeSourcesBar.svelte';
	import SystemReadinessBanner from '#lib/components/SystemReadinessBanner.svelte';
	import { toast } from 'svelte-sonner';

	let sending = $state(false);

	$effect(() => {
		const ctx = projectStore.activeContext;
		const projectId = ctx.type === 'project' ? ctx.projectId : undefined;
		untrack(() => corpusStore.loadKnowledgeSources(projectId));
	});

	onMount(() => {
		return () => corpusStore.clearKnowledgeSources();
	});

	async function handleSend(
		content: string,
		fileIds?: string[],
		systemComponent?: string,
		webSearchEnabled?: boolean
	) {
		if (sending) return false;
		if (!modelStore.selectedModelId && modelStore.models.length === 0) {
			toast.error('No models configured. Please contact your administrator.');
			return false;
		}
		sending = true;
		try {
			const threadId = await chatStore.sendMessage(
				content,
				undefined,
				fileIds,
				systemComponent,
				webSearchEnabled
			);
			goto(`/chat/${threadId}`, { replaceState: true });
			return true;
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to start conversation');
			return false;
		} finally {
			sending = false;
		}
	}
</script>

<div class="new-chat">
	{#if modelStore.models.length === 0 && !modelStore.isLoading}
		<SystemReadinessBanner />
	{/if}
	<div class="new-chat-hero">
		<h1 class="new-chat-heading">How can I help you?</h1>
		<p class="new-chat-hint">Start a conversation with Nyravio</p>
		<div class="new-chat-model">
			<ModelPicker />
		</div>
	</div>
	{#if corpusStore.knowledgeSources.length > 0 || corpusStore.isLoadingKnowledgeSources}
		<div class="new-chat-sources">
			<KnowledgeSourcesBar
				sources={corpusStore.knowledgeSources}
				loading={corpusStore.isLoadingKnowledgeSources}
			/>
		</div>
	{/if}
	<div class="new-chat-composer">
		<ChatComposer
			onsend={handleSend}
			isStreaming={chatStore.isStreaming}
			disabled={sending}
			placeholder="Ask anything..."
		/>
	</div>
</div>

<style>
	.new-chat {
		display: flex;
		min-height: 0;
		overflow-y: auto;
		flex-direction: column;
		align-items: center;
		justify-content: safe center;
		height: 100%;
		padding: var(--space-4);
		gap: var(--space-8);
	}

	.new-chat-hero {
		text-align: center;
		max-width: 480px;
	}

	.new-chat-heading {
		font-size: var(--font-size-2xl);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.new-chat-hint {
		font-size: var(--font-size-base);
		color: var(--color-text-tertiary);
		margin: var(--space-3) 0 0;
	}

	.new-chat-model {
		display: flex;
		justify-content: center;
		margin-top: var(--space-4);
	}

	.new-chat-sources {
		min-width: 0;
		width: 100%;
		max-width: var(--chat-content-width);
	}

	.new-chat-composer {
		min-width: 0;
		width: 100%;
		max-width: var(--chat-content-width);
	}

	@media (max-width: 767px) {
		.new-chat {
			padding: var(--space-3);
			padding-bottom: env(safe-area-inset-bottom, var(--space-2));
		}

		.new-chat-sources,
		.new-chat-composer {
			max-width: 100%;
		}
	}
</style>
