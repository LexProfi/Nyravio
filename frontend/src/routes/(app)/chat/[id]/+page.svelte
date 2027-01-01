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
	import ConversationApproval from '#lib/components/ConversationApproval.svelte';
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
	import { SvelteSet } from 'svelte/reactivity';
	import { beforeNavigate, goto } from '$app/navigation';
	import { page } from '$app/state';
	import { tick, onMount, untrack } from 'svelte';
	import { fly, fade } from 'svelte/transition';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { chatSearchStore } from '#lib/chat/search.svelte.ts';
	import { MIN_QUERY_LENGTH } from '#lib/chat/highlight.ts';
	import { projectStore } from '#lib/projects/store.svelte.ts';
	import { uploadStore } from '#lib/upload/store.svelte.ts';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { scrollPositionStore } from '#lib/stores/scrollPosition.svelte.ts';
	import { shortcutStore } from '#lib/shortcuts/registry.svelte.ts';

	const artifactStore = $derived(chatStore.artifacts);
	import { composerBridge } from '#lib/artifact/composer-bridge.svelte.ts';
	import ConfirmDialog from '#lib/components/ConfirmDialog.svelte';
	import type { ChatMessage as Message } from '#lib/chat/types.ts';
	import { plainPartial } from '#lib/chat/citations.ts';
	import ChatMessage from '#lib/components/ChatMessage.svelte';
	import ModelSwitchDivider from '#lib/components/ModelSwitchDivider.svelte';
	import SystemReadinessBanner from '#lib/components/SystemReadinessBanner.svelte';
	import ChatComposer from '#lib/components/ChatComposer.svelte';
	import ChatSearchBar from '#lib/components/ChatSearchBar.svelte';
	import ScrollToBottom from '#lib/components/ScrollToBottom.svelte';
	import SuggestionChips from '#lib/components/SuggestionChips.svelte';
	import ChatMessageSkeleton from '#lib/components/ChatMessageSkeleton.svelte';
	import StreamingError from '#lib/errors/StreamingError.svelte';
	import AriaAnnouncer from '#lib/components/AriaAnnouncer.svelte';
	import AgentTaskProgress from '#lib/components/AgentTaskProgress.svelte';
	import Spinner from '#lib/components/Spinner.svelte';
	import ArtifactCanvas from '#lib/components/artifact/ArtifactCanvas.svelte';
	import ArtifactDivider from '#lib/components/artifact/ArtifactDivider.svelte';
	import { corpusStore } from '#lib/corpus/store.svelte.ts';
	import KnowledgeSourcesBar from '#lib/components/KnowledgeSourcesBar.svelte';
	import { errorStore } from '#lib/errors/store.svelte.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { RateLimitError } from '#lib/api/types.ts';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { toast } from 'svelte-sonner';

	const userId = $derived(authService.user?.id);
	let { data } = $props();

	let messageContainer: HTMLDivElement | undefined = $state(undefined);
	let contentColumn: HTMLDivElement | undefined = $state(undefined);
	let searchHit = $state<string>();
	let isAtBottom = $state(true);

	let skipAnimation = $state(true);
	let unreadCount = $state(0);
	let composer = $state<ReturnType<typeof ChatComposer>>();
	let prefill = $state<{ threadId: string; content: string } | null>(null);
	let editMessageId = $state('');
	let previousMessageCount = $state(0);

	let isDragging = $state(false);
	let dragCounter = 0;
	let searchTriggerElement: Element | null = null;
	const canKeep = $derived(
		!!chatStore.partial?.receipt &&
			!chatStore.stopUnconfirmed &&
			!chatStore.synchronizationFailed &&
			!chatStore.isSynchronizing
	);
	let decision = $state<((discard: boolean) => void) | null>(null);

	function resolvePartial() {
		const draft = chatStore.partial;
		const thread = data.threadId;
		return new Promise<boolean>((resolve) => {
			if (decision || !draft || draft.saving) return resolve(false);
			decision = (confirmed) => {
				decision = null;
				if (
					!confirmed ||
					thread !== chatStore.activeThreadId ||
					draft !== chatStore.partial ||
					draft.saving
				)
					return resolve(false);
				chatStore.discardPartial();
				resolve(true);
			};
		});
	}

	function keepAndStay() {
		decision?.(false);
		void chatStore.keepPartial();
	}

	async function handleSiblingNavigate(messageId: string, direction: 'previous' | 'next') {
		const ids = chatStore.messages.find((m) => m.id === messageId)?.siblingIds;
		const threadId = data.threadId;
		if (!ids || chatStore.isSynchronizing || chatStore.isStreaming || chatStore.isSwitchingBranch)
			return;
		const index = ids.indexOf(messageId);
		const target = ids[index + (direction === 'previous' ? -1 : 1)];
		if (index < 0 || !target) return;
		if (chatStore.partial && !(await resolvePartial())) return;
		try {
			cancelEdit();
			searchHit = undefined;
			await chatStore.switchToBranch(threadId, target);
		} catch {
			if (data.threadId === threadId)
				toast.error('Could not switch response. Reload the conversation before continuing.');
		}
	}

	const canvasMode = $derived(artifactStore.canvasMode);
	const isDesktop = $derived(breakpointStore.isWide);
	const canvasVisible = $derived(
		canvasMode !== 'hidden' && !(canvasMode === 'minimized' && !isDesktop)
	);
	const canvasDocked = $derived(canvasMode === 'docked');
	const canvasMaximized = $derived(canvasMode === 'maximized');
	const useDockedLayout = $derived((canvasDocked || canvasMode === 'minimized') && isDesktop);
	const useModalCanvas = $derived(
		canvasVisible && !canvasMaximized && !isDesktop && canvasMode !== 'minimized'
	);
	const useFlexRatios = $derived(canvasDocked && isDesktop);
	const chatColumnStyle = $derived(
		useFlexRatios ? `flex: ${1 - artifactStore.canvasWidthRatio}` : ''
	);
	const canvasColumnStyle = $derived(
		useFlexRatios ? `flex: ${artifactStore.canvasWidthRatio}` : ''
	);

	function handleCanvasRatioChange(ratio: number) {
		artifactStore.setCanvasWidthRatio(ratio);
	}

	function handleCanvasBack() {
		if (artifactStore.saving) return;
		if (artifactStore.isDirty && !window.confirm('Discard unsaved changes?')) return;
		artifactStore.closeCanvas();
	}

	beforeNavigate(({ from, to, willUnload, cancel }) => {
		decision?.(false);
		if (willUnload && chatStore.hasUnsavedResponses) return cancel();
		if (!artifactStore.isDirty || (!willUnload && from?.url.pathname === to?.url.pathname)) return;
		if (willUnload || artifactStore.saving || !window.confirm('Discard unsaved changes?')) cancel();
		else artifactStore.closeCanvas();
	});

	let openedThread = $state('');
	$effect(() => {
		if (userId && openedThread === data.threadId && chatStore.activeThreadId === null) {
			void goto('/', { replaceState: true });
		}
	});

	const destination = $derived(
		page.state.conversationHit?.threadId === data.threadId ? page.state.conversationHit : undefined
	);
	const currentThread = $derived(
		chatStore.threads.find((t) => t.id === data.threadId) ?? destination
	);

	$effect(() => {
		if (!userId) return;
		const projectId = currentThread?.projectId;
		const projectName = projectId && projectStore.getProjectName(projectId);
		if (currentThread) {
			untrack(() => {
				const context = projectStore.activeContext;
				if (!projectId && context.type !== 'personal')
					projectStore.setContext({ type: 'personal' });
				if (
					projectId &&
					projectName &&
					(context.type !== 'project' || context.projectId !== projectId)
				)
					projectStore.setContext({ type: 'project', projectId, projectName });
			});
		}
		if (data.threadId) {
			untrack(() => corpusStore.loadKnowledgeSources(projectId ?? undefined));
		}
	});

	$effect(() => {
		const threadId = data.threadId;
		const hit = destination;
		let cancelled = false;
		untrack(async () => {
			const changed = openedThread !== threadId;
			const prev = chatStore.activeThreadId;
			if (changed) {
				if (prev && prev !== threadId && messageContainer)
					scrollPositionStore.save(prev, messageContainer.scrollTop, isAtBottom);
				openedThread = threadId;
				uploadStore.clearAll();
				cancelAnimationFrame(searchDebounceTimer);
				chatSearchStore.close();
				unreadCount = 0;
				skipAnimation = true;
				prefill = null;
				editMessageId = '';
				isAtBottom = true;
			}
			searchHit = undefined;
			if (hit?.projectId && !projectStore.projects.some((p) => p.id === hit.projectId))
				void projectStore.loadProject(hit.projectId);
			try {
				const loaded = !changed || (await chatStore.setActiveThread(threadId, !!hit));
				if (cancelled || !userId) return;
				if (!loaded) {
					if (chatStore.activeThreadId === null) toast.error('Chat thread not found');
					else toast.error('Failed to load chat thread');
					return;
				}
				if (hit?.messageId) {
					const found = await chatStore.loadHistoryPage(threadId, hit.messageId);
					if (cancelled || chatStore.activeThreadId !== threadId) return;
					if (found) searchHit = hit.messageId;
					else toast.error('Message unavailable in the active conversation');
				}
				await tick();
				if (cancelled || !messageContainer || chatStore.activeThreadId !== threadId) return;
				const target = messageContainer.querySelector<HTMLElement>('[data-search-hit]');
				if (target) {
					isAtBottom = false;
					target.scrollIntoView({
						block: target.offsetHeight > messageContainer.clientHeight ? 'start' : 'center',
						behavior: 'instant'
					});
					trackScroll();
				} else if (changed) {
					const saved = scrollPositionStore.restore(threadId);
					if (saved && !saved.wasAtBottom) {
						isAtBottom = false;
						messageContainer.scrollTop = saved.scrollTop;
					} else scrollToBottom();
				}
				previousMessageCount = chatStore.messages.length;
			} catch {
				if (!cancelled) toast.error('Failed to load chat thread');
			} finally {
				if (!cancelled) skipAnimation = false;
			}
		});
		return () => {
			cancelled = true;
		};
	});

	$effect(() => {
		const prefill = composerBridge.pendingPrefill;
		if (prefill) {
			setPrefill(composerBridge.consume() ?? '');
			editMessageId = '';
		}
	});

	$effect(() => {
		if (canvasVisible) {
			shortcutStore.addSupplementaryContext('canvas');
		} else {
			shortcutStore.removeSupplementaryContext('canvas');
		}
	});

	onMount(() => {
		shortcutStore.setActiveContext('chat');
		shortcutStore.registerAction('toggle-canvas', () => {
			if (artifactStore.isDirty) handleCanvasBack();
			else artifactStore.toggleCanvas();
		});
		shortcutStore.registerAction('stop-generation', handleStop);
		shortcutStore.registerAction('regenerate-response', () => {
			const messages = chatStore.messages;
			const lastAssistant = [...messages].reverse().find((m) => m.role === 'assistant');
			if (lastAssistant) handleRegenerate(lastAssistant.id);
		});
		shortcutStore.registerAction('focus-chat-input', () => {
			const textarea = document.querySelector<HTMLTextAreaElement>('[aria-label="Message input"]');
			textarea?.focus();
		});
		shortcutStore.registerAction('find-in-chat', () => {
			if (chatSearchStore.isOpen) {
				chatSearchStore.close();
				if (searchTriggerElement instanceof HTMLElement) {
					searchTriggerElement.focus();
				}
				searchTriggerElement = null;
			} else {
				searchTriggerElement = document.activeElement;
				chatSearchStore.open();
			}
		});

		return () => {
			shortcutStore.setActiveContext('global');
			shortcutStore.removeSupplementaryContext('canvas');
			shortcutStore.unregisterAction('toggle-canvas');
			shortcutStore.unregisterAction('stop-generation');
			shortcutStore.unregisterAction('regenerate-response');
			shortcutStore.unregisterAction('focus-chat-input');
			shortcutStore.unregisterAction('find-in-chat');
			chatSearchStore.close();

			cancelAnimationFrame(searchDebounceTimer);
			if (chatStore.activeThreadId && messageContainer) {
				scrollPositionStore.save(chatStore.activeThreadId, messageContainer.scrollTop, isAtBottom);
			}
			uploadStore.clearAll();
			corpusStore.clearKnowledgeSources();
		};
	});

	// Observe only committed content, after restoring a search hit or scroll anchor.
	$effect(() => {
		const root = messageContainer,
			id = data.threadId,
			answer = chatStore.unreadAnswerId;
		if (
			!root ||
			skipAnimation ||
			chatStore.activeThreadId !== id ||
			chatStore.isLoadingMessages ||
			chatStore.isSwitchingBranch ||
			chatStore.isSynchronizing ||
			typeof IntersectionObserver === 'undefined'
		)
			return;
		const error = chatStore.streamingError;
		if (!answer && !error) return;
		void chatStore.messages;
		if (answer) void artifactStore.getArtifactsForMessage(id, answer);
		const visible = new SvelteSet<Element>();
		function check() {
			if (
				document.visibilityState !== 'visible' ||
				!document.hasFocus() ||
				chatStore.activeThreadId !== id
			)
				return;
			const bounds = root!.getBoundingClientRect();
			for (const row of visible) {
				const rect = row.getBoundingClientRect();
				const top = Math.max(0, bounds.top, rect.top),
					bottom = Math.min(innerHeight, bounds.bottom, rect.bottom);
				if (
					bottom - top < Math.min(12, rect.height) ||
					!row.contains(document.elementFromPoint(rect.left + rect.width / 2, (top + bottom) / 2))
				)
					continue;
				if (row.hasAttribute('data-unread')) {
					if (answer && row.getAttribute('data-unread') === answer)
						void chatStore.markVisible(id, answer);
				} else if (error) chatStore.markErrorVisible(id);
			}
		}
		const observer = new IntersectionObserver(
			(entries) => {
				for (const entry of entries) {
					if (entry.isIntersecting) visible.add(entry.target);
					else visible.delete(entry.target);
				}
				check();
			},
			{ root, threshold: [0, 0.01, 0.5] }
		);
		const frame = requestAnimationFrame(() =>
			root
				.querySelectorAll('[data-unread],.streaming-error-container')
				.forEach((row) => observer.observe(row))
		);
		window.addEventListener('focus', check);
		document.addEventListener('visibilitychange', check);
		root.addEventListener('scrollend', check);
		return () => {
			cancelAnimationFrame(frame);
			observer.disconnect();
			window.removeEventListener('focus', check);
			document.removeEventListener('visibilitychange', check);
			root.removeEventListener('scrollend', check);
		};
	});
	// Following is a scroll decision. A transient change in the height of an
	// optimistic row must not turn it off during reconciliation.
	function trackScroll() {
		if (!messageContainer) return;
		isAtBottom =
			messageContainer.scrollHeight - messageContainer.scrollTop - messageContainer.clientHeight <=
			100;
		if (isAtBottom) unreadCount = 0;
	}

	$effect(() => {
		if (!messageContainer || !contentColumn || typeof ResizeObserver === 'undefined') return;
		const observer = new ResizeObserver(() => {
			if (isAtBottom && preferencesStore.preferences.autoScrollEnabled !== false) scrollToBottom();
		});
		observer.observe(messageContainer);
		observer.observe(contentColumn);
		return () => observer.disconnect();
	});

	$effect(() => {
		const count = chatStore.messages.length;
		untrack(() => {
			if (
				!isAtBottom &&
				!chatStore.isLoadingOlderMessages &&
				!skipAnimation &&
				count > previousMessageCount
			)
				unreadCount += count - previousMessageCount;
			previousMessageCount = count;
		});
	});

	async function loadEarlier() {
		const list = messageContainer;
		if (!list) return;
		const listTop = list.getBoundingClientRect().top;
		const anchor = Array.from(list.querySelectorAll<HTMLElement>('.message-row--chat')).find(
			(row) => row.getBoundingClientRect().bottom > listTop
		);
		if (!anchor) return;
		const top = anchor.getBoundingClientRect().top;
		const start = list.scrollTop;
		await chatStore.loadOlderMessages(data.threadId);
		await tick();
		if (anchor.isConnected && list === messageContainer && start === list.scrollTop) {
			list.scrollTop += anchor.getBoundingClientRect().top - top;
			trackScroll();
		}
	}

	function scrollToBottom() {
		if (messageContainer) {
			messageContainer.scrollTo({ top: messageContainer.scrollHeight, behavior: 'instant' });
		}
	}

	function handleScrollToBottom() {
		isAtBottom = true;
		scrollToBottom();
		unreadCount = 0;
	}

	async function handleSend(content: string, fileIds?: string[], systemComponent?: string) {
		if (!modelStore.canGenerate) {
			toast.error(modelStore.guidance.message);
			return false;
		}
		const threadId = data.threadId;
		const pendingEditId = editMessageId;
		if (chatStore.partial && !(await resolvePartial())) return false;
		try {
			if (pendingEditId) {
				await chatStore.editAndResend(pendingEditId, content);
			} else {
				await chatStore.sendMessage(content, data.threadId, fileIds, systemComponent);
			}
			if (threadId !== data.threadId || chatStore.activeThreadId !== threadId) return false;
			prefill = null;
			editMessageId = '';
			return true;
		} catch (err) {
			if (err instanceof RateLimitError) {
				errorStore.setRateLimit(err.retryAfterMs);
			} else {
				toast.error(err instanceof Error ? err.message : 'Failed to send message');
			}
			return false;
		}
	}

	function handleStop() {
		chatStore.stopStreaming();
	}

	async function handleRegenerate(messageId: string) {
		if (chatStore.partial && !(await resolvePartial())) return;
		cancelEdit();
		chatStore.regenerateFrom(messageId).catch((err) => {
			if (err instanceof RateLimitError) {
				errorStore.setRateLimit(err.retryAfterMs);
			} else {
				toast.error(err instanceof Error ? err.message : 'Failed to regenerate');
			}
		});
	}

	async function handleStreamingRetry() {
		if (chatStore.partial && !(await resolvePartial())) return;
		chatStore.retryLastMessage().catch((err) => {
			if (err instanceof RateLimitError) {
				errorStore.setRateLimit(err.retryAfterMs);
			} else {
				toast.error(err instanceof Error ? err.message : 'Retry failed');
			}
		});
	}

	async function copyPartial(text: string) {
		try {
			await navigator.clipboard.writeText(text);
			toast.success('Copied');
		} catch {
			toast.error('Select the text and copy it manually.');
		}
	}

	function setPrefill(content: string) {
		prefill = { threadId: data.threadId, content };
	}

	function cancelEdit() {
		editMessageId = '';
		prefill = null;
	}

	function handleEdit(messageId: string, content: string) {
		editMessageId = messageId;
		setPrefill(content);
	}

	function handleDragEnter(event: DragEvent) {
		event.preventDefault();
		if (!event.dataTransfer?.types.includes('Files')) return;
		dragCounter++;
		isDragging = true;
	}

	function handleDragOver(event: DragEvent) {
		event.preventDefault();
		if (event.dataTransfer) {
			event.dataTransfer.dropEffect = 'copy';
		}
	}

	function handleDragLeave(event: DragEvent) {
		event.preventDefault();
		dragCounter--;
		if (dragCounter <= 0) {
			dragCounter = 0;
			isDragging = false;
		}
	}

	function handleDrop(event: DragEvent) {
		event.preventDefault();
		dragCounter = 0;
		isDragging = false;

		const files = event.dataTransfer?.files;
		if (!files || files.length === 0) return;

		const errors = uploadStore.addFiles(files);
		for (const error of errors) {
			toast.error(error);
		}
	}

	let searchDebounceTimer = 0;

	function handleSearchQuery(q: string) {
		chatSearchStore.setQuery(q, chatStore.messages);
	}

	function handleSearchQueryDebounced(q: string) {
		cancelAnimationFrame(searchDebounceTimer);
		searchDebounceTimer = requestAnimationFrame(() => handleSearchQuery(q));
	}

	function handleSearchClose() {
		cancelAnimationFrame(searchDebounceTimer);
		chatSearchStore.close();
		if (searchTriggerElement instanceof HTMLElement) {
			searchTriggerElement.focus();
		}
		searchTriggerElement = null;
	}

	$effect(() => {
		const idx = chatSearchStore.currentIndex;
		// eslint-disable-next-line @typescript-eslint/no-unused-vars -- reactive trigger
		const _q = chatSearchStore.query;
		if (idx < 0 || !messageContainer) return;
		let cancelled = false;
		tick().then(() => {
			if (cancelled) return;
			const mark = messageContainer?.querySelector(`[data-match-global="${idx}"]`);
			mark?.scrollIntoView({
				block: 'center',
				behavior: reducedMotionStore.active ? 'instant' : 'smooth'
			});
		});
		return () => {
			cancelled = true;
		};
	});

	$effect(() => {
		// eslint-disable-next-line @typescript-eslint/no-unused-vars -- reactive trigger
		const _messageCount = chatStore.messages.length;
		untrack(() => {
			if (chatSearchStore.isOpen && chatSearchStore.query.length >= MIN_QUERY_LENGTH) {
				chatSearchStore.setQuery(chatSearchStore.query, chatStore.messages);
			}
		});
	});

	function messageTransition(node: Element, options?: { assistant: boolean }) {
		if (options?.assistant || skipAnimation || reducedMotionStore.active) return { duration: 0 };
		if (breakpointStore.isCompact) {
			return fade(node, { duration: 100 });
		}
		return fly(node, { y: 8, duration: 200 });
	}
	const liveMessage = $derived<Message | null>(
		chatStore.hasLiveStream
			? {
					id: chatStore.streamingId,
					threadId: data.threadId,
					role: 'assistant',
					content: '',
					createdAt: '',
					optimistic: true
				}
			: null
	);
	const rows = $derived(liveMessage ? [...chatStore.messages, liveMessage] : chatStore.messages);
	const liveProps = $derived({
		isStreaming: true,
		streamingModelId: chatStore.streamingModelId,
		responsePhase: chatStore.responsePhase,
		phaseStartedAt: chatStore.phaseStartedAt,
		canvasGenerating: canvasVisible && canvasMode !== 'minimized' && artifactStore.activeStreaming,
		oncancel: chatStore.stopStreaming,
		streamingContent: chatStore.streamingContent,
		streamingThinking: chatStore.streamingThinking,
		streamingToolCalls: chatStore.streamingToolCalls,
		memoryRecalledCount: chatStore.memoryRecalledCount,
		provenance: chatStore.provenance,
		citations: chatStore.citations,
		pendingApprovals: chatStore.pendingApprovals,
		onapprove: chatStore.approveToolCall,
		onreject: chatStore.rejectToolCall,
		oncancelall: chatStore.cancelAllApprovals
	});
</script>

<ConfirmDialog
	open={!!decision}
	title="Unsaved response"
	message={canKeep
		? 'Keep the partial response in this chat, or discard it to continue.'
		: 'Continuing will remove this response. Cancel to copy it first.'}
	confirmLabel="Discard"
	alternative={canKeep ? { label: 'Keep partial', action: keepAndStay } : undefined}
	oncancel={() => decision?.(false)}
	onconfirm={() => decision?.(true)}
/>

<!-- svelte-ignore a11y_no_static_element_interactions -->
<div class="chat-page-wrapper" class:split={useDockedLayout}>
	<div
		class="chat-column"
		class:chat-hidden={canvasMaximized || useModalCanvas}
		style={chatColumnStyle}
		ondragenter={handleDragEnter}
		ondragover={handleDragOver}
		ondragleave={handleDragLeave}
		ondrop={handleDrop}
	>
		{#if isDragging}
			<div class="drop-overlay" aria-hidden="true">
				<div class="drop-label">
					<svg
						width="24"
						height="24"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						aria-hidden="true"
					>
						<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
						<polyline points="17 8 12 3 7 8" />
						<line x1="12" y1="3" x2="12" y2="15" />
					</svg>
					<span>Drop files here</span>
				</div>
			</div>
		{/if}

		{#if chatStore.isLoadingMessages && chatStore.messages.length === 0}
			<div class="loading-state">
				<ChatMessageSkeleton />
			</div>
		{:else}
			<ChatSearchBar
				open={chatSearchStore.isOpen}
				query={chatSearchStore.query}
				currentIndex={chatSearchStore.currentIndex}
				totalMatches={chatSearchStore.totalMatches}
				onquery={handleSearchQueryDebounced}
				onclose={handleSearchClose}
				onnext={() => chatSearchStore.next()}
				onprev={() => chatSearchStore.prev()}
			/>
			<KnowledgeSourcesBar
				sources={corpusStore.knowledgeSources}
				loading={corpusStore.isLoadingKnowledgeSources}
			/>
			<div class="message-area">
				<div
					class="message-list"
					bind:this={messageContainer}
					onscroll={trackScroll}
					role="log"
					aria-live="off"
				>
					<div class="content-column" bind:this={contentColumn}>
						{#if chatStore.messages.length === 0 && !chatStore.isStreaming && !chatStore.partial}
							<div class="empty-state">Send a message to start the conversation</div>
						{/if}
						{#each rows as message, msgIdx (chatStore.renderKey(message))}
							{@const live = message === liveMessage}
							{@const prevMsg = msgIdx > 0 ? chatStore.messages[msgIdx - 1] : null}
							{@const showModelDivider =
								message.role === 'assistant' &&
								message.modelId &&
								prevMsg?.role === 'assistant' &&
								prevMsg.modelId &&
								message.modelId !== prevMsg.modelId}
							{@const siblings = message.siblingIds}
							{#if msgIdx === (chatStore.gapIndex ?? 0) && chatStore.activeThreadId && chatStore.hasMoreMessagesFor(chatStore.activeThreadId)}
								<div class="load-older-messages">
									<button
										type="button"
										class="load-older-btn"
										disabled={chatStore.activeThreadId !== data.threadId ||
											chatStore.isLoadingOlderMessages ||
											chatStore.isLoadingMessages ||
											chatStore.isSwitchingBranch}
										onclick={loadEarlier}
									>
										{#if chatStore.isLoadingOlderMessages}<Spinner
												size="sm"
											/>{:else if chatStore.gapIndex}Load intervening messages{:else}Load earlier
											messages{/if}
									</button>
								</div>
							{/if}
							{#if showModelDivider}
								<ModelSwitchDivider
									modelName={modelStore.displayNameFor(message.modelId) ?? 'Assistant'}
								/>
							{/if}
							<div
								class="message-row message-row--chat"
								data-unread={message.role === 'assistant' &&
								!message.optimistic &&
								message.id === chatStore.unreadAnswerId &&
								(message.content?.trim() ||
									artifactStore.getArtifactsForMessage(data.threadId, message.id).length)
									? message.id
									: undefined}
								data-search-hit={message.id === searchHit ? message.id : undefined}
								in:messageTransition={{ assistant: message.role === 'assistant' }}
							>
								<ChatMessage
									message={live ? undefined : message}
									{...live ? liveProps : {}}
									artifacts={live
										? []
										: artifactStore.getArtifactsForMessage(data.threadId, message.id)}
									onregenerate={handleRegenerate}
									onedit={handleEdit}
									onartifactclick={(artifactId) => {
										artifactStore.openMessageArtifact(data.threadId, message.id, artifactId);
									}}
									searchQuery={chatSearchStore.query}
									matchStartIndex={chatSearchStore.getMessageMatchStart(msgIdx)}
									activeMatchIndex={chatSearchStore.currentIndex}
									onregenerateprompt={!modelStore.canGenerate ||
									artifactStore.isDirty ||
									artifactStore.saving ||
									editMessageId ||
									chatStore.isStreaming ||
									chatStore.partial
										? undefined
										: (prompt) => handleSend(prompt)}
									onsuggestprompt={editMessageId || chatStore.isStreaming
										? undefined
										: (prompt) => composer?.appendImagePrompt(prompt)}
									siblingIndex={siblings?.indexOf(message.id) ?? -1}
									siblingCount={siblings?.includes(message.id) ? siblings.length : 0}
									onsiblingnavigate={(dir) => handleSiblingNavigate(message.id, dir)}
								/>
							</div>
						{/each}
						{#if chatStore.activeTaskId && chatStore.activeTaskState}
							<div class="message-row" in:messageTransition>
								<AgentTaskProgress
									taskId={chatStore.activeTaskId}
									taskState={chatStore.activeTaskState}
									steps={chatStore.taskSteps}
									oncancel={chatStore.cancelAgentTask}
								/>
							</div>
						{/if}
						{#if chatStore.partial}
							{@const draft = chatStore.partial}
							<section class="message-row partial" aria-label="Unsaved response">
								<div role="status" class="sync-status">
									{draft.saving ? 'Saving…' : 'Partial response · Unsaved'}
								</div>
								<div class="partial-text">{plainPartial(draft.text)}</div>
								<div class="sync-status">
									{#if canKeep}
										<button type="button" onclick={chatStore.keepPartial}>Keep partial</button>
									{/if}
									<button type="button" onclick={() => copyPartial(plainPartial(draft.text))}
										>Copy</button
									>
									<button type="button" disabled={draft.saving} onclick={chatStore.discardPartial}
										>Discard</button
									>
								</div>
								{#if draft.error}<span role="alert">{draft.error}</span>{/if}
							</section>
						{/if}
						{#if chatStore.streamingError && !chatStore.isSynchronizing && !chatStore.synchronizationFailed}
							<div class="streaming-error-container" in:messageTransition>
								<StreamingError
									error={chatStore.streamingError}
									onretry={chatStore.canRetryStream ? handleStreamingRetry : undefined}
								/>
							</div>
						{/if}
					</div>
				</div>
				<ScrollToBottom visible={!isAtBottom} {unreadCount} onclick={handleScrollToBottom} />
			</div>
		{/if}

		<AriaAnnouncer />

		<div class="chat-footer">
			<div class="footer-inner">
				{#if chatStore.modelWarning}<div class="sync-status" role="status">
						{chatStore.modelWarning}
					</div>{/if}
				{#if chatStore.isStopping}
					<div class="sync-status" role="status">Stopping generation and checking history…</div>
				{:else if chatStore.synchronizationFailed}
					<div class="sync-status" role="alert">
						{chatStore.stopUnconfirmed
							? 'Stop could not be verified. Check your connection before continuing.'
							: 'Could not synchronize conversation history.'}
						<button type="button" onclick={() => chatStore.retrySync()}
							>{chatStore.stopUnconfirmed ? 'Check stop and reload' : 'Reload history'}</button
						>
					</div>
				{/if}
				{#if !editMessageId && chatStore.followUpSuggestions.length > 0 && !chatStore.isStreaming}
					<SuggestionChips
						suggestions={chatStore.followUpSuggestions}
						onselect={(text) => handleSend(text)}
						ondismiss={() => chatStore.dismissSuggestions()}
					/>
				{/if}

				{#if userId}
					<ConversationApproval thread={data.threadId} user={userId} />
					{#key JSON.stringify([userId, data.threadId, editMessageId])}
						<SystemReadinessBanner />
						<ChatComposer
							bind:this={composer}
							sendBlocked={!modelStore.canGenerate || artifactStore.isDirty || artifactStore.saving}
							onsend={handleSend}
							onstop={handleStop}
							draftContext={editMessageId ? '' : data.threadId}
							onrecover={chatStore.recoverAttachments}
							unsentContent={!editMessageId && chatStore.activeThreadId === data.threadId
								? chatStore.unsentContent
								: null}
							oncanceledit={editMessageId ? cancelEdit : undefined}
							isStreaming={chatStore.isStreaming}
							disabled={chatStore.activeThreadId !== data.threadId ||
								chatStore.isSynchronizing ||
								chatStore.synchronizationFailed ||
								chatStore.isLoadingMessages ||
								chatStore.isSwitchingBranch}
							prefill={prefill?.threadId === data.threadId ? prefill.content : ''}
						/>
					{/key}
				{/if}
			</div>
		</div>
	</div>

	{#if useDockedLayout && canvasMode !== 'minimized'}
		<ArtifactDivider
			ratio={1 - artifactStore.canvasWidthRatio}
			onratiochange={(r) => handleCanvasRatioChange(1 - r)}
		/>
	{/if}

	{#if canvasVisible}
		<div
			class:canvas-modal={useModalCanvas}
			class:canvas-column={!useModalCanvas}
			style={canvasColumnStyle}
		>
			{#if useModalCanvas}
				<div class="canvas-modal-header">
					<button
						type="button"
						class="canvas-back-btn"
						onclick={handleCanvasBack}
						aria-label="Back to chat"
					>
						<svg
							width="20"
							height="20"
							viewBox="0 0 24 24"
							fill="none"
							stroke="currentColor"
							stroke-width="2"
							stroke-linecap="round"
							stroke-linejoin="round"
							aria-hidden="true"
						>
							<polyline points="15 18 9 12 15 6" />
						</svg>
						Back
					</button>
				</div>
			{/if}
			{#key data.threadId}<ArtifactCanvas
					streamActive={chatStore.isStreaming}
					threadId={data.threadId}
				/>{/key}
		</div>
	{/if}
</div>

<style>
	.chat-page-wrapper {
		display: flex;
		flex-direction: column;
		height: 100%;
		position: relative;
	}

	.chat-page-wrapper.split {
		flex-direction: row;
	}

	.chat-column {
		display: flex;
		flex-direction: column;
		height: 100%;
		position: relative;
		min-width: 0;
		flex: 1;
	}

	/* Preserve a usable composer when the artifact divider is dragged. */
	.chat-page-wrapper.split .chat-column {
		min-width: min(22rem, 50%);
	}

	.chat-column.chat-hidden {
		display: none;
	}

	.canvas-column {
		display: flex;
		flex-direction: column;
		height: 100%;
		min-width: 280px;
		position: relative;
	}

	.canvas-modal {
		display: flex;
		flex-direction: column;
		height: 100%;
		width: 100%;
	}

	.canvas-modal-header {
		display: flex;
		align-items: center;
		padding: var(--space-2) var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
		flex-shrink: 0;
	}

	.canvas-back-btn {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		border: none;
		background: none;
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
		cursor: pointer;
		padding: var(--space-1) var(--space-2);
		border-radius: var(--radius-md);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.canvas-back-btn:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.canvas-back-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.drop-overlay {
		position: absolute;
		inset: 0;
		z-index: var(--z-dropdown, 100);
		display: flex;
		align-items: center;
		justify-content: center;
		background: oklch(from var(--color-accent-base) l c h / 0.08);
		border: 2px dashed var(--color-accent-base);
		border-radius: var(--radius-lg);
		pointer-events: none;
	}

	.drop-label {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-2);
		color: var(--color-accent-emphasis);
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-medium);
	}

	.loading-state {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: center;
	}

	.message-area {
		display: flex;
		flex-direction: column;
		flex: 1;
		min-height: 0;
		position: relative;
		overflow: hidden;
	}

	.message-list {
		flex: 1;
		min-height: 0;
		min-width: 0;
		overflow-y: auto;
		overscroll-behavior-y: contain;
		scroll-padding-bottom: var(--space-6);
	}

	.content-column {
		width: 100%;
		max-width: var(--chat-content-width);
		min-width: 0;
		min-height: 100%;
		margin: 0 auto;
		padding: var(--space-5) var(--space-4) var(--space-6);
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.message-row {
		width: 100%;
		min-width: 0;
	}

	.message-row--chat {
		padding-bottom: var(--space-4);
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

	.load-older-messages {
		display: flex;
		justify-content: center;
		padding: var(--space-4) 0;
	}

	.load-older-btn {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-1_5) var(--space-4);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-full);
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.load-older-btn:hover:not(:disabled) {
		color: var(--color-text-primary);
		background: var(--color-state-hover-bg);
	}

	.load-older-btn:disabled {
		cursor: default;
		opacity: 0.6;
	}

	[data-search-hit] {
		border-radius: var(--radius-md);
		background: var(--color-accent-subtle-bg);
		outline: 2px solid var(--color-accent);
	}

	.partial-text {
		white-space: pre-wrap;
		overflow-wrap: anywhere;
		margin-block: var(--space-2);
	}
	.partial button {
		color: var(--color-text-primary);
		border: 1px solid var(--color-border);
		background: transparent;
		padding: var(--space-2) var(--space-3);
		border-radius: var(--radius-md);
		cursor: pointer;
	}
	.partial button:hover,
	.partial button:focus-visible {
		border-color: var(--color-accent);
	}
	.streaming-error-container {
		padding: 0 var(--space-4);
	}

	.sync-status {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: var(--space-2);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		padding-block: var(--space-2);
	}
	.chat-footer .sync-status button {
		color: var(--color-accent);
		text-decoration: underline;
		cursor: pointer;
	}
	.chat-footer {
		flex-shrink: 0;
		padding: 0 0 max(var(--space-2), env(safe-area-inset-bottom));
	}

	.footer-inner {
		width: 100%;
		max-width: var(--chat-content-width);
		min-width: 0;
		margin: 0 auto;
		padding: 0 var(--space-4);
	}

	@media (hover: none) {
		.message-row--chat {
			padding-bottom: 0;
		}
	}

	@media (max-width: 767px) {
		.content-column {
			padding: var(--space-3) var(--space-3) var(--space-5);
		}

		.footer-inner {
			padding: 0 var(--space-3);
		}
	}
</style>
