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
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import ChatMessage from '#lib/components/ChatMessage.svelte';
	import ChatComposer from '#lib/components/ChatComposer.svelte';
	import ScrollToBottom from '#lib/components/ScrollToBottom.svelte';
	import Spinner from '#lib/components/Spinner.svelte';
	import { toast } from 'svelte-sonner';

	let { data } = $props();

	let messageContainer: HTMLDivElement | undefined = $state(undefined);
	let scrollSentinel: HTMLDivElement | undefined = $state(undefined);
	let isAtBottom = $state(true);

	onMount(() => {
		chatStore.setActiveThread(data.threadId);

		if (!scrollSentinel) return;

		const observer = new IntersectionObserver(
			(entries) => {
				isAtBottom = entries[0].isIntersecting;
			},
			{ root: messageContainer, threshold: 0.1 }
		);

		observer.observe(scrollSentinel);

		return () => observer.disconnect();
	});

	$effect(() => {
		if (isAtBottom && (chatStore.streamingContent || chatStore.messages.length)) {
			scrollToBottom();
		}
	});

	function scrollToBottom() {
		if (messageContainer) {
			messageContainer.scrollTop = messageContainer.scrollHeight;
		}
	}

	async function handleSend(content: string) {
		try {
			await chatStore.sendMessage(content, data.threadId);
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to send message');
		}
	}

	function handleStop() {
		chatStore.stopStreaming();
	}
</script>

<div class="chat-page">
	{#if chatStore.isLoadingMessages}
		<div class="loading-state">
			<Spinner size="lg" />
		</div>
	{:else}
		<div class="message-list" bind:this={messageContainer}>
			{#each chatStore.messages as message (message.id)}
				<ChatMessage {message} />
			{/each}
			{#if chatStore.isStreaming}
				<ChatMessage
					isStreaming={true}
					streamingContent={chatStore.streamingContent}
					streamingThinking={chatStore.streamingThinking}
				/>
			{/if}
			<div class="scroll-sentinel" bind:this={scrollSentinel}></div>

			<ScrollToBottom visible={!isAtBottom} onclick={scrollToBottom} />
		</div>
	{/if}

	<ChatComposer
		onsend={handleSend}
		onstop={handleStop}
		isStreaming={chatStore.isStreaming}
		disabled={chatStore.isLoadingMessages}
	/>
</div>

<style>
	.chat-page {
		display: flex;
		flex-direction: column;
		height: 100%;
		position: relative;
	}

	.loading-state {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
	}

	.message-list {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-4) 0;
		position: relative;
		scroll-behavior: smooth;
	}

	.scroll-sentinel {
		height: 1px;
	}
</style>
