/*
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
 */

import { SvelteMap } from 'svelte/reactivity';
import { api } from '#lib/api/client.ts';
import { modelStore } from '#lib/model/store.svelte.ts';
import { streamCompletion, type StreamCallbacks } from './streaming.ts';
import type { ThreadSummary, ChatMessage, CompletionRequest, PageResponse } from './types.ts';

let threads: ThreadSummary[] = $state([]);
let activeThreadId: string | null = $state(null);
const messagesCache: SvelteMap<string, ChatMessage[]> = new SvelteMap();
let streamingContent: string = $state('');
let streamingThinking: string = $state('');
let isStreaming: boolean = $state(false);
let isLoadingThreads: boolean = $state(false);
let isLoadingMessages: boolean = $state(false);
let abortController: AbortController | null = null;

function activeMessages(): ChatMessage[] {
	if (!activeThreadId) return [];
	return messagesCache.get(activeThreadId) ?? [];
}

async function loadThreads(): Promise<void> {
	if (isLoadingThreads) return;
	isLoadingThreads = true;
	try {
		const response = await api.get<PageResponse<ThreadSummary>>(
			'/api/threads?page=0&size=50&sort=updatedAt,desc'
		);
		threads = response.content;
	} catch {
		// thread loading failure is non-fatal
	} finally {
		isLoadingThreads = false;
	}
}

async function loadMessages(threadId: string, force = false): Promise<void> {
	if (!force && messagesCache.has(threadId)) return;
	isLoadingMessages = true;
	try {
		const response = await api.get<PageResponse<ChatMessage>>(
			`/api/threads/${threadId}/messages?page=0&size=200&sort=createdAt,asc`
		);
		messagesCache.set(threadId, response.content);
	} catch {
		// do not cache failures — allow retry on next navigation
	} finally {
		isLoadingMessages = false;
	}
}

async function setActiveThread(threadId: string): Promise<void> {
	activeThreadId = threadId;
	await loadMessages(threadId);
}

async function createThread(): Promise<ThreadSummary> {
	const thread = await api.post<ThreadSummary>('/api/threads', {});
	threads = [thread, ...threads];
	return thread;
}

async function refreshThreadTitle(threadId: string): Promise<void> {
	try {
		const thread = await api.get<ThreadSummary>(`/api/threads/${threadId}`);
		threads = threads.map((t) => (t.id === threadId ? thread : t));
	} catch {
		// non-fatal
	}
}

function appendMessage(threadId: string, message: ChatMessage): void {
	const existing = messagesCache.get(threadId) ?? [];
	messagesCache.set(threadId, [...existing, message]);
}

async function sendMessage(content: string, threadId?: string): Promise<string> {
	if (isStreaming) throw new Error('A message is already being streamed');

	let targetThreadId = threadId ?? activeThreadId;

	if (!targetThreadId) {
		const thread = await createThread();
		targetThreadId = thread.id;
		activeThreadId = targetThreadId;
	}

	const userMessage: ChatMessage = {
		id: crypto.randomUUID(),
		threadId: targetThreadId,
		role: 'user',
		content,
		createdAt: new Date().toISOString()
	};
	appendMessage(targetThreadId, userMessage);

	const allMessages = messagesCache.get(targetThreadId) ?? [];
	const requestMessages = allMessages.map((m) => ({
		role: m.role,
		content: m.content
	}));

	const request: CompletionRequest = {
		model: modelStore.selectedModelId ?? undefined,
		messages: requestMessages,
		stream: true as const,
		chat_id: targetThreadId
	};

	streamingContent = '';
	streamingThinking = '';
	isStreaming = true;
	abortController = new AbortController();

	const capturedThreadId = targetThreadId;
	let finalized = false;

	function finalizeStream() {
		if (finalized) return;
		finalized = true;
		if (streamingContent) {
			const assistantMessage: ChatMessage = {
				id: crypto.randomUUID(),
				threadId: capturedThreadId,
				role: 'assistant',
				content: streamingContent,
				createdAt: new Date().toISOString(),
				thinkingContent: streamingThinking || undefined
			};
			appendMessage(capturedThreadId, assistantMessage);
		}
		streamingContent = '';
		streamingThinking = '';
		isStreaming = false;
		abortController = null;
		const thread = threads.find((t) => t.id === capturedThreadId);
		if (!thread?.title) {
			refreshThreadTitle(capturedThreadId);
		}
	}

	const callbacks: StreamCallbacks = {
		onContent(text: string) {
			streamingContent += text;
		},
		onThinking(text: string) {
			streamingThinking += text;
		},
		onToolCall() {
			// tool invocation display deferred to future iteration
		},
		onUsage() {
			// usage display deferred to future iteration
		},
		onFinish() {
			finalizeStream();
		},
		// eslint-disable-next-line @typescript-eslint/no-unused-vars
		onError(error: Error) {
			if (finalized) return;
			finalized = true;
			const wasAborted = abortController?.signal.aborted ?? false;
			if (wasAborted && streamingContent) {
				const partialMessage: ChatMessage = {
					id: crypto.randomUUID(),
					threadId: capturedThreadId,
					role: 'assistant',
					content: streamingContent,
					createdAt: new Date().toISOString(),
					thinkingContent: streamingThinking || undefined
				};
				appendMessage(capturedThreadId, partialMessage);
			}
			streamingContent = '';
			streamingThinking = '';
			isStreaming = false;
			abortController = null;
		}
	};

	streamCompletion(request, callbacks, abortController.signal).then(() => {
		finalizeStream();
	});

	return capturedThreadId;
}

function stopStreaming(): void {
	if (abortController) {
		abortController.abort();
	}
}

async function archiveThread(threadId: string): Promise<void> {
	await api.post(`/api/threads/${threadId}/archive`);
	threads = threads.filter((t) => t.id !== threadId);
	messagesCache.delete(threadId);
	if (activeThreadId === threadId) {
		activeThreadId = null;
	}
}

function clearOnLogout(): void {
	if (abortController) {
		abortController.abort();
		abortController = null;
	}
	threads = [];
	activeThreadId = null;
	messagesCache.clear();
	streamingContent = '';
	streamingThinking = '';
	isStreaming = false;
}

export const chatStore = {
	get threads() {
		return threads;
	},
	get activeThreadId() {
		return activeThreadId;
	},
	get messages() {
		return activeMessages();
	},
	get streamingContent() {
		return streamingContent;
	},
	get streamingThinking() {
		return streamingThinking;
	},
	get isStreaming() {
		return isStreaming;
	},
	get isLoadingThreads() {
		return isLoadingThreads;
	},
	get isLoadingMessages() {
		return isLoadingMessages;
	},
	loadThreads,
	loadMessages,
	setActiveThread,
	createThread,
	sendMessage,
	stopStreaming,
	archiveThread,
	clearOnLogout
};
