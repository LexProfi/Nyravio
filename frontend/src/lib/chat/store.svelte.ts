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
import { authService } from '#lib/auth/service.svelte.ts';
import { api, getApiBaseUrl, getAuthHeaders, getSessionSignal } from '#lib/api/client.ts';
import { HttpError, RateLimitError, NetworkError } from '#lib/api/types.ts';
import { modelStore } from '#lib/model/store.svelte.ts';
import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
import { uploadStore } from '#lib/upload/store.svelte.ts';
import { eventStore } from '#lib/events/store.svelte.ts';
import { errorStore } from '#lib/errors/store.svelte.ts';
import { projectStore } from '#lib/projects/store.svelte.ts';
import { streamCompletion, type StreamCallbacks } from './streaming.ts';
import { draftKey, removeDraft } from './draftStore.svelte.ts';
import { scrollPositionStore } from '#lib/stores/scrollPosition.svelte.ts';
import { hydrateToolResults } from './hydration.ts';
import { mergeToolCallDelta } from './tool-call-deltas.ts';
import { artifactStore } from '#lib/artifact/store.svelte.ts';
import { composerBridge } from '#lib/artifact/composer-bridge.svelte.ts';
import { submitApprovalDecision } from '#lib/personalToolServers/approvalApi.ts';
import { cancelAgentTask as cancelAgentTaskApi } from '#lib/agent/api.ts';
import type { ApprovalRequest, TrustLevel } from '#lib/personalToolServers/types.ts';
import type { StreamingErrorInfo } from '#lib/errors/types.ts';
import type {
	ResponsePhase,
	ThreadSummary,
	ChatMessage,
	CompletionRequest,
	PageResponse,
	ToolCallInfo,
	UsageInfo,
	TaskStepInfo
} from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

let threads: ThreadSummary[] = $state([]);
let navigationRevision = 0;
let creatingConversation = $state(false);
let deferredThread: ThreadSummary | null = null;
let streamRevision = 0;
const messageLoads = new SvelteMap<string, symbol>();
let activeThreadId: string | null = $state(null);
const messagesCache: SvelteMap<string, ChatMessage[]> = new SvelteMap();
let streamingContent: string = $state('');
let streamingThinking: string = $state('');
let isStreaming: boolean = $state(false);
let streamStoppedByUser: boolean = $state(false);
let isLoadingThreads: boolean = $state(false);
let isLoadingMessages: boolean = $state(false);
let streamingToolCalls: ToolCallInfo[] = $state([]);
let lastUsage: UsageInfo | null = $state(null);
let streamingError: StreamingErrorInfo | null = $state(null);
let archivedThreads: ThreadSummary[] = $state([]);
let isLoadingArchivedThreads: boolean = $state(false);
let hasMoreThreads: boolean = $state(false);
let threadsPage: number = 0;
let hasMoreArchivedThreads: boolean = $state(false);
let archivedThreadsPage: number = 0;
let isLoadingMoreThreads: boolean = $state(false);
let threadsGeneration = 0;
let archiveGeneration = 0;
const shareOperations = new SvelteMap<string, 'create' | 'revoke'>();
let shareRevision = 0;
// A list fetch may have started before the title event committed.
const titlesDuringLoad = new SvelteMap<string, string | null>();
let loadMoreAbortController: AbortController | null = null;
let isLoadingOlderMessages: boolean = $state(false);
let isLoadingMoreArchivedThreads: boolean = $state(false);
const hasMoreMessages: SvelteMap<string, boolean> = new SvelteMap();
const messagesPageMap: SvelteMap<string, number> = new SvelteMap();
let pendingApprovals: ApprovalRequest[] = $state([]);
let activeTaskId: string | null = $state(null);
let activeTaskState: string | null = $state(null);
let taskSteps: TaskStepInfo[] = $state([]);
let followUpSuggestions: string[] = $state([]);
let streamingModelId: string | null = $state(null);
let memoryRecalledCount: number = $state(0);
let abortController = $state.raw<AbortController | null>(null);
let activeManagedRequestId: string | null = null;
let responsePhase = $state<ResponsePhase>('idle');
let waitTimer: ReturnType<typeof setTimeout> | undefined;

function setPhase(next: ResponsePhase) {
	if (waitTimer !== undefined) {
		clearTimeout(waitTimer);
		waitTimer = undefined;
	}
	responsePhase = next;
	if (next === 'waiting') waitTimer = setTimeout(() => setPhase('slow'), 30_000);
}

function responseCallbacks(revision: number) {
	return {
		onContent(text: string) {
			if (text.trim()) setPhase('text');
			streamingContent += text;
		},
		onModelResolved: (id) => confirmModel(revision, id),
		onThinking(text: string) {
			if (text.trim()) setPhase('thinking');
			streamingThinking += text;
		},
		onToolCall(
			index: number,
			id: string | undefined,
			name: string | undefined,
			args: string | undefined
		) {
			setPhase('tools');
			lastAttemptHadToolActivity = true;
			streamingToolCalls = mergeToolCallDelta(streamingToolCalls, index, id, name, args);
		},
		onToolResult(toolCallId: string, content: string) {
			const tc = streamingToolCalls.find((t) => t.id === toolCallId);
			if (tc) {
				tc.result = content;
				tc.status = 'completed';
				tc.completedAt = Date.now();
				streamingToolCalls = [...streamingToolCalls];
			}
		},
		onMemoryEvent(event) {
			if (event.type === 'recalled') {
				memoryRecalledCount = event.count;
			}
		}
	} satisfies Partial<StreamCallbacks>;
}

let activeManagedThreadId: string | null = null;
let titleUpdateSubscribed = false;
let titleUpdateUnsubscribe: (() => void) | null = null;
let suggestionsUnsubscribe: (() => void) | null = null;
let taskEventUnsubscribes: (() => void)[] = [];
let taskEventsSubscribed = false;
let lastSentContent: string | null = null;
let lastSentThreadId: string | null = null;
let lastSentFileIds: string[] | undefined = undefined;
let lastSentExpectedHeadId: string | null = null;
let lastSentBranch: { action: 'edit'; targetId: string; expectedHeadId: string | null } | null =
	null;
let lastRegenerateMessageId: string | null = null;
let lastAttemptHadToolActivity = false;

function extractCorrelationId(error: Error): string | undefined {
	if (error instanceof HttpError) {
		return error.body?.correlationId;
	}
	return undefined;
}

function activeMessages(): ChatMessage[] {
	if (!activeThreadId) return [];
	return messagesCache.get(activeThreadId) ?? [];
}

const TERMINAL_TASK_STATES = new Set(['completed', 'failed', 'cancelled']);

function subscribeToTaskEvents(): void {
	if (taskEventsSubscribed) return;
	taskEventsSubscribed = true;

	taskEventUnsubscribes.push(
		eventStore.subscribe('agent.task.started', (event) => {
			const p = event.payload as { taskId: string; state: string; mode?: string };
			activeTaskId = p.taskId;
			activeTaskState = p.state.toLowerCase();
			taskSteps = [];
		})
	);

	taskEventUnsubscribes.push(
		eventStore.subscribe('agent.task.step', (event) => {
			const p = event.payload as {
				taskId: string;
				step: number;
				type: string;
				status: string;
				label?: string;
				durationMs?: number;
			};
			if (p.taskId !== activeTaskId) return;
			taskSteps = [
				...taskSteps,
				{
					taskId: p.taskId,
					step: p.step,
					type: p.type.toLowerCase(),
					status: p.status.toLowerCase(),
					label: p.label,
					durationMs: p.durationMs
				}
			];
		})
	);

	taskEventUnsubscribes.push(
		eventStore.subscribe('agent.task.state_changed', (event) => {
			const p = event.payload as { taskId: string; state: string; reason?: string };
			if (p.taskId !== activeTaskId) return;
			const normalizedState = p.state.toLowerCase();
			activeTaskState = normalizedState;
			if (TERMINAL_TASK_STATES.has(normalizedState)) {
				// Keep task visible briefly — UI will clear on next interaction
			}
		})
	);
}

function applyTitle(threadId: string, title: string | null) {
	if (isLoadingThreads) titlesDuringLoad.set(threadId, title);
	for (const list of [threads, archivedThreads, projectStore.projectThreads]) {
		const item = list.find((t) => t.id === threadId);
		if (item) item.title = title;
	}
}

async function loadThreads(refresh = false): Promise<void> {
	if (!titleUpdateSubscribed) {
		titleUpdateSubscribed = true;
		titleUpdateUnsubscribe = eventStore.subscribe('thread.title_updated', (event) => {
			const { threadId, title } = event.payload as { threadId: string; title: string };
			applyTitle(threadId, title);
		});
		suggestionsUnsubscribe = eventStore.subscribe('thread.suggestions_generated', (event) => {
			const { threadId, suggestions } = event.payload as {
				threadId: string;
				suggestions: string[];
			};
			if (threadId === activeThreadId) {
				followUpSuggestions = suggestions;
			}
		});
	}
	subscribeToTaskEvents();
	if (isLoadingThreads && !refresh) return;
	isLoadingThreads = true;
	loadMoreAbortController?.abort();
	loadMoreAbortController = null;
	isLoadingMoreThreads = false;
	const guard = authService.createSessionGuard();
	const gen = ++threadsGeneration;
	titlesDuringLoad.clear();
	const revision = shareRevision;
	try {
		const response = await api.get<PageResponse<ThreadSummary>>(
			'/api/threads?page=0&size=50&sort=updatedAt,desc'
		);
		if (!guard.isValid() || gen !== threadsGeneration) return;
		if (revision !== shareRevision) {
			const current = new Map(threads.map((t) => [t.id, t.shareId]));
			for (const item of response.content)
				if (current.has(item.id)) item.shareId = current.get(item.id);
		}
		for (const item of response.content) {
			const title = titlesDuringLoad.get(item.id);
			if (title !== undefined) item.title = title;
		}
		threads = response.content;
		threadsPage = 0;
		hasMoreThreads = response.number + 1 < response.totalPages;
	} catch {
		// thread loading failure is non-fatal
	} finally {
		if (guard.isValid() && gen === threadsGeneration) {
			isLoadingThreads = false;
			titlesDuringLoad.clear();
		}
	}
}

async function loadMoreThreads(): Promise<void> {
	if (isLoadingThreads || isLoadingMoreThreads || !hasMoreThreads) return;
	isLoadingMoreThreads = true;
	loadMoreAbortController?.abort();
	const controller = new AbortController();
	loadMoreAbortController = controller;
	const guard = authService.createSessionGuard();
	const gen = threadsGeneration;
	try {
		const nextPage = threadsPage + 1;
		const response = await api.get<PageResponse<ThreadSummary>>(
			`/api/threads?page=${nextPage}&size=50&sort=updatedAt,desc`
		);
		if (!guard.isValid() || controller.signal.aborted || gen !== threadsGeneration) return;
		const existingIds = new Set(threads.map((t) => t.id));
		const newThreads = response.content.filter((t) => !existingIds.has(t.id));
		threads = [...threads, ...newThreads];
		threadsPage = nextPage;
		hasMoreThreads = response.number + 1 < response.totalPages;
	} catch {
		// non-fatal
	} finally {
		if (loadMoreAbortController === controller) {
			loadMoreAbortController = null;
		}
		if (guard.isValid() && gen === threadsGeneration) isLoadingMoreThreads = false;
	}
}

// A distant search page can precede the contiguous recent pages. Never
// present the two as adjacent messages until the intervening pages load.
const historyGaps = new SvelteMap<string, { page: number; length: number; hasEarlier: boolean }>();

async function messagePage(threadId: string, page: number, around?: string) {
	const anchor = around ? '&around=' + encodeURIComponent(around) : '';
	const response = await api.get<PageResponse<ChatMessage>>(
		`/api/threads/${encodeURIComponent(threadId)}/messages?page=${page}&size=200&sort=createdAt,desc${anchor}`
	);
	const normalized = [...response.content]
		.reverse()
		.map((m) => ({ ...m, role: m.role.toLowerCase() as ChatMessage['role'] }));
	return { ...response, content: hydrateToolResults(normalized) };
}

async function loadMessages(
	threadId: string,
	force = false,
	preserveHistory = false
): Promise<boolean> {
	if (!force && messagesCache.has(threadId) && !messageLoads.has(threadId)) return true;
	const guard = authService.createSessionGuard();
	const load = Symbol();
	messageLoads.set(threadId, load);
	if (threadId === activeThreadId) isLoadingMessages = true;
	try {
		const response = await messagePage(threadId, 0);
		if (!guard.isValid() || messageLoads.get(threadId) !== load) return false;
		if (deferredThread?.id === threadId) deferredThread = null;
		const existing = messagesCache.get(threadId);
		// A completed turn replaces the optimistic tail. Keep earlier pages when
		// the new head page still overlaps the same active history.
		const overlap =
			preserveHistory && existing
				? existing.findIndex((m) => m.id === response.content[0]?.id)
				: -1;
		if (existing && overlap > 0) {
			messagesCache.set(threadId, [...existing.slice(0, overlap), ...response.content]);
		} else {
			historyGaps.delete(threadId);
			messagesCache.set(threadId, response.content);
			messagesPageMap.set(threadId, 0);
			hasMoreMessages.set(threadId, response.totalPages > 1);
		}
		return true;
	} catch (cause) {
		// The first turn may fail before admission (for example attachment
		// extraction). Retry can safely repeat the insert-only operation.
		if (
			guard.isValid() &&
			messageLoads.get(threadId) === load &&
			cause instanceof HttpError &&
			cause.status === 404
		) {
			if (deferredThread?.id === threadId) {
				messagesCache.set(threadId, []);
				return true;
			}
			forgetThread(threadId, true);
		}
		return false;
	} finally {
		if (messageLoads.get(threadId) === load) {
			messageLoads.delete(threadId);
			if (guard.isValid() && activeThreadId === threadId) isLoadingMessages = false;
		}
	}
}

let pageRequest = 0;

async function loadHistoryPage(threadId: string, around?: string): Promise<boolean> {
	if (threadId !== activeThreadId) return false;
	if (around && activeMessages().some((m) => m.id === around)) {
		pageRequest++;
		isLoadingOlderMessages = false;
		return true;
	}
	if (!around && (!hasMoreMessages.get(threadId) || isLoadingOlderMessages)) return false;
	const guard = authService.createSessionGuard();
	const request = ++pageRequest;
	const revision = navigationRevision;
	const existing = activeMessages();
	const page = messagesPageMap.get(threadId) ?? 0;
	isLoadingOlderMessages = true;
	try {
		const response = await messagePage(threadId, page + 1, around);
		if (
			!guard.isValid() ||
			revision !== navigationRevision ||
			request !== pageRequest ||
			existing !== activeMessages()
		)
			return false;
		if (around && !response.content.some((m) => m.id === around)) return false;
		const gap = historyGaps.get(threadId);
		const recent = existing.slice(gap?.length ?? 0);
		const ids = new Set(recent.map((m) => m.id));
		const added = response.content.filter((m) => !ids.has(m.id));
		const hasEarlier = response.number + 1 < response.totalPages;
		if (response.number > page + 1) {
			historyGaps.set(threadId, { page: response.number, length: added.length, hasEarlier });
			messagesCache.set(threadId, [...added, ...recent]);
		} else if (response.number <= page) {
			// A cached page belongs to an older branch. Reconcile from the server.
			await loadMessages(threadId, true);
			return activeThreadId === threadId && activeMessages().some((m) => m.id === around);
		} else {
			const prefix = gap ? existing.slice(0, gap.length) : [];
			const prefixIds = new Set(prefix.map((m) => m.id));
			messagesCache.set(threadId, [
				...prefix,
				...added.filter((m) => !prefixIds.has(m.id)),
				...recent
			]);
			const joined = gap && response.number + 1 === gap.page;
			if (joined) historyGaps.delete(threadId);
			messagesPageMap.set(threadId, joined ? gap.page : response.number);
			hasMoreMessages.set(threadId, joined ? gap.hasEarlier : hasEarlier);
		}
		return true;
	} catch {
		return false;
	} finally {
		if (guard.isValid() && request === pageRequest) isLoadingOlderMessages = false;
	}
}
async function loadOlderMessages(threadId: string): Promise<void> {
	await loadHistoryPage(threadId);
}

function confirmModel(revision: number, id: string) {
	if (revision !== streamRevision || !abortController || streamingModelId === id) return;
	streamingModelId = id;
	modelStore.setAutoResolvedModel(id);
}

function releaseStream() {
	isStreaming = false;
	streamingModelId = null;
	setPhase('idle');
	abortController = null;
	activeManagedRequestId = null;
	activeManagedThreadId = null;
}

async function reconcileStream(threadId: string, revision: number) {
	// Keep sends locked during history reconciliation without rendering a second live row.
	abortController = null;
	streamingModelId = null;
	setPhase('idle');
	const loaded = await loadMessages(threadId, true, true);
	if (loaded && revision === streamRevision && !threads.find((t) => t.id === threadId)?.title)
		void refreshThreadTitle(threadId);
	if (revision === streamRevision) releaseStream();
}

function changeConversation(threadId: string | null) {
	navigationRevision++;
	pageRequest++;
	isLoadingOlderMessages = false;
	creatingConversation = false;
	if (activeThreadId !== threadId) {
		if (deferredThread && deferredThread.id !== threadId) {
			const draftId = deferredThread.id;
			deferredThread = null;
			if (!messagesCache.get(draftId)?.length) threads = threads.filter((t) => t.id !== draftId);
		}
		if (abortController && activeThreadId) messagesCache.delete(activeThreadId);
		stopStreaming();
		streamRevision++;
		releaseStream();
		streamingError = null;
		streamStoppedByUser = false;
		lastRegenerateMessageId = null;
		lastSentThreadId = null;
		pendingApprovals = [];
		streamingModelId = null;
		lastUsage = null;
		memoryRecalledCount = 0;
		artifactStore.closeCanvas();
		composerBridge.consume();
		activeThreadId = threadId;
		isLoadingMessages = false;
	}
	followUpSuggestions = [];
}

function cancelConversationStart() {
	if (creatingConversation) {
		navigationRevision++;
		creatingConversation = false;
	}
	uploadStore.clearAll();
}

function beginNewConversation() {
	changeConversation(null);
	uploadStore.clearAll();
}

async function setActiveThread(threadId: string, refresh = false): Promise<boolean> {
	changeConversation(threadId);
	const revision = navigationRevision;
	const loaded = await loadMessages(threadId, refresh);
	if (loaded && revision === navigationRevision && deferredThread?.id !== threadId) {
		artifactStore.loadArtifacts(threadId);
	}
	return loaded;
}

function requireActiveProject(projectId?: string | null) {
	if (projectId && projectStore.projects.some((p) => p.id === projectId && p.archived)) {
		throw new Error('Cannot start a conversation in an archived project');
	}
}

async function createThread(projectId?: string): Promise<ThreadSummary> {
	const guard = authService.createSessionGuard();
	requireActiveProject(projectId);
	const body = projectId ? { projectId } : {};
	const thread = await api.post<ThreadSummary>('/api/threads', body);
	if (guard.isValid()) threads = [thread, ...threads.filter((t) => t.id !== thread.id)];
	return thread;
}

async function refreshThreadTitle(threadId: string): Promise<void> {
	const guard = authService.createSessionGuard();
	try {
		const thread = await api.get<ThreadSummary>(`/api/threads/${threadId}`);
		if (guard.isValid() && thread.title && !threads.find((t) => t.id === threadId)?.title)
			applyTitle(threadId, thread.title);
	} catch {
		// non-fatal
	}
}

function appendMessage(threadId: string, message: ChatMessage): void {
	const existing = messagesCache.get(threadId) ?? [];
	if (existing.some((m) => m.id === message.id)) return;
	messagesCache.set(threadId, [...existing, message]);
}

// The server validates the workspace without persisting an empty thread.
async function startConversation(
	content: string,
	fileIds?: string[],
	systemComponent?: string,
	webSearchEnabled?: boolean
): Promise<string | null> {
	if (creatingConversation || isStreaming) throw new Error('A conversation is already starting');
	const revision = navigationRevision;
	const ctx = projectStore.activeContext;
	const guard = authService.createSessionGuard();
	requireActiveProject(ctx.type === 'project' ? ctx.projectId : undefined);
	creatingConversation = true;
	try {
		const thread = await api.post<ThreadSummary>('/api/threads', {
			deferUntilFirstTurn: true,
			projectId: ctx.type === 'project' ? ctx.projectId : undefined
		});
		if (!guard.isValid() || revision !== navigationRevision || ctx !== projectStore.activeContext)
			return null;
		changeConversation(thread.id);
		deferredThread = thread;
		threads = [thread, ...threads.filter((t) => t.id !== thread.id)];
		return sendMessage(content, thread.id, fileIds, systemComponent, webSearchEnabled);
	} catch (error) {
		if (!guard.isValid() || revision !== navigationRevision || ctx !== projectStore.activeContext)
			return null;
		throw error;
	} finally {
		if (revision === navigationRevision) creatingConversation = false;
	}
}

async function sendMessage(
	content: string,
	targetThreadId: string,
	fileIds?: string[],
	systemComponent?: string,
	webSearchEnabled?: boolean,
	branch?: { action: 'edit'; targetId: string; expectedHeadId: string | null }
): Promise<string> {
	if (deferredThread?.id === targetThreadId) requireActiveProject(deferredThread.projectId);
	if (!targetThreadId || targetThreadId !== activeThreadId)
		throw new Error('Conversation is no longer active');
	if (isStreaming) throw new Error('A message is already being streamed');
	if (activeThreadId && branchChanges.has(activeThreadId)) throw new Error('Switching response');
	// Reconciliation can fail while offline. A local placeholder must never
	// be sent as the expected head of a persisted conversation.
	if (messagesCache.get(targetThreadId)?.at(-1)?.optimistic) {
		const revision = navigationRevision;
		if (!(await loadMessages(targetThreadId, true))) {
			throw new Error('Cannot continue until the conversation reloads');
		}
		if (revision !== navigationRevision || isStreaming || branchChanges.has(targetThreadId)) {
			throw new Error('Conversation changed while loading history');
		}
	}
	followUpSuggestions = [];

	const expectedHeadId = branch
		? branch.expectedHeadId
		: (messagesCache.get(targetThreadId)?.at(-1)?.id ?? null);
	const userMessage: ChatMessage = {
		id: crypto.randomUUID(),
		optimistic: true,
		threadId: targetThreadId,
		role: 'user',
		content,
		attachments: fileIds?.flatMap((fileId) => {
			const file = uploadStore.files.find((f) => f.serverId === fileId && f.state === 'ready');
			return file
				? [
						{
							fileId,
							originalFilename: file.name,
							fileSize: file.size,
							contentType: file.contentType
						}
					]
				: [];
		}),
		createdAt: new Date().toISOString()
	};
	appendMessage(targetThreadId, userMessage);

	// Persistent conversations are assembled on the server. Browser cache is display-only.
	const requestMessages = [{ role: 'user', content }];

	const auxiliaryFields: Record<string, string> = {
		managed_history: 'true',
		request_id: crypto.randomUUID()
	};
	if (deferredThread?.id === targetThreadId) {
		auxiliaryFields.create_thread = 'true';
		if (deferredThread.projectId) auxiliaryFields.new_project_id = deferredThread.projectId;
	}
	if (expectedHeadId) auxiliaryFields.expected_head_id = expectedHeadId;
	if (branch) {
		auxiliaryFields.branch_action = branch.action;
		auxiliaryFields.branch_target_id = branch.targetId;
	}
	if (systemComponent) {
		auxiliaryFields.prompt_system_component = systemComponent;
	}
	if (artifactStore.canvasMode !== 'hidden' && artifactStore.activeArtifactId) {
		auxiliaryFields.active_artifact_id = artifactStore.activeArtifactId;
	}
	if (webSearchEnabled) {
		auxiliaryFields.web_search_enabled = 'true';
	}

	const effectiveModel = modelStore.resolveEffectiveModelInfo();
	const modelItem: CompletionRequest['model_item'] = effectiveModel?.providerConnectionId
		? {
				connectionIndex: Number(effectiveModel.providerConnectionId),
				supportsStreaming: true
			}
		: undefined;

	const request: CompletionRequest = {
		model: effectiveModel?.id,
		messages: requestMessages,
		stream: true as const,
		model_item: modelItem,
		chat_id: targetThreadId,
		file_ids: fileIds && fileIds.length > 0 ? fileIds : undefined,
		auxiliary_fields: Object.keys(auxiliaryFields).length > 0 ? auxiliaryFields : undefined
	};

	streamingContent = '';
	streamingThinking = '';
	streamingToolCalls = [];
	streamingModelId = null;
	memoryRecalledCount = 0;
	lastUsage = null;
	streamingError = null;
	streamStoppedByUser = false;
	isStreaming = true;
	setPhase('waiting');
	const revision = ++streamRevision;
	abortController = new AbortController();
	lastSentContent = content;
	lastSentThreadId = targetThreadId;
	lastSentFileIds = fileIds;
	lastSentExpectedHeadId = expectedHeadId;
	activeManagedRequestId = auxiliaryFields.request_id;
	activeManagedThreadId = targetThreadId;
	lastSentBranch = branch ?? null;
	lastRegenerateMessageId = null;
	lastAttemptHadToolActivity = false;

	const capturedThreadId = targetThreadId;
	let finalized = false;
	let receivedArtifact = false;

	function finalizeStream() {
		if (finalized || revision !== streamRevision) return;
		finalized = true;
		// The server emitted [DONE] after the durable answer commit. Stop
		// must no longer cancel this request while UI reconciliation runs.
		abortController = null;
		const completedToolCalls = streamingToolCalls.map((tc) => ({
			...tc,
			status: tc.status === 'failed' ? tc.status : ('completed' as const),
			completedAt: tc.completedAt ?? Date.now()
		}));
		if (streamingContent || receivedArtifact) {
			const assistantMessage: ChatMessage = {
				id: crypto.randomUUID(),
				optimistic: true,
				threadId: capturedThreadId,
				role: 'assistant',
				modelId: streamingModelId ?? undefined,
				content: streamingContent,
				createdAt: new Date().toISOString(),
				thinkingContent: streamingThinking || undefined,
				toolCalls: completedToolCalls.length > 0 ? completedToolCalls : undefined,
				usage: lastUsage ?? undefined
			};
			appendMessage(capturedThreadId, assistantMessage);
		}
		streamingContent = '';
		streamingThinking = '';
		streamingToolCalls = [];
		pendingApprovals = [];
		if (!activeTaskState || TERMINAL_TASK_STATES.has(activeTaskState)) {
			activeTaskId = null;
			activeTaskState = null;
			taskSteps = [];
		}
		artifactStore.finalizeStreamingArtifacts(capturedThreadId);
		// Replace temporary IDs with server-authored message IDs before accepting
		// another send, edit or regeneration from this thread.
		void reconcileStream(capturedThreadId, revision);
	}

	const callbacks: StreamCallbacks = {
		...responseCallbacks(revision),
		onApprovalRequired(request) {
			setPhase('tools');
			lastAttemptHadToolActivity = true;
			const approval: ApprovalRequest = {
				approvalId: request.approvalId,
				toolName: request.toolName,
				toolDescription: request.toolDescription,
				arguments: request.arguments,
				serverName: request.serverName,
				isPersonal: request.isPersonal
			};
			pendingApprovals = [...pendingApprovals, approval];
			const tc = streamingToolCalls.find((t) => t.name === request.toolName);
			if (tc) {
				tc.status = 'awaiting_approval';
				streamingToolCalls = [...streamingToolCalls];
			}
		},
		onArtifact(event) {
			setPhase('artifact');
			receivedArtifact = true;
			artifactStore.handleArtifactEvent(capturedThreadId, event);
		},
		onTaskStarted(event) {
			setPhase('task');
			activeTaskId = event.taskId;
			activeTaskState = event.state;
			taskSteps = [];
		},
		onTaskStep(event) {
			taskSteps = [
				...taskSteps,
				{
					taskId: event.taskId,
					step: event.step,
					type: event.type,
					status: event.status,
					label: event.label,
					durationMs: event.durationMs
				}
			];
		},
		onTaskStateChange(event) {
			activeTaskState = event.state;
		},
		onUsage(usage: { promptTokens: number; completionTokens: number; reasoningTokens?: number }) {
			lastUsage = {
				promptTokens: usage.promptTokens,
				completionTokens: usage.completionTokens,
				reasoningTokens: usage.reasoningTokens,
				totalTokens: usage.promptTokens + usage.completionTokens
			};
		},
		onFinish() {
			// Finalize only after [DONE] confirms backend persistence.
		},
		onError(error: Error) {
			if (finalized || revision !== streamRevision) return;
			finalized = true;
			artifactStore.discardStreamingArtifacts(capturedThreadId);
			for (const tc of streamingToolCalls) {
				if (tc.status !== 'completed') {
					tc.status = 'failed';
					tc.completedAt = Date.now();
				}
			}
			const wasAborted = abortController?.signal.aborted ?? false;
			if (wasAborted) {
				// stopStreaming owns the cancellation acknowledgment and reload.
				streamingContent = '';
				streamingThinking = '';
				streamingToolCalls = [];
				return;
			}
			if (error instanceof RateLimitError) {
				errorStore.setRateLimit(error.retryAfterMs);
				streamingContent = '';
				streamingThinking = '';
				streamingToolCalls = [];
				void reconcileStream(capturedThreadId, revision);
				return;
			}
			const correlationId = extractCorrelationId(error);
			if (streamingContent) {
				const partialToolCalls =
					streamingToolCalls.length > 0 ? [...streamingToolCalls] : undefined;
				const partialMessage: ChatMessage = {
					id: crypto.randomUUID(),
					optimistic: true,
					threadId: capturedThreadId,
					role: 'assistant',
					modelId: streamingModelId ?? undefined,
					content: streamingContent,
					createdAt: new Date().toISOString(),
					thinkingContent: streamingThinking || undefined,
					toolCalls: partialToolCalls,
					usage: lastUsage ?? undefined
				};
				appendMessage(capturedThreadId, partialMessage);
				streamingError = {
					phase: 'mid-stream',
					message: error.message || 'Connection lost during response',
					correlationId
				};
			} else {
				streamingError = {
					phase: 'pre-stream',
					message: error.message || 'Failed to get a response',
					correlationId
				};
			}
			streamingContent = '';
			streamingThinking = '';
			streamingToolCalls = [];
			void reconcileStream(capturedThreadId, revision);
		}
	};

	const thisStream = abortController;
	streamCompletion(request, callbacks, thisStream.signal)
		.then(() => {
			if (thisStream.signal.aborted) return;
			finalizeStream();
		})
		.catch((err) => {
			callbacks.onError(err instanceof Error ? err : new Error(String(err)));
		});

	return capturedThreadId;
}

function stopStreaming(): void {
	if (abortController && !abortController.signal.aborted) {
		const revision = ++streamRevision;
		streamStoppedByUser = true;
		abortController.abort();
		const requestId = activeManagedRequestId;
		const threadId = activeManagedThreadId;
		if (threadId) {
			artifactStore.discardStreamingArtifacts(threadId);
		}
		streamingContent = '';
		streamingThinking = '';
		streamingToolCalls = [];
		// Release the UI immediately — the user should not wait for the
		// server acknowledgment before being able to interact again.
		releaseStream();
		const acknowledgement = requestId
			? api.post<void>(`/api/chat/turns/${encodeURIComponent(requestId)}/cancel`, {})
			: Promise.resolve();
		void acknowledgement
			.catch(() => {
				if (revision !== streamRevision) return;
				streamingError = {
					phase: 'mid-stream',
					message:
						'Cancellation could not be confirmed with the server. Reload the conversation before continuing.'
				};
			})
			.then(() => {
				if (threadId && revision === streamRevision) void loadMessages(threadId, true);
			});
	}
	followUpSuggestions = [];
}

async function renameThread(threadId: string, title: string): Promise<void> {
	const guard = authService.createSessionGuard();
	const previous = threads.find((t) => t.id === threadId)?.title;
	applyTitle(threadId, title);
	try {
		await api.patch<ThreadSummary>(`/api/threads/${threadId}`, { title });
	} catch {
		if (guard.isValid() && threads.find((t) => t.id === threadId)?.title === title)
			applyTitle(threadId, previous ?? null);
	}
}

async function togglePinThread(threadId: string): Promise<void> {
	const guard = authService.createSessionGuard();
	const thread = threads.find((t) => t.id === threadId);
	if (!thread) return;
	const pinned = !thread.pinned;
	threads = threads.map((t) => (t.id === threadId ? { ...t, pinned } : t));
	try {
		await api.patch<ThreadSummary>(`/api/threads/${threadId}`, { pinned });
	} catch {
		if (guard.isValid())
			threads = threads.map((t) => (t.id === threadId ? { ...t, pinned: !pinned } : t));
	}
}

function removeFromArchive(threadId: string) {
	archiveGeneration++;
	archivedThreads = archivedThreads.filter((t) => t.id !== threadId);
	// Removal shifts the next offset. Re-read the boundary page and deduplicate.
	if (hasMoreArchivedThreads) archivedThreadsPage = Math.max(-1, archivedThreadsPage - 1);
}

function forgetThread(threadId: string, deleted: boolean) {
	const reload = isLoadingThreads;
	// Pending pages and message fetches may still contain the removed row.
	threadsGeneration++;
	isLoadingThreads = false;
	isLoadingMoreThreads = false;
	loadMoreAbortController?.abort();
	if (hasMoreThreads && threads.some((t) => t.id === threadId))
		threadsPage = Math.max(-1, threadsPage - 1);
	threads = threads.filter((t) => t.id !== threadId);
	messageLoads.delete(threadId);
	messagesCache.delete(threadId);
	messagesPageMap.delete(threadId);
	historyGaps.delete(threadId);
	hasMoreMessages.delete(threadId);
	scrollPositionStore.clear(threadId);
	if (deleted) {
		// The delete transaction has already removed the turn. Abort the
		// transport locally without issuing a second cancellation for it.
		if (activeManagedThreadId === threadId) activeManagedRequestId = null;
		removeDraft(draftKey(threadId));
		removeFromArchive(threadId);
	}
	if (activeThreadId === threadId) beginNewConversation();
	if (reload) void loadThreads();
}

async function archiveThread(threadId: string): Promise<void> {
	const guard = authService.createSessionGuard();
	await api.post(`/api/threads/${threadId}/archive`);
	if (guard.isValid()) forgetThread(threadId, false);
}

async function deleteThread(threadId: string): Promise<void> {
	const guard = authService.createSessionGuard();
	await api.delete(`/api/threads/${threadId}`);
	if (guard.isValid()) forgetThread(threadId, true);
}

async function exportThread(threadId: string): Promise<void> {
	const url = `${getApiBaseUrl()}/api/threads/${encodeURIComponent(threadId)}/export`;
	const headers = getAuthHeaders();
	let response: Response;
	try {
		response = await fetch(url, {
			headers,
			signal: AbortSignal.any([getSessionSignal(), AbortSignal.timeout(30_000)])
		});
	} catch (err) {
		if (err instanceof DOMException && err.name === 'TimeoutError') {
			throw new NetworkError('Export timed out');
		}
		throw new NetworkError('Export failed');
	}
	if (!response.ok) {
		throw new HttpError(response.status, {
			status: response.status,
			message: response.statusText
		});
	}
	const blob = await response.blob();
	const disposition = response.headers.get('Content-Disposition');
	let filename = 'conversation.md';
	if (disposition) {
		const match = disposition.match(/filename\*?=(?:UTF-8'')?["']?([^"';\n]+)/i);
		if (match) filename = decodeURIComponent(match[1]);
	}
	const objectUrl = URL.createObjectURL(blob);
	const anchor = document.createElement('a');
	anchor.href = objectUrl;
	anchor.download = filename;
	document.body.appendChild(anchor);
	anchor.click();
	document.body.removeChild(anchor);
	URL.revokeObjectURL(objectUrl);
}

async function updateSharing(threadId: string, operation: 'create' | 'revoke') {
	const thread = threads.find((t) => t.id === threadId);
	if (!thread || shareOperations.has(threadId)) throw new Error('Cannot update sharing');
	if (operation === 'create' && thread.shareId) return thread.shareId;
	if (operation === 'revoke' && !thread.shareId) return null;

	const guard = authService.createSessionGuard();
	const url = `/api/threads/${threadId}/share`;
	shareOperations.set(threadId, operation);
	try {
		let shareId: string | null = null;
		if (operation === 'create') {
			const result = await api.post<{ shareId: string }>(url);
			if (!result.shareId) throw new Error('Missing share link');
			shareId = result.shareId;
		} else await api.delete(url);
		if (!guard.isValid()) throw new Error('Session changed');
		shareRevision++;
		threads = threads.map((t) => (t.id === threadId ? { ...t, shareId } : t));
		return shareId;
	} finally {
		if (guard.isValid()) shareOperations.delete(threadId);
	}
}

async function loadArchivedThreads(): Promise<void> {
	if (isLoadingArchivedThreads) return;
	const gen = archiveGeneration;
	const guard = authService.createSessionGuard();
	isLoadingArchivedThreads = true;
	try {
		const page = await api.get<PageResponse<ThreadSummary>>(
			'/api/threads?archived=true&page=0&size=100&sort=updatedAt,desc'
		);
		if (!guard.isValid() || gen !== archiveGeneration) return;
		archivedThreads = page.content;
		archivedThreadsPage = 0;
		hasMoreArchivedThreads = page.number + 1 < page.totalPages;
	} catch {
		if (guard.isValid() && gen === archiveGeneration) archivedThreads = [];
	} finally {
		if (guard.isValid()) isLoadingArchivedThreads = false;
	}
}

async function loadMoreArchivedThreads(): Promise<void> {
	if (isLoadingMoreArchivedThreads || !hasMoreArchivedThreads) return;
	const gen = archiveGeneration;
	const guard = authService.createSessionGuard();
	isLoadingMoreArchivedThreads = true;
	try {
		const nextPage = archivedThreadsPage + 1;
		const page = await api.get<PageResponse<ThreadSummary>>(
			`/api/threads?archived=true&page=${nextPage}&size=100&sort=updatedAt,desc`
		);
		if (!guard.isValid() || gen !== archiveGeneration) return;
		const existingIds = new Set(archivedThreads.map((t) => t.id));
		const newThreads = page.content.filter((t) => !existingIds.has(t.id));
		archivedThreads = [...archivedThreads, ...newThreads];
		archivedThreadsPage = nextPage;
		hasMoreArchivedThreads = page.number + 1 < page.totalPages;
	} catch {
		// non-fatal
	} finally {
		if (guard.isValid()) isLoadingMoreArchivedThreads = false;
	}
}

async function unarchiveThread(threadId: string): Promise<void> {
	const guard = authService.createSessionGuard();
	await api.post('/api/threads/batch/unarchive', { threadIds: [threadId] });
	if (!guard.isValid()) return;
	removeFromArchive(threadId);
	const lastPage = threadsPage;
	const revision = threadsGeneration + 1;
	await loadThreads(true);
	while (
		guard.isValid() &&
		revision === threadsGeneration &&
		hasMoreThreads &&
		threadsPage < lastPage
	) {
		const previous = threadsPage;
		await loadMoreThreads();
		if (threadsPage === previous) break;
	}
}

async function updateThreadSystemPrompt(
	threadId: string,
	systemPromptOverride: string | null
): Promise<void> {
	const guard = authService.createSessionGuard();
	const previousOverride = threads.find((t) => t.id === threadId)?.systemPromptOverride;
	threads = threads.map((t) => (t.id === threadId ? { ...t, systemPromptOverride } : t));
	try {
		await api.patch<ThreadSummary>(`/api/threads/${threadId}`, { systemPromptOverride });
	} catch (err) {
		if (guard.isValid()) {
			threads = threads.map((t) =>
				t.id === threadId ? { ...t, systemPromptOverride: previousOverride } : t
			);
		}
		throw new Error('Failed to update system instructions', { cause: err });
	}
}

function pinnedThreads(): ThreadSummary[] {
	return threads.filter((t) => t.pinned);
}

function recentThreads(): ThreadSummary[] {
	return threads.filter((t) => !t.pinned);
}

const branchChanges = new SvelteMap<string, symbol>();

async function switchToBranch(threadId: string, targetMessageId: string): Promise<void> {
	if (threadId !== activeThreadId || isStreaming || branchChanges.has(threadId)) return;
	const token = Symbol();
	branchChanges.set(threadId, token);
	try {
		await api.post(
			`/api/threads/${encodeURIComponent(threadId)}/messages/${encodeURIComponent(targetMessageId)}/activate`
		);
		if (branchChanges.get(threadId) !== token) return;
		if (threadId !== activeThreadId) {
			messagesCache.delete(threadId);
		} else if (!(await loadMessages(threadId, true)) && threadId === activeThreadId) {
			messagesCache.delete(threadId);
			throw new Error('Failed to reload active branch');
		}
	} finally {
		if (branchChanges.get(threadId) === token) branchChanges.delete(threadId);
	}
}

async function regenerateFrom(messageId: string): Promise<void> {
	if (isStreaming) throw new Error('A message is already being streamed');
	if (activeThreadId && branchChanges.has(activeThreadId)) throw new Error('Switching response');
	const threadId = activeThreadId;
	if (!threadId) throw new Error('No active thread');
	followUpSuggestions = [];

	const messages = messagesCache.get(threadId) ?? [];
	const targetIdx = messages.findIndex((m) => m.id === messageId);
	if (targetIdx < 0) throw new Error('Message not found');

	const target = messages[targetIdx];
	if (target.role !== 'assistant' && target.role !== 'user') {
		throw new Error('Can only regenerate from user or assistant messages');
	}
	const expectedHeadId = messages.at(-1)?.id ?? null;
	const truncated = messages.slice(0, target.role === 'user' ? targetIdx + 1 : targetIdx);
	messagesCache.set(threadId, truncated);

	// The server identifies the immutable branch by message ID, never client text.
	const requestMessages = [{ role: 'user', content: '[Regenerate]' }];

	const regenModel = modelStore.resolveEffectiveModelInfo();
	const regenModelItem: CompletionRequest['model_item'] = regenModel?.providerConnectionId
		? {
				connectionIndex: Number(regenModel.providerConnectionId),
				supportsStreaming: true
			}
		: undefined;

	const request: CompletionRequest = {
		model: regenModel?.id,
		messages: requestMessages,
		stream: true as const,
		model_item: regenModelItem,
		chat_id: threadId,
		auxiliary_fields: {
			managed_history: 'true',
			request_id: crypto.randomUUID(),
			branch_action: 'regenerate',
			branch_target_id: messageId,
			...(expectedHeadId ? { expected_head_id: expectedHeadId } : {})
		}
	};

	streamingContent = '';
	streamingThinking = '';
	streamingToolCalls = [];
	streamingModelId = null;
	memoryRecalledCount = 0;
	lastUsage = null;
	streamingError = null;
	streamStoppedByUser = false;
	isStreaming = true;
	setPhase('waiting');
	const revision = ++streamRevision;
	abortController = new AbortController();
	lastRegenerateMessageId = messageId;
	activeManagedRequestId = request.auxiliary_fields?.request_id ?? null;
	activeManagedThreadId = threadId;
	lastAttemptHadToolActivity = false;

	let finalized = false;
	let receivedArtifact = false;
	const capturedThreadId = threadId;

	function finalizeRegeneration() {
		if (finalized || revision !== streamRevision) return;
		finalized = true;
		abortController = null;
		const completedToolCalls = streamingToolCalls.map((tc) => ({
			...tc,
			status: tc.status === 'failed' ? tc.status : ('completed' as const),
			completedAt: tc.completedAt ?? Date.now()
		}));
		if (streamingContent || receivedArtifact) {
			const assistantMessage: ChatMessage = {
				id: crypto.randomUUID(),
				optimistic: true,
				threadId: capturedThreadId,
				role: 'assistant',
				modelId: streamingModelId ?? undefined,
				content: streamingContent,
				createdAt: new Date().toISOString(),
				thinkingContent: streamingThinking || undefined,
				toolCalls: completedToolCalls.length > 0 ? completedToolCalls : undefined,
				usage: lastUsage ?? undefined
			};
			appendMessage(capturedThreadId, assistantMessage);
		}
		streamingContent = '';
		streamingThinking = '';
		streamingToolCalls = [];
		pendingApprovals = [];
		if (!activeTaskState || TERMINAL_TASK_STATES.has(activeTaskState)) {
			activeTaskId = null;
			activeTaskState = null;
			taskSteps = [];
		}
		artifactStore.finalizeStreamingArtifacts(capturedThreadId);
		void reconcileStream(capturedThreadId, revision);
	}

	const callbacks: StreamCallbacks = {
		...responseCallbacks(revision),
		onApprovalRequired(request) {
			setPhase('tools');
			lastAttemptHadToolActivity = true;
			const approval: ApprovalRequest = {
				approvalId: request.approvalId,
				toolName: request.toolName,
				toolDescription: request.toolDescription,
				arguments: request.arguments,
				serverName: request.serverName,
				isPersonal: request.isPersonal
			};
			pendingApprovals = [...pendingApprovals, approval];
			const tc = streamingToolCalls.find((t) => t.name === request.toolName);
			if (tc) {
				tc.status = 'awaiting_approval';
				streamingToolCalls = [...streamingToolCalls];
			}
		},
		onArtifact(event) {
			setPhase('artifact');
			receivedArtifact = true;
			artifactStore.handleArtifactEvent(capturedThreadId, event);
		},
		onTaskStarted(event) {
			setPhase('task');
			activeTaskId = event.taskId;
			activeTaskState = event.state;
			taskSteps = [];
		},
		onTaskStep(event) {
			taskSteps = [
				...taskSteps,
				{
					taskId: event.taskId,
					step: event.step,
					type: event.type,
					status: event.status,
					label: event.label,
					durationMs: event.durationMs
				}
			];
		},
		onTaskStateChange(event) {
			activeTaskState = event.state;
		},
		onUsage(usage: { promptTokens: number; completionTokens: number; reasoningTokens?: number }) {
			lastUsage = {
				promptTokens: usage.promptTokens,
				completionTokens: usage.completionTokens,
				reasoningTokens: usage.reasoningTokens,
				totalTokens: usage.promptTokens + usage.completionTokens
			};
		},
		onFinish() {
			// Provider finish is not the durability boundary.
		},
		onError(error: Error) {
			if (finalized || revision !== streamRevision) return;
			finalized = true;
			artifactStore.discardStreamingArtifacts(capturedThreadId);
			for (const tc of streamingToolCalls) {
				if (tc.status !== 'completed') {
					tc.status = 'failed';
					tc.completedAt = Date.now();
				}
			}
			const wasAborted = abortController?.signal.aborted ?? false;
			if (wasAborted) {
				streamingContent = '';
				streamingThinking = '';
				streamingToolCalls = [];
				return;
			}
			if (error instanceof RateLimitError) {
				errorStore.setRateLimit(error.retryAfterMs);
				streamingContent = '';
				streamingThinking = '';
				streamingToolCalls = [];
				void reconcileStream(capturedThreadId, revision);
				return;
			}
			const correlationId = extractCorrelationId(error);
			if (streamingContent) {
				const partialToolCalls =
					streamingToolCalls.length > 0 ? [...streamingToolCalls] : undefined;
				const partialMessage: ChatMessage = {
					id: crypto.randomUUID(),
					optimistic: true,
					threadId: capturedThreadId,
					role: 'assistant',
					modelId: streamingModelId ?? undefined,
					content: streamingContent,
					createdAt: new Date().toISOString(),
					thinkingContent: streamingThinking || undefined,
					toolCalls: partialToolCalls,
					usage: lastUsage ?? undefined
				};
				appendMessage(capturedThreadId, partialMessage);
				streamingError = {
					phase: 'mid-stream',
					message: error.message || 'Connection lost during response',
					correlationId
				};
			} else {
				streamingError = {
					phase: 'pre-stream',
					message: error.message || 'Failed to get a response',
					correlationId
				};
			}
			streamingContent = '';
			streamingThinking = '';
			streamingToolCalls = [];
			void reconcileStream(capturedThreadId, revision);
		}
	};

	const thisStream = abortController;
	streamCompletion(request, callbacks, thisStream.signal)
		.then(() => {
			if (thisStream.signal.aborted) return;
			finalizeRegeneration();
		})
		.catch((err) => {
			callbacks.onError(err instanceof Error ? err : new Error(String(err)));
		});
}

async function editAndResend(messageId: string, newContent: string): Promise<string> {
	if (isStreaming) throw new Error('A message is already being streamed');
	if (activeThreadId && branchChanges.has(activeThreadId)) throw new Error('Switching response');
	const threadId = activeThreadId;
	if (!threadId) throw new Error('No active thread');

	const messages = messagesCache.get(threadId) ?? [];
	const targetIdx = messages.findIndex((m) => m.id === messageId);
	if (targetIdx < 0) throw new Error('Message not found');

	const expectedHeadId = messages.at(-1)?.id ?? null;
	const truncated = messages.slice(0, targetIdx);
	messagesCache.set(threadId, truncated);
	try {
		return await sendMessage(newContent, threadId, undefined, undefined, undefined, {
			action: 'edit',
			targetId: messageId,
			expectedHeadId
		});
	} catch (error) {
		messagesCache.set(threadId, messages);
		throw error;
	}
}

function clearStreamingError(): void {
	streamingError = null;
}

async function retryLastMessage(): Promise<string | void> {
	const revision = navigationRevision;
	// Stream cancellation cannot undo an external MCP action that already ran.
	// Block one-click replay after observed tool activity; the user must first
	// inspect the external state and intentionally issue a new instruction.
	if (lastAttemptHadToolActivity) {
		throw new Error(
			'The interrupted request may have executed tools. Verify external changes before sending a new instruction.'
		);
	}
	// Keep the failure visible until reconciliation admits a retry.
	if (lastRegenerateMessageId) {
		const threadId = activeThreadId;
		if (!threadId) return;
		if (!(await loadMessages(threadId, true))) throw new Error('Failed to reload conversation');
		if (revision !== navigationRevision) return;
		const current = messagesCache.get(threadId) ?? [];
		const target = current.find((m) => m.id === lastRegenerateMessageId);
		if (target) return regenerateFrom(target.id);
		const lastUser = [...current].reverse().find((m) => m.role === 'user');
		if (!lastUser) throw new Error('No persisted user turn to regenerate');
		return regenerateFrom(lastUser.id);
	}
	if (lastSentContent === null || !lastSentThreadId) return;
	if (!(await loadMessages(lastSentThreadId, true))) {
		throw new Error('Cannot safely retry until the server conversation reloads');
	}
	if (revision !== navigationRevision) return;
	const threadMessages = messagesCache.get(lastSentThreadId) ?? [];
	if (lastSentBranch) {
		const target = threadMessages.find((m) => m.id === lastSentBranch!.targetId);
		if (!target || target.role !== 'user') {
			throw new Error('The edited message is no longer on the active branch');
		}
		const currentHead = threadMessages.at(-1)?.id ?? null;
		if (currentHead !== lastSentBranch.expectedHeadId) {
			throw new Error('Conversation changed after the failed edit; reload before retry');
		}
		if (activeThreadId !== lastSentThreadId) return;
		return editAndResend(target.id, lastSentContent);
	}
	const expectedIndex = lastSentExpectedHeadId
		? threadMessages.findIndex((m) => m.id === lastSentExpectedHeadId)
		: -1;
	if (lastSentExpectedHeadId && expectedIndex < 0) {
		throw new Error('Conversation head is outside the loaded history; reload before retry');
	}
	const subsequent = threadMessages.slice(expectedIndex + 1);
	const savedUserIndex = subsequent.findIndex(
		(m) =>
			m.role === 'user' &&
			(lastSentContent
				? m.content === lastSentContent
				: !!lastSentFileIds?.length &&
					m.attachments?.length === lastSentFileIds.length &&
					m.attachments.every((file, i) => file.fileId === lastSentFileIds?.[i]))
	);
	if (savedUserIndex >= 0) {
		if (activeThreadId !== lastSentThreadId) return;
		const generatedReply = subsequent.slice(savedUserIndex + 1).find((m) => m.role === 'assistant');
		return regenerateFrom(generatedReply?.id ?? subsequent[savedUserIndex].id);
	}
	if (subsequent.length > 0) {
		throw new Error('Conversation changed during the failed request; reload before retry');
	}
	return sendMessage(lastSentContent, lastSentThreadId, lastSentFileIds);
}

function clearOnLogout(): void {
	threadsGeneration++;
	archiveGeneration++;
	isLoadingThreads =
		isLoadingMoreThreads =
		isLoadingArchivedThreads =
		isLoadingMoreArchivedThreads =
			false;
	deferredThread = null;
	navigationRevision++;
	streamRevision++;
	creatingConversation = false;
	isLoadingMessages = false;
	messageLoads.clear();
	branchChanges.clear();
	if (abortController) {
		abortController.abort();
		abortController = null;
	}
	if (titleUpdateUnsubscribe) {
		titleUpdateUnsubscribe();
		titleUpdateUnsubscribe = null;
	}
	if (suggestionsUnsubscribe) {
		suggestionsUnsubscribe();
		suggestionsUnsubscribe = null;
	}
	titleUpdateSubscribed = false;
	titlesDuringLoad.clear();
	for (const unsub of taskEventUnsubscribes) {
		unsub();
	}
	taskEventUnsubscribes = [];
	taskEventsSubscribed = false;
	activeTaskId = null;
	activeTaskState = null;
	taskSteps = [];
	activeManagedRequestId = null;
	activeManagedThreadId = null;
	shareOperations.clear();
	threads = [];
	archivedThreads = [];
	activeThreadId = null;
	streamingError = null;
	lastSentContent = null;
	lastSentThreadId = null;
	lastSentFileIds = undefined;
	lastSentExpectedHeadId = null;
	lastSentBranch = null;
	lastRegenerateMessageId = null;
	lastAttemptHadToolActivity = false;
	followUpSuggestions = [];
	pendingApprovals = [];
	messagesCache.clear();
	hasMoreMessages.clear();
	pageRequest++;
	isLoadingOlderMessages = false;
	messagesPageMap.clear();
	historyGaps.clear();
	hasMoreThreads = false;
	threadsPage = 0;
	hasMoreArchivedThreads = false;
	archivedThreadsPage = 0;
	streamingContent = '';
	streamingThinking = '';
	streamingToolCalls = [];
	lastUsage = null;
	isStreaming = false;
	streamingModelId = null;
	setPhase('idle');
	uploadStore.clearAll();
	preferencesStore.clearOnLogout();
	artifactStore.clearOnLogout();
	composerBridge.clearOnLogout();
}

async function approveToolCall(approvalId: string, trustLevelGrant?: TrustLevel): Promise<void> {
	const approval = pendingApprovals.find((a) => a.approvalId === approvalId);
	try {
		await submitApprovalDecision(approvalId, 'APPROVED', trustLevelGrant);
	} catch {
		pendingApprovals = pendingApprovals.filter((a) => a.approvalId !== approvalId);
		return;
	}
	pendingApprovals = pendingApprovals.filter((a) => a.approvalId !== approvalId);
	const toolName = approval?.toolName;
	if (toolName) {
		const tc = streamingToolCalls.find((t) => t.name === toolName);
		if (tc) {
			tc.status = 'running';
			streamingToolCalls = [...streamingToolCalls];
		}
	}
}

async function rejectToolCall(approvalId: string): Promise<void> {
	const approval = pendingApprovals.find((a) => a.approvalId === approvalId);
	try {
		await submitApprovalDecision(approvalId, 'REJECTED');
	} catch {
		// Best effort — still clean up the approval UI
	}
	pendingApprovals = pendingApprovals.filter((a) => a.approvalId !== approvalId);
	if (approval) {
		const tc = streamingToolCalls.find((t) => t.name === approval.toolName);
		if (tc) {
			tc.status = 'failed';
			tc.completedAt = Date.now();
			tc.error = 'Rejected by user';
			streamingToolCalls = [...streamingToolCalls];
		}
	}
}

async function cancelAllApprovals(): Promise<void> {
	const current = [...pendingApprovals];
	pendingApprovals = [];
	for (const approval of current) {
		try {
			await submitApprovalDecision(approval.approvalId, 'CANCELLED');
		} catch {
			// best-effort cancellation
		}
		const tc = streamingToolCalls.find((t) => t.name === approval.toolName);
		if (tc) {
			tc.status = 'failed';
			tc.completedAt = Date.now();
			tc.error = 'Cancelled by user';
		}
	}
	streamingToolCalls = [...streamingToolCalls];
}

async function cancelAgentTask(): Promise<void> {
	const taskId = activeTaskId;
	if (!taskId) return;
	try {
		await cancelAgentTaskApi(taskId);
		activeTaskState = 'cancelled';
	} catch {
		// best-effort — task may have already completed
	}
}

registerSessionStore(clearOnLogout);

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
	get streamingToolCalls(): ToolCallInfo[] {
		return streamingToolCalls;
	},
	get hasLiveStream() {
		return isStreaming && abortController !== null;
	},
	get streamingModelId(): string | null {
		return streamingModelId;
	},
	get memoryRecalledCount(): number {
		return memoryRecalledCount;
	},
	get lastUsage(): UsageInfo | null {
		return lastUsage;
	},
	// Only recover input if reconciliation found no committed user turn.
	get unsentContent() {
		if (
			isStreaming ||
			streamingError?.phase !== 'pre-stream' ||
			lastSentThreadId !== activeThreadId ||
			lastRegenerateMessageId ||
			lastSentBranch ||
			lastAttemptHadToolActivity
		)
			return null;
		return (activeMessages().at(-1)?.id ?? null) === lastSentExpectedHeadId
			? lastSentContent
			: null;
	},
	get streamingError(): StreamingErrorInfo | null {
		return streamingError;
	},
	get isStreaming() {
		return isStreaming;
	},
	get isLoadingThreads() {
		return isLoadingThreads;
	},
	get isSwitchingBranch() {
		return activeThreadId !== null && branchChanges.has(activeThreadId);
	},
	get isLoadingMessages() {
		return isLoadingMessages;
	},
	get isLoadingOlderMessages() {
		return isLoadingOlderMessages;
	},
	get archivedThreads() {
		return archivedThreads;
	},
	get isLoadingArchivedThreads() {
		return isLoadingArchivedThreads;
	},
	get hasMoreThreads() {
		return hasMoreThreads;
	},
	get hasMoreArchivedThreads() {
		return hasMoreArchivedThreads;
	},
	get isLoadingMoreThreads() {
		return isLoadingMoreThreads;
	},
	get isLoadingMoreArchivedThreads() {
		return isLoadingMoreArchivedThreads;
	},
	hasMoreMessagesFor(threadId: string): boolean {
		return hasMoreMessages.get(threadId) ?? false;
	},
	get pinnedThreads() {
		return pinnedThreads();
	},
	get recentThreads() {
		return recentThreads();
	},
	get pendingApprovals(): ApprovalRequest[] {
		return pendingApprovals;
	},
	get activeTaskId(): string | null {
		return activeTaskId;
	},
	get activeTaskState(): string | null {
		return activeTaskState;
	},
	get taskSteps(): TaskStepInfo[] {
		return taskSteps;
	},
	get followUpSuggestions(): string[] {
		return followUpSuggestions;
	},
	get responsePhase() {
		return responsePhase;
	},
	get streamStoppedByUser(): boolean {
		return streamStoppedByUser;
	},
	loadThreads,
	loadMoreThreads,
	loadMessages,
	loadOlderMessages,
	setActiveThread,
	createThread,
	cancelConversationStart,
	beginNewConversation,
	get isCreatingConversation() {
		return creatingConversation;
	},
	startConversation,
	sendMessage,
	regenerateFrom,
	editAndResend,
	loadHistoryPage,
	get gapIndex() {
		return activeThreadId ? historyGaps.get(activeThreadId)?.length : undefined;
	},
	switchToBranch,
	stopStreaming,
	clearStreamingError,
	retryLastMessage,
	renameThread,
	togglePinThread,
	archiveThread,
	deleteThread,
	exportThread,
	shareOperation: (id: string) => shareOperations.get(id),
	shareThread: (id: string) => updateSharing(id, 'create'),
	revokeShare: (id: string) => updateSharing(id, 'revoke'),
	loadArchivedThreads,
	loadMoreArchivedThreads,
	unarchiveThread,
	updateThreadSystemPrompt,
	approveToolCall,
	rejectToolCall,
	cancelAllApprovals,
	cancelAgentTask,
	dismissSuggestions() {
		followUpSuggestions = [];
	},
	clearOnLogout
};
