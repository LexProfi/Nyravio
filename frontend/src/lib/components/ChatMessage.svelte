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
	import { untrack } from 'svelte';
	import type {
		ChatMessage as ChatMessageType,
		ToolCallInfo,
		ResponsePhase
	} from '#lib/chat/types.ts';
	import type { ApprovalRequest, TrustLevel } from '#lib/personalToolServers/types.ts';
	import { renderMarkdown, ensureKatexLoaded, DOCUMENT_CITATION_URL } from '#lib/chat/markdown.ts';
	import { highlightHtmlText, countTextMatches, MIN_QUERY_LENGTH } from '#lib/chat/highlight.ts';
	import { extractWebSources, suppliedSources, searchNotice } from '#lib/chat/citations.ts';
	import { api } from '#lib/api/client.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { isImageType } from '#lib/upload/types.ts';
	import { fetchFileUrl } from '#lib/api/client.ts';
	import type { ArtifactSummary } from '#lib/artifact/store.svelte.ts';
	import { GENERATE_IMAGE_TOOL } from '#lib/imagegen/types.ts';
	import ThinkingBlock from './ThinkingBlock.svelte';
	import InlineVisual from './InlineVisual.svelte';
	import CodeBlock from './CodeBlock.svelte';
	import { actionSummary, externalAction } from '#lib/chat/activity.ts';
	import ToolCallBlock from './ToolCallBlock.svelte';
	import MessageActions from './MessageActions.svelte';
	import MessageAttachmentCard from './MessageAttachmentCard.svelte';
	import StatusIndicator from './StatusIndicator.svelte';
	import BranchNavigation from './BranchNavigation.svelte';
	import SourcePanel from './SourcePanel.svelte';
	import CitationTooltip from './CitationTooltip.svelte';
	import InlineEditor from './InlineEditor.svelte';
	import MemoryStoredIndicator from './MemoryStoredIndicator.svelte';
	import MemoryRecalledBadge from './MemoryRecalledBadge.svelte';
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
		onsuggestprompt = undefined,
		siblingIndex = -1,
		siblingCount = 0,
		onsiblingnavigate = undefined,
		memoryRecalledCount: liveMemory = 0,
		provenance: liveProof,
		citations: liveCitations,
		phaseStartedAt = Date.now(),
		canvasGenerating = false,
		responsePhase,
		oncancel,
		streamingModelId = null
	}: {
		message?: Pick<
			ChatMessageType,
			| 'id'
			| 'threadId'
			| 'role'
			| 'content'
			| 'createdAt'
			| 'edited'
			| 'modelId'
			| 'finishReason'
			| 'attachments'
			| 'thinkingContent'
			| 'toolCalls'
			| 'provenance'
			| 'citations'
			| 'feedback'
		>;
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
		siblingIndex?: number;
		siblingCount?: number;
		onsiblingnavigate?: (direction: 'previous' | 'next') => void;
		memoryRecalledCount?: number;
		provenance?: ChatMessageType['provenance'];
		citations?: ChatMessageType['citations'];
		phaseStartedAt?: number;
		canvasGenerating?: boolean;
		responsePhase?: ResponsePhase;
		oncancel?: () => void;
		streamingModelId?: string | null;
	} = $props();

	let isEditingResponse = $state(false);
	let editSaveError = $state('');

	async function handleSaveResponseEdit(newContent: string) {
		if (!message) return;
		editSaveError = '';
		try {
			await api.patch(
				`/api/threads/${encodeURIComponent(message.threadId)}/messages/${encodeURIComponent(message.id)}`,
				{
					content: newContent
				}
			);
			message.content = newContent;
			message.edited = true;
			isEditingResponse = false;
		} catch {
			editSaveError = 'Failed to save edit';
		}
	}

	const isUser = $derived(message?.role === 'user');
	const displayContent = $derived.by(() => {
		const content = isStreaming ? streamingContent : (message?.content ?? '');
		if (isUser || !artifacts.length || message?.edited) return content;
		// Older histories may contain only the empty fence left after extraction.
		return /^(`{3,}|~{3,})[\w.+#-]*[ \t]*\r?\n\s*\1$/.test(content.trim()) || !content.trim()
			? ''
			: content;
	});
	const thinkingContent = $derived(
		isStreaming ? streamingThinking : (message?.thinkingContent ?? '')
	);
	const toolCalls = $derived(isStreaming ? streamingToolCalls : (message?.toolCalls ?? []));
	const awaitingImage = (call: ToolCallInfo) =>
		call.name === GENERATE_IMAGE_TOOL && (call.status === 'pending' || call.status === 'running');
	const pendingImage = $derived(isStreaming ? toolCalls.find(awaitingImage) : undefined);
	const phase = $derived(
		!isStreaming
			? 'idle'
			: pendingApprovals.length
				? 'approval'
				: (responsePhase ??
					(toolCalls.length
						? 'tools'
						: displayContent.trim()
							? 'text'
							: thinkingContent
								? 'thinking'
								: 'waiting'))
	);

	// Prose can resume while the renderer is still preparing a closed fence.
	let loadingPreviews = $state(0);
	function reservePreview() {
		untrack(() => loadingPreviews++);
		return () => {
			loadingPreviews--;
		};
	}

	// Attach the caret to the last rendered block. A sibling of a paragraph
	// would occupy a new line even when the paragraph still has room.
	function cursor(node: HTMLElement) {
		$effect(() => {
			if (phase !== 'text' || pendingImage || loadingPreviews || !displayContent.trim()) return;
			void segments;
			let tail = node.lastElementChild;
			while (
				tail?.matches('ul,ol,blockquote,li,.markdown-table,table,tbody,thead,tr') &&
				tail.lastElementChild?.matches('p,li,ol,ul,table,thead,tbody,tr,td,th')
			)
				tail = tail.lastElementChild;
			if (!tail?.matches('p,li,h1,h2,h3,h4,h5,h6,td,th,.code-block') || !tail.textContent?.trim())
				return;
			tail.classList.add('streaming-cursor');
			return () => tail.classList.remove('streaming-cursor');
		});
	}

	const proof = $derived(
		isStreaming ? liveProof : message?.edited ? undefined : message?.provenance
	);
	const citations = $derived(isStreaming ? liveCitations : message?.citations);
	function annotateDocuments(node: HTMLElement) {
		$effect(() => {
			const known = new Set(citations?.map((c) => c.locator));
			void parsed;
			for (const link of node.querySelectorAll<HTMLAnchorElement>('a[href]')) {
				const href = link.getAttribute('href') ?? '';
				if (DOCUMENT_CITATION_URL.test(href) && known.has(href))
					link.setAttribute('aria-label', 'Open cited document excerpt');
			}
		});
	}
	const memoryRecalledCount = $derived(isStreaming ? liveMemory : 0);
	const summary = $derived(actionSummary(toolCalls, proof));
	const notice = $derived(searchNotice(proof));
	const webSources = $derived(
		isUser || isStreaming || readonly || !message || message.edited
			? []
			: proof
				? suppliedSources(proof)
				: extractWebSources(toolCalls)
	);
	const webSourceMap = $derived(new Map(webSources.map((s) => [s.index, s])));
	const attachments = $derived(message?.attachments ?? []);
	const imageAttachments = $derived(attachments.filter((a) => isImageType(a.contentType)));
	const fileAttachments = $derived(attachments.filter((a) => !isImageType(a.contentType)));

	let imageUrls = $state<Record<string, string>>({});
	let katexReady = $state(false);
	let tooltipSource = $state<{
		source: import('#lib/chat/types.ts').WebSource;
		x: number;
		y: number;
	} | null>(null);
	let tooltipTimer = $state<ReturnType<typeof setTimeout> | null>(null);
	let panel = $state<SourcePanel>();
	let documentSource = $state<
		{ fileName: string; text: string } | 'loading' | 'unavailable' | null
	>(null);
	let documentSourceRequest = 0;

	$effect(() => {
		ensureKatexLoaded().then((loaded) => {
			if (loaded) katexReady = true;
		});
	});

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

	// katexReady is read to force re-derive when KaTeX loads asynchronously
	const parsed = $derived.by(() => {
		void katexReady;
		return renderMarkdown(displayContent, !isUser && webSourceMap.size ? webSourceMap : undefined);
	});

	type Segment =
		| { type: 'html'; html: string }
		| { type: 'code' | 'visual'; codeIndex: number; codeMatchStart: number };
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
		let visualCount = 0;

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
			const block = parsed.codeBlocks[idx];
			const matches = hasSearchQuery ? countTextMatches(block.code, searchQuery) : 0;
			// Bound live canvases and layout jobs for messages with many small fences.
			const render =
				!isUser &&
				(isStreaming || message?.role === 'assistant') &&
				block.visual &&
				(block.closed || isStreaming) &&
				matches === 0 &&
				visualCount++ < 12;
			result.push({
				type: render ? 'visual' : 'code',
				codeIndex: idx,
				codeMatchStart: cumulativeOffset
			});
			cumulativeOffset += matches;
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

	const registration = $derived(isStreaming ? streamingModelId : message?.modelId);
	const modelLabel = $derived(
		!readonly && (isStreaming || message?.role === 'assistant')
			? modelStore.displayNameFor(registration)
			: undefined
	);
	const showAttribution = $derived(!readonly && (message?.role === 'assistant' || isStreaming));

	function getCitationIndex(el: Element): number | null {
		const marker = el.closest('.citation-marker') as HTMLElement | null;
		if (!marker) return null;
		const idx = parseInt(marker.dataset.citation ?? '', 10);
		return Number.isFinite(idx) ? idx : null;
	}

	function handleContentMouseover(e: MouseEvent | FocusEvent) {
		const idx = getCitationIndex(e.target as Element);
		if (idx === null || !webSourceMap.has(idx)) {
			clearTooltipTimer();
			return;
		}
		if (tooltipTimer) return;
		tooltipTimer = setTimeout(() => {
			const source = webSourceMap.get(idx);
			if (!source) return;
			const rect = (e.target as Element).getBoundingClientRect();
			tooltipSource = { source, x: rect.left, y: rect.bottom + 4 };
		}, 400);
	}

	function handleContentMouseout(e: MouseEvent | FocusEvent) {
		const idx = getCitationIndex(e.target as Element);
		if (idx !== null) {
			clearTooltipTimer();
			tooltipSource = null;
		}
	}

	function openDocument(href: string) {
		if (panel && proof?.rounds.some((r) => r.documents > 0)) {
			panel.reveal(href);
			return;
		}
		const requestId = ++documentSourceRequest;
		documentSource = 'loading';
		void api.get<{ fileName: string; text: string }>(href).then(
			(source) => {
				if (documentSourceRequest === requestId) documentSource = source;
			},
			() => {
				if (documentSourceRequest === requestId) documentSource = 'unavailable';
			}
		);
	}

	function handleContentClick(e: MouseEvent | KeyboardEvent) {
		const link = (e.target as Element).closest('a');
		const href = link?.getAttribute('href');
		if (href && DOCUMENT_CITATION_URL.test(href)) {
			e.preventDefault();
			openDocument(href);
			return;
		}
		const idx = getCitationIndex(e.target as Element);
		if (idx === null || !webSourceMap.has(idx)) return;
		clearTooltipTimer();
		tooltipSource = null;
		panel?.reveal(idx);
	}

	$effect(() => {
		if (!tooltipSource) return;
		function dismiss() {
			tooltipSource = null;
		}
		window.addEventListener('scroll', dismiss, true);
		window.addEventListener('resize', dismiss);
		return () => {
			window.removeEventListener('scroll', dismiss, true);
			window.removeEventListener('resize', dismiss);
		};
	});

	function clearTooltipTimer() {
		if (tooltipTimer) {
			clearTimeout(tooltipTimer);
			tooltipTimer = null;
		}
	}
</script>

<div class="chat-message" class:user={isUser} class:assistant={!isUser}>
	{#if thinkingContent}
		<ThinkingBlock content={thinkingContent} isStreaming={phase === 'thinking'} />
	{/if}

	{#if isEditingResponse && message}
		<InlineEditor
			content={message.content}
			onsave={handleSaveResponseEdit}
			oncancel={() => {
				isEditingResponse = false;
				editSaveError = '';
			}}
		/>
		{#if editSaveError}
			<div class="edit-error" role="alert">{editSaveError}</div>
		{/if}
	{:else if message?.finishReason === 'partial'}
		<small>Partial response · Saved</small>
		<div class="message-content" style="white-space: pre-wrap; overflow-wrap:anywhere">
			{#each message.content.split(/(\[Document source\]\(\/api\/corpora\/citations\/[A-Za-z0-9_.-]+\))/) as part, i (i)}
				{@const href = part.slice('[Document source]('.length, -1)}
				{#if i % 2 && !readonly && !message.edited && DOCUMENT_CITATION_URL.test(href)}<button
						type="button"
						class="partial-citation"
						onclick={() => openDocument(href)}>Document source</button
					>{:else}{part}{/if}
			{/each}
		</div>
	{:else if displayContent.trim()}
		<!-- eslint-disable svelte/no-at-html-tags -- XSS-safe: all user input HTML-escaped in renderMarkdown -->
		<!-- svelte-ignore a11y_no_static_element_interactions -->
		<div
			class="message-content"
			data-size={preferencesStore.preferences.messageFontSize}
			class:typing={phase === 'text'}
			{@attach cursor}
			{@attach annotateDocuments}
			onmouseover={webSources.length > 0 ? handleContentMouseover : undefined}
			onmouseout={webSources.length > 0 ? handleContentMouseout : undefined}
			onfocusin={webSources.length ? handleContentMouseover : undefined}
			onfocusout={webSources.length ? handleContentMouseout : undefined}
			onclick={handleContentClick}
			onkeydown={webSources.length > 0
				? (e) => {
						if (
							(e.key === 'Enter' || e.key === ' ') &&
							getCitationIndex(e.target as Element) !== null
						) {
							e.preventDefault();
							handleContentClick(e);
						}
					}
				: undefined}
		>
			{#each segments as segment, i (i)}
				{#if segment.type === 'visual'}
					{@const block = parsed.codeBlocks[segment.codeIndex]}

					<InlineVisual
						pending={!block.closed}
						onloading={isStreaming ? reservePreview : undefined}
						language={block.visual!}
						code={block.code}
						line={block.line}
						messageId={readonly || isStreaming ? undefined : message?.id}
						threadId={message?.threadId}
					/>
				{:else if segment.type === 'code'}
					<CodeBlock
						code={parsed.codeBlocks[segment.codeIndex].code}
						language={parsed.codeBlocks[segment.codeIndex].language}
						{searchQuery}
						matchStartIndex={segment.codeMatchStart ?? 0}
						{activeMatchIndex}
					/>
				{:else if segment.type === 'html' && segment.html}
					{@html segment.html}
				{/if}
			{/each}
		</div>
	{/if}

	{#if isStreaming && !(phase === 'artifact' && canvasGenerating)}
		<StatusIndicator {phase} {toolCalls} startedAt={phaseStartedAt} {oncancel} />
	{/if}
	{#if !isUser}
		{#each toolCalls as tc, index (index + ':' + tc.id)}
			{@const approval = pendingApprovals.find((a) =>
				a.toolCallId
					? a.toolCallId === tc.id
					: a.toolName === tc.name &&
						toolCalls.filter((t) => t.name === tc.name).length === 1 &&
						pendingApprovals.filter((t) => t.toolName === tc.name).length === 1
			)}
			{@const visible =
				tc.status === 'awaiting_approval'
					? isStreaming && (!approval || approval === pendingApprovals[0])
					: (tc.status === 'failed' &&
							!externalAction(tc.name) &&
							!(tc.name === 'web_search' && notice)) ||
						tc.name === GENERATE_IMAGE_TOOL ||
						tc.name === 'remember' ||
						tc.name === 'forget'}
			{#if visible && (!awaitingImage(tc) || tc === pendingImage)}
				<ToolCallBlock
					toolCall={tc}
					{approval}
					queueSize={pendingApprovals.length}
					{onapprove}
					{onreject}
					{oncancelall}
					{onregenerateprompt}
					oneditregenerateprompt={onsuggestprompt}
				/>
			{/if}
		{/each}
		{#if summary}<small class="failure" role="status">{summary}</small>{/if}
		<MemoryStoredIndicator {toolCalls} />
	{/if}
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

	{#if notice}<small role="status">{notice}</small>{/if}
	{#if documentSource}
		<div class="document-source" aria-live="polite">
			<button
				type="button"
				onclick={() => {
					documentSourceRequest++;
					documentSource = null;
				}}>Close source</button
			>
			{#if documentSource === 'loading'}
				<p>Loading source…</p>
			{:else if documentSource === 'unavailable'}
				<p>Source unavailable</p>
			{:else}
				<strong>{documentSource.fileName}</strong>
				<blockquote>{documentSource.text}</blockquote>
			{/if}
		</div>
	{/if}
	{#if tooltipSource}
		<CitationTooltip source={tooltipSource.source} x={tooltipSource.x} y={tooltipSource.y} />
	{/if}

	{#if timestamp || message?.edited || showAttribution || siblingCount > 1 || memoryRecalledCount > 0}
		<div class="message-meta">
			{#if showAttribution}
				<span class="model-label" role="note" aria-label="Response model" title={modelLabel}
					>{modelLabel ?? 'Assistant'}</span
				>
			{/if}
			{#if timestamp}
				<time class="message-time" datetime={message?.createdAt}>{timestamp}</time>
			{/if}
			{#if memoryRecalledCount > 0}
				<MemoryRecalledBadge count={memoryRecalledCount} />
			{/if}
			{#if siblingCount > 1 && onsiblingnavigate}
				<BranchNavigation
					currentIndex={siblingIndex}
					totalCount={siblingCount}
					onprevious={() => onsiblingnavigate?.('previous')}
					onnext={() => onsiblingnavigate?.('next')}
				/>
			{/if}
			{#if message?.edited}
				<span class="edited-indicator" aria-label="Edited">(edited)</span>
			{/if}
		</div>
	{/if}

	{#if message && !isUser && !readonly && !isStreaming && !message.edited && (webSources.length || proof)}
		{#key message.id}
			<SourcePanel
				partial={message.finishReason === 'partial'}
				bind:this={panel}
				sources={webSources}
				html={parsed.html}
				{proof}
				messageId={message.id}
				threadId={message.threadId}
			/>
		{/key}
	{/if}
	{#if (displayContent || artifacts.length) && !isStreaming && message && !readonly}
		<MessageActions
			content={displayContent}
			messageId={message.id}
			threadId={message.threadId}
			role={isUser ? 'user' : 'assistant'}
			modelName={modelLabel ?? ''}
			feedback={message.feedback ?? null}
			onregenerate={!isUser ? () => onregenerate?.(message.id) : undefined}
			onedit={isUser ? (content) => onedit?.(message.id, content) : undefined}
			oneditresponse={!isUser && displayContent
				? () => {
						isEditingResponse = true;
					}
				: undefined}
		/>
	{/if}
</div>

<style>
	.failure {
		display: block;
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
	}
	.partial-citation {
		background: transparent;
		border: none;
		padding: 0;
		color: inherit;
		text-decoration: underline;
		cursor: pointer;
		font: inherit;
	}
	.document-source {
		margin-block: 0.75rem;
	}
	.document-source button {
		display: block;
		margin-block-end: 0.5rem;
		text-decoration: underline;
	}
	.document-source strong {
		display: block;
		overflow-wrap: anywhere;
	}
	.document-source blockquote {
		max-block-size: 18rem;
		overflow: auto;
		white-space: pre-wrap;
		overflow-wrap: anywhere;
	}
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

	.edit-error {
		font-size: var(--font-size-xs);
		color: var(--color-text-error);
		margin-top: var(--space-1);
	}

	.message-content {
		font-size: var(--font-size-base);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-primary);
		overflow-wrap: anywhere;
		min-width: 0;
	}

	.message-content[data-size='SMALL'] {
		font-size: var(--font-size-sm);
	}

	.message-content[data-size='LARGE'] {
		font-size: var(--font-size-lg);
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

	.message-content :global(.markdown-table),
	.message-content :global(.code-block) {
		margin-block: 0.75rem;
	}
	.message-content :global(.markdown-table table) {
		width: 100%;
		border-collapse: collapse;
		font-variant-numeric: tabular-nums;
	}
	.message-content :global(.markdown-table tr:not(:last-child)),
	.message-content :global(.markdown-table thead) {
		border-bottom: 1px solid var(--color-border-subtle);
	}
	.message-content :global(th),
	.message-content :global(td) {
		padding: var(--space-1_5) var(--space-2);
		text-align: start;
		vertical-align: top;
	}

	@media (max-width: 480px) {
		/* Compact comparisons fit on phones. Preserve the scrolling grid for wide tables. */
		.message-content :global(.markdown-table table:not(:has(th:nth-child(5))) :is(th, td)) {
			min-width: 0;
			padding-inline: var(--space-1);
			font-size: var(--font-size-sm);
		}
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

	.message-content :global(ul) {
		list-style: disc;
	}
	.message-content :global(ol) {
		list-style: decimal;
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

	.message-content :global(.streaming-cursor:not(.code-block))::after,
	.message-content :global(.streaming-cursor.code-block pre code)::after {
		content: '';
		display: inline-block;
		width: var(--space-0_5);
		height: 1.1em;
		background: var(--color-accent-base);
		margin-left: var(--space-0_5);
		vertical-align: text-bottom;
		opacity: var(--caret-opacity, 1);
	}

	/* The Markdown nodes change for every token. Keep the animation on
       their stable parent so rapid deltas never restart the blink. */
	.message-content.typing {
		animation: blink 1s step-end infinite;
	}

	@keyframes blink {
		0%,
		100% {
			--caret-opacity: 1;
		}
		50% {
			--caret-opacity: 0;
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
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.edited-indicator {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.model-label {
		min-width: 0;
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}
	@media (prefers-reduced-motion: reduce) {
		.message-content.typing {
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

	.message-content :global(.citation-marker) {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		min-width: 1.2em;
		height: 1.2em;
		padding: 0 3px;
		margin: 0 1px;
		border-radius: var(--radius-sm);
		background: var(--color-accent-subtle);
		color: var(--color-accent-default);
		font-size: 0.7em;
		font-weight: var(--font-weight-semibold);
		cursor: pointer;
		vertical-align: super;
		line-height: 1;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.message-content :global(.citation-marker:hover) {
		background: var(--color-accent-base);
		color: var(--color-accent-text);
	}

	.message-content :global(.math-block) {
		overflow-x: auto;
		padding: var(--space-2) 0;
		text-align: center;
	}

	.message-content :global(.math-fallback) {
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
	}

	.message-content :global(.katex-display) {
		margin: 0;
	}

	@media (hover: none) {
		.chat-message.user {
			min-width: min(8rem, 100%);
		}
	}

	@media (max-width: 767px) {
		.chat-message {
			padding: var(--space-3);
		}
	}
</style>
