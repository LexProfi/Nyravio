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
	import type { ApprovalRequest, TrustLevel } from '#lib/personalToolServers/types.ts';
	import { renderMarkdown } from '#lib/chat/markdown.ts';
	import { highlightHtmlText, countTextMatches, MIN_QUERY_LENGTH } from '#lib/chat/highlight.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { isImageType } from '#lib/upload/types.ts';
	import { fetchFileUrl } from '#lib/api/client.ts';
	import type { ArtifactSummary } from '#lib/artifact/store.svelte.ts';
	import ThinkingBlock from './ThinkingBlock.svelte';
	import CodeBlock from './CodeBlock.svelte';
	import ToolCallBlock from './ToolCallBlock.svelte';
	import MessageActions from './MessageActions.svelte';
	import MessageAttachmentCard from './MessageAttachmentCard.svelte';
	import ArtifactReferenceCard from './artifact/ArtifactReferenceCard.svelte';

	let {
		message,
		isStreaming = false,
		streamingContent = '',
		streamingThinking = '',
		streamingToolCalls = [],
		artifacts = [],
		searchQuery = '',
		matchStartIndex = 0,
		activeMatchIndex = -1,
		readonly = false,
		pendingApprovals = [],
		onregenerate,
		onedit,
		onartifactclick,
		onapprove,
		onreject,
		oncancelall,
		onregenerateprompt = undefined,
		onsuggestprompt = undefined
	}: {
		message?: ChatMessageType;
		isStreaming?: boolean;
		streamingContent?: string;
		streamingThinking?: string;
		streamingToolCalls?: ToolCallInfo[];
		artifacts?: ArtifactSummary[];
		searchQuery?: string;
		matchStartIndex?: number;
		activeMatchIndex?: number;
		readonly?: boolean;
		pendingApprovals?: ApprovalRequest[];
		onregenerate?: (messageId: string) => void;
		onedit?: (messageId: string, content: string) => void;
		onartifactclick?: (artifactId: string) => void;
		onapprove?: (approvalId: string, trustLevel?: TrustLevel) => void;
		onreject?: (approvalId: string) => void;
		oncancelall?: () => void;
		onregenerateprompt?: (prompt: string) => void;
		onsuggestprompt?: (prompt: string) => void;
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
		codeMatchStart?: number;
	}

	const segments: Segment[] = $derived.by(() => {
		let cumulativeOffset = matchStartIndex;

		const hasSearchQuery = searchQuery && searchQuery.length >= MIN_QUERY_LENGTH;

		if (parsed.codeBlocks.length === 0) {
			if (hasSearchQuery) {
				const result = highlightHtmlText(
					parsed.html,
					searchQuery,
					cumulativeOffset,
					activeMatchIndex
				);
				return [{ type: 'html' as const, html: result.html }];
			}
			return [{ type: 'html' as const, html: parsed.html }];
		}

		const result: Segment[] = [];
		let remaining = parsed.html;

		for (let idx = 0; idx < parsed.codeBlocks.length; idx++) {
			const placeholder = `<div data-code-block="${idx}"></div>`;
			const pos = remaining.indexOf(placeholder);
			if (pos === -1) continue;
			const before = remaining.slice(0, pos);
			if (before) {
				if (hasSearchQuery) {
					const highlighted = highlightHtmlText(
						before,
						searchQuery,
						cumulativeOffset,
						activeMatchIndex
					);
					result.push({ type: 'html' as const, html: highlighted.html });
					cumulativeOffset += highlighted.matchCount;
				} else {
					result.push({ type: 'html' as const, html: before });
				}
			}
			result.push({ type: 'code' as const, codeIndex: idx, codeMatchStart: cumulativeOffset });
			if (hasSearchQuery) {
				cumulativeOffset += countTextMatches(parsed.codeBlocks[idx].code, searchQuery);
			}
			remaining = remaining.slice(pos + placeholder.length);
		}

		if (remaining) {
			if (hasSearchQuery) {
				const highlighted = highlightHtmlText(
					remaining,
					searchQuery,
					cumulativeOffset,
					activeMatchIndex
				);
				result.push({ type: 'html' as const, html: highlighted.html });
			} else {
				result.push({ type: 'html' as const, html: remaining });
			}
		}

		return result;
	});

	const timestamp = $derived(
		message?.createdAt
			? formatTimestamp(message.createdAt, displaySettingsStore.timestampFormat)
			: ''
	);
</script>

<div class="chat-message" class:user={isUser} class:assistant={!isUser}>
	{#if thinkingContent}
		<ThinkingBlock content={thinkingContent} {isStreaming} />
	{/if}

	{#if toolCalls.length > 0}
		<div class="tool-calls-stack">
			{#each toolCalls as tc (tc.index)}
				<ToolCallBlock
					toolCall={tc}
					approval={pendingApprovals.find((a) => a.toolName === tc.name)}
					{onapprove}
					{onreject}
					{oncancelall}
					{onregenerateprompt}
					oneditregenerateprompt={onsuggestprompt}
				/>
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
					{searchQuery}
					matchStartIndex={segment.codeMatchStart ?? 0}
					{activeMatchIndex}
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
							<img src={imageUrls[img.fileId]} alt={img.originalFilename} class="inline-image" />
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

	{#if artifacts.length > 0}
		<div class="message-artifacts">
			{#each artifacts as artifact (artifact.artifactId)}
				<ArtifactReferenceCard
					artifact={{
						artifactId: artifact.artifactId,
						type: artifact.type,
						title: artifact.title,
						version: artifact.version
					}}
					onclick={() => onartifactclick?.(artifact.artifactId)}
				/>
			{/each}
		</div>
	{/if}

	{#if timestamp || message?.edited}
		<div class="message-meta">
			{#if timestamp}
				<time class="message-time" datetime={message?.createdAt}>{timestamp}</time>
			{/if}
			{#if message?.edited}
				<span class="edited-indicator" aria-label="Edited">(edited)</span>
			{/if}
		</div>
	{/if}

	{#if displayContent && !isStreaming && message && !readonly}
		<MessageActions
			content={message.content}
			messageId={message.id}
			threadId={message.threadId}
			role={isUser ? 'user' : 'assistant'}
			modelName={modelStore.displayLabel}
			feedback={message.feedback ?? null}
			onregenerate={!isUser ? () => onregenerate?.(message.id) : undefined}
			onedit={isUser ? (content) => onedit?.(message.id, content) : undefined}
		/>
	{/if}
</div>

<style>
	.chat-message {
		position: relative;
		min-width: 0;
		max-width: 100%;
		padding: var(--space-3) var(--space-4);
	}

	.chat-message:hover > :global(.message-actions),
	.chat-message:focus-within > :global(.message-actions) {
		opacity: 1;
		pointer-events: auto;
	}

	.chat-message.user {
		width: fit-content;
		max-width: min(88%, 40rem);
		margin-left: auto;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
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
		overflow-wrap: anywhere;
		min-width: 0;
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

	.message-content :global(h1:first-child),
	.message-content :global(h2:first-child),
	.message-content :global(h3:first-child),
	.message-content :global(h4:first-child),
	.message-content :global(h5:first-child),
	.message-content :global(h6:first-child) {
		margin-top: 0;
	}

	.message-content :global(img) {
		max-width: 100%;
		height: auto;
	}

	.message-content :global(table) {
		display: block;
		width: max-content;
		max-width: 100%;
		overflow-x: auto;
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
		color: var(--color-link);
		text-decoration: underline;
		text-decoration-color: var(--color-border-subtle);
		text-underline-offset: 2px;
		transition: text-decoration-color var(--duration-fast) var(--ease-out);
	}

	.message-content :global(a:hover) {
		text-decoration-color: var(--color-link);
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
		max-height: 25rem;
		border-radius: var(--radius-md);
		object-fit: contain;
	}

	.file-attachments {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.message-artifacts {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-2);
		margin-top: var(--space-3);
	}

	.message-meta {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		margin-top: var(--space-3);
	}

	.message-time {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.edited-indicator {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	@media (prefers-reduced-motion: reduce) {
		.streaming-cursor {
			animation: none;
		}
	}

	.message-content :global(.chat-search-match) {
		background: var(--color-search-match-bg);
		border-radius: var(--radius-sm);
		padding: 0 1px;
	}

	.message-content :global(.chat-search-match-active) {
		background: var(--color-search-match-active-bg);
		color: var(--color-search-match-active-fg);
	}

	@media (hover: none) {
		.chat-message.user {
			min-width: min(7.5rem, 100%);
		}
	}

	@media (max-width: 767px) {
		.chat-message {
			padding: var(--space-3);
		}
	}
</style>
