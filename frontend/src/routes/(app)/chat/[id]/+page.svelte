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
	import { tick, onMount, untrack } from 'svelte';
	import { fly, fade } from 'svelte/transition';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { scrollPositionStore } from '#lib/stores/scrollPosition.svelte.ts';
	import ChatMessage from '#lib/components/ChatMessage.svelte';
	import ChatComposer from '#lib/components/ChatComposer.svelte';
	import ScrollToBottom from '#lib/components/ScrollToBottom.svelte';
	import Spinner from '#lib/components/Spinner.svelte';
	import { toast } from 'svelte-sonner';

	let { data } = $props();

	let messageContainer: HTMLDivElement | undefined = $state(undefined);
	let scrollSentinel: HTMLDivElement | undefined = $state(undefined);
	let isAtBottom = $state(true);
	let observer: IntersectionObserver | undefined;
	let skipAnimation = $state(true);
	let unreadCount = $state(0);
	let editContent = $state('');
	let editMessageId = $state('');
	let previousMessageCount = $state(0);
	let scrollRafId = 0;

	$effect(() => {
		const threadId = data.threadId;

		untrack(() => {
			const prevThreadId = chatStore.activeThreadId;
			if (prevThreadId && prevThreadId !== threadId && messageContainer) {
				scrollPositionStore.save(prevThreadId, messageContainer.scrollTop, isAtBottom);
			}
		});

		chatStore.setActiveThread(threadId);
		unreadCount = 0;
		skipAnimation = true;

		const capturedThreadId = threadId;
		tick().then(() => {
			if (data.threadId !== capturedThreadId) return;
			const saved = scrollPositionStore.restore(capturedThreadId);
			if (saved && !saved.wasAtBottom && messageContainer) {
				messageContainer.scrollTop = saved.scrollTop;
			} else {
				scrollToBottom();
			}
			skipAnimation = false;
			previousMessageCount = chatStore.messages.length;
		});
	});

	onMount(() => {
		return () => {
			observer?.disconnect();
			cancelAnimationFrame(scrollRafId);
			if (chatStore.activeThreadId && messageContainer) {
				scrollPositionStore.save(chatStore.activeThreadId, messageContainer.scrollTop, isAtBottom);
			}
		};
	});

	$effect(() => {
		observer?.disconnect();
		if (!scrollSentinel || !messageContainer) return;
		observer = new IntersectionObserver(
			(entries) => {
				isAtBottom = entries[0].isIntersecting;
				if (isAtBottom) unreadCount = 0;
			},
			{ root: messageContainer, threshold: 0.1 }
		);
		observer.observe(scrollSentinel);
	});

	$effect(() => {
		const currentCount = chatStore.messages.length;
		untrack(() => {
			if (currentCount > previousMessageCount && !isAtBottom) {
				unreadCount += currentCount - previousMessageCount;
			}
			previousMessageCount = currentCount;
		});
	});

	$effect(() => {
		if (isAtBottom && (chatStore.streamingContent || chatStore.messages.length)) {
			cancelAnimationFrame(scrollRafId);
			scrollRafId = requestAnimationFrame(scrollToBottom);
		}
	});

	function scrollToBottom() {
		if (messageContainer) {
			messageContainer.scrollTo({ top: messageContainer.scrollHeight, behavior: 'instant' });
		}
	}

	function handleScrollToBottom() {
		scrollToBottom();
		unreadCount = 0;
	}

	async function handleSend(content: string) {
		const pendingEditId = editMessageId;
		editContent = '';
		editMessageId = '';
		try {
			if (pendingEditId) {
				await chatStore.editAndResend(pendingEditId, content);
			} else {
				await chatStore.sendMessage(content, data.threadId);
			}
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to send message');
		}
	}

	function handleStop() {
		chatStore.stopStreaming();
	}

	function handleRegenerate(messageId: string) {
		chatStore.regenerateFrom(messageId).catch((err) => {
			toast.error(err instanceof Error ? err.message : 'Failed to regenerate');
		});
	}

	function handleEdit(messageId: string, content: string) {
		editMessageId = messageId;
		editContent = content;
	}

	function messageTransition(node: Element) {
		if (skipAnimation || reducedMotionStore.active) return { duration: 0 };
		if (breakpointStore.isCompact) {
			return fade(node, { duration: 100 });
		}
		return fly(node, { y: 8, duration: 200 });
	}
</script>

<div class="chat-page">
	{#if chatStore.isLoadingMessages}
		<div class="loading-state">
			<Spinner size="lg" />
		</div>
	{:else}
		<div class="message-list" bind:this={messageContainer} role="log" aria-live="polite">
			{#if chatStore.messages.length === 0 && !chatStore.isStreaming}
				<div class="empty-state">Send a message to start the conversation</div>
			{/if}
			{#each chatStore.messages as message (message.id)}
				<div in:messageTransition>
					<ChatMessage {message} onregenerate={handleRegenerate} onedit={handleEdit} />
				</div>
			{/each}
			{#if chatStore.isStreaming}
				<div in:messageTransition>
					<ChatMessage
						isStreaming={true}
						streamingContent={chatStore.streamingContent}
						streamingThinking={chatStore.streamingThinking}
						streamingToolCalls={chatStore.streamingToolCalls}
					/>
				</div>
			{/if}
			<div class="scroll-sentinel" bind:this={scrollSentinel}></div>
		</div>

		<ScrollToBottom visible={!isAtBottom} {unreadCount} onclick={handleScrollToBottom} />
	{/if}

	<ChatComposer
		onsend={handleSend}
		onstop={handleStop}
		isStreaming={chatStore.isStreaming}
		disabled={chatStore.isLoadingMessages}
		prefill={editContent}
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

	.empty-state {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-sm);
		padding: var(--space-8);
	}

	.message-list {
		flex: 1;
		overflow-y: auto;
		padding: var(--space-4) 0;
	}

	.scroll-sentinel {
		height: 1px;
	}
</style>
