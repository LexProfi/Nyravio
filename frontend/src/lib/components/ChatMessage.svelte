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
	import type { ChatMessage as ChatMessageType, ToolCallInfo } from '#lib/chat/types.ts';
	import { renderMarkdown } from '#lib/chat/markdown.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { isImageType } from '#lib/upload/types.ts';
	import { fetchFileUrl } from '#lib/api/client.ts';
	import ThinkingBlock from './ThinkingBlock.svelte';
	import CodeBlock from './CodeBlock.svelte';
	import ToolCallBlock from './ToolCallBlock.svelte';
	import MessageActions from './MessageActions.svelte';
	import MessageAttachmentCard from './MessageAttachmentCard.svelte';

	let {
		message,
		isStreaming = false,
		streamingContent = '',
		streamingThinking = '',
		streamingToolCalls = [],
		onregenerate,
		onedit
	}: {
		message?: ChatMessageType;
		isStreaming?: boolean;
		streamingContent?: string;
		streamingThinking?: string;
		streamingToolCalls?: ToolCallInfo[];
		onregenerate?: (messageId: string) => void;
		onedit?: (messageId: string, content: string) => void;
	} = $props();

	const isUser = $derived(message?.role === 'user');
	const displayContent = $derived(isStreaming ? streamingContent : (message?.content ?? ''));
	const thinkingContent = $derived(
		isStreaming ? streamingThinking : (message?.thinkingContent ?? '')
	);
	const toolCalls = $derived(isStreaming ? streamingToolCalls : (message?.toolCalls ?? []));
	const attachments = $derived(message?.attachments ?? []);
	const imageAttachments = $derived(attachments.filter((a) => isImageType(a.contentType)));
	const fileAttachments = $derived(attachments.filter((a) => !isImageType(a.contentType)));

	let imageUrls = $state<Record<string, string>>({});

	$effect(() => {
		const images = imageAttachments;
		if (images.length === 0) return;

		const urls: Record<string, string> = {};
		let cancelled = false;

		for (const img of images) {
			fetchFileUrl(img.fileId)
				.then((blobUrl) => {
					if (cancelled) {
						URL.revokeObjectURL(blobUrl);
						return;
					}
					urls[img.fileId] = blobUrl;
					imageUrls = { ...urls };
				})
				.catch(() => {
					// Image load failed — skip silently
				});
		}

		return () => {
			cancelled = true;
			for (const url of Object.values(urls)) {
				URL.revokeObjectURL(url);
			}
		};
	});

	const parsed = $derived(renderMarkdown(displayContent));

	interface Segment {
		type: 'html' | 'code';
		html?: string;
		codeIndex?: number;
	}

	const segments: Segment[] = $derived.by(() => {
		if (parsed.codeBlocks.length === 0) {
			return [{ type: 'html' as const, html: parsed.html }];
		}
		const result: Segment[] = [];
		let remaining = parsed.html;
		for (let idx = 0; idx < parsed.codeBlocks.length; idx++) {
			const placeholder = `<div data-code-block="${idx}"></div>`;
			const pos = remaining.indexOf(placeholder);
			if (pos === -1) continue;
			const before = remaining.slice(0, pos);
			if (before) result.push({ type: 'html' as const, html: before });
			result.push({ type: 'code' as const, codeIndex: idx });
			remaining = remaining.slice(pos + placeholder.length);
		}
		if (remaining) result.push({ type: 'html' as const, html: remaining });
		return result;
	});

	const timestamp = $derived(formatTime(message?.createdAt));

	function formatTime(isoString?: string): string {
		if (!isoString) return '';
		const date = new Date(isoString);
		const now = new Date();
		const diffMs = now.getTime() - date.getTime();
		const diffMin = Math.floor(diffMs / 60000);

		if (diffMin < 1) return 'just now';
		if (diffMin < 60) return `${diffMin}m`;
		const diffHr = Math.floor(diffMin / 60);
		if (diffHr < 24) return `${diffHr}h`;
		return date.toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
	}
</script>

<div class="chat-message" class:user={isUser} class:assistant={!isUser}>
	{#if displayContent && !isStreaming && message}
		<MessageActions
			content={message.content}
			messageId={message.id}
			role={isUser ? 'user' : 'assistant'}
			modelName={modelStore.displayLabel}
			onregenerate={!isUser ? () => onregenerate?.(message.id) : undefined}
			onedit={isUser ? (content) => onedit?.(message.id, content) : undefined}
		/>
	{/if}

	{#if thinkingContent}
		<ThinkingBlock content={thinkingContent} {isStreaming} />
	{/if}

	{#if toolCalls.length > 0}
		<div class="tool-calls-stack">
			{#each toolCalls as tc (tc.index)}
				<ToolCallBlock toolCall={tc} {isStreaming} />
			{/each}
		</div>
	{/if}

	<!-- eslint-disable svelte/no-at-html-tags -- XSS-safe: all user input HTML-escaped in renderMarkdown -->
	<div class="message-content">
		{#each segments as segment, i (i)}
			{#if segment.type === 'code' && segment.codeIndex !== undefined}
				<CodeBlock
					code={parsed.codeBlocks[segment.codeIndex].code}
					language={parsed.codeBlocks[segment.codeIndex].language}
				/>
			{:else if segment.html}
				{@html segment.html}
			{/if}
		{/each}
		{#if isStreaming}
			<span class="streaming-cursor" aria-hidden="true"></span>
		{/if}
	</div>

	{#if attachments.length > 0}
		<div class="message-attachments">
			{#if imageAttachments.length > 0}
				<div class="image-attachments">
					{#each imageAttachments as img (img.fileId)}
						{#if imageUrls[img.fileId]}
							<img
								src={imageUrls[img.fileId]}
								alt={img.originalFilename}
								class="inline-image"
							/>
						{/if}
					{/each}
				</div>
			{/if}
			{#if fileAttachments.length > 0}
				<div class="file-attachments">
					{#each fileAttachments as file (file.fileId)}
						<MessageAttachmentCard attachment={file} />
					{/each}
				</div>
			{/if}
		</div>
	{/if}

	{#if timestamp}
		<time class="message-time" datetime={message?.createdAt}>{timestamp}</time>
	{/if}
</div>

<style>
	.chat-message {
		position: relative;
		padding: var(--space-4);
		max-width: 100%;
	}

	.chat-message:hover > :global(.message-actions),
	.chat-message:focus-within > :global(.message-actions) {
		opacity: 1;
		pointer-events: auto;
	}

	.chat-message.user {
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		margin-left: var(--space-12);
	}

	.chat-message.assistant {
		padding-left: 0;
		padding-right: var(--space-12);
	}

	.tool-calls-stack {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
		margin-bottom: var(--space-3);
	}

	.message-content {
		font-size: var(--font-size-base);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-primary);
		overflow-wrap: break-word;
	}

	.message-content :global(p) {
		margin: 0 0 var(--space-3) 0;
	}

	.message-content :global(p:last-child) {
		margin-bottom: 0;
	}

	.message-content :global(h1),
	.message-content :global(h2),
	.message-content :global(h3),
	.message-content :global(h4),
	.message-content :global(h5),
	.message-content :global(h6) {
		margin: var(--space-4) 0 var(--space-2) 0;
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.message-content :global(h1) {
		font-size: var(--font-size-xl);
	}
	.message-content :global(h2) {
		font-size: var(--font-size-lg);
	}
	.message-content :global(h3) {
		font-size: var(--font-size-base);
	}

	.message-content :global(strong) {
		font-weight: var(--font-weight-semibold);
	}

	.message-content :global(code) {
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		padding: var(--space-0_5) var(--space-1);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-sm);
	}

	.message-content :global(a) {
		color: var(--color-accent-text);
		text-decoration: underline;
		text-decoration-color: var(--color-border-subtle);
		text-underline-offset: 2px;
		transition: text-decoration-color var(--duration-fast) var(--ease-out);
	}

	.message-content :global(a:hover) {
		text-decoration-color: var(--color-accent-text);
	}

	.message-content :global(blockquote) {
		margin: var(--space-3) 0;
		padding: var(--space-1) var(--space-4);
		border-left: 3px solid var(--color-border-default);
		color: var(--color-text-secondary);
	}

	.message-content :global(ul),
	.message-content :global(ol) {
		margin: var(--space-2) 0;
		padding-left: var(--space-6);
	}

	.message-content :global(li) {
		margin-bottom: var(--space-1);
	}

	.message-content :global(hr) {
		border: none;
		border-top: 1px solid var(--color-border-subtle);
		margin: var(--space-4) 0;
	}

	.streaming-cursor {
		display: inline-block;
		width: var(--space-0_5);
		height: 1.1em;
		background: var(--color-accent-base);
		margin-left: var(--space-0_5);
		vertical-align: text-bottom;
		animation: blink 1s step-end infinite;
	}

	@keyframes blink {
		0%,
		100% {
			opacity: 1;
		}
		50% {
			opacity: 0;
		}
	}

	.message-attachments {
		margin-top: var(--space-3);
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.image-attachments {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-2);
	}

	.inline-image {
		max-width: 100%;
		max-height: 400px;
		border-radius: var(--radius-md);
		object-fit: contain;
	}

	.file-attachments {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.message-time {
		display: block;
		margin-top: var(--space-2);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	@media (prefers-reduced-motion: reduce) {
		.streaming-cursor {
			animation: none;
		}
	}

	@media (max-width: 767px) {
		.chat-message.user {
			margin-left: var(--space-4);
		}

		.chat-message.assistant {
			padding-right: var(--space-4);
		}
	}
</style>
