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

import type { Publication, ShareAction, SnapshotReview } from './types.ts';
import { SvelteMap, SvelteURLSearchParams } from 'svelte/reactivity';
import { authService } from '#lib/auth/service.svelte.ts';
import { api, getApiBaseUrl, getAuthHeaders, getSessionSignal } from '#lib/api/client.ts';
import { HttpError, RateLimitError, NetworkError } from '#lib/api/types.ts';
import { modelStore } from '#lib/model/store.svelte.ts';
import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
import { uploadStore } from '#lib/upload/store.svelte.ts';
import { eventStore } from '#lib/events/store.svelte.ts';
import { errorStore } from '#lib/errors/store.svelte.ts';
import { projectStore } from '#lib/projects/store.svelte.ts';
import { accumulateUsage, snapshotModel, switchWarning, type UsageModel } from './usage.ts';
import { streamCompletion, type StreamCallbacks } from './streaming.ts';
import { draftKey, removeDraft } from './draftStore.svelte.ts';
import { scrollPositionStore } from '#lib/stores/scrollPosition.svelte.ts';
import { hydrateToolResults } from './hydration.ts';
import { memoryChanged, memoryOutcome } from '#lib/memory/outcome.ts';
import { mergeToolCallDelta } from './tool-call-deltas.ts';
import { createArtifactStore } from '#lib/artifact/store.svelte.ts';
import { composerBridge } from '#lib/artifact/composer-bridge.svelte.ts';
import { confirmDecision } from '#lib/personalToolServers/confirmDecision.ts';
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
	UsageCounters,
	UsageInfo,
	TaskStepInfo
} from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

let threads: ThreadSummary[] = $state([]);
let navigationRevision = 0;
let creatingConversation = $state(false);

const messageLoads = new SvelteMap<string, symbol>();
let activeThreadId: string | null = $state(null);
// Preserve mounted previews across the optimistic-to-persisted handoff. Keys
// are local to the rendered objects and never replace protocol message IDs.
const renderKeys = new WeakMap<ChatMessage, string>();
const messagesCache: SvelteMap<string, ChatMessage[]> = new SvelteMap();

let isLoadingThreads: boolean = $state(false);
let isLoadingMessages: boolean = $state(false);

let archivedThreads: ThreadSummary[] = $state([]);
let isLoadingArchivedThreads: boolean = $state(false);
let hasMoreThreads: boolean = $state(false);
let threadsPage: number = 0;
let hasMoreArchivedThreads: boolean = $state(false);
let archivedThreadsPage: number = 0;
let isLoadingMoreThreads: boolean = $state(false);
let threadsGeneration = 0;
let archiveGeneration = 0;
const shareOperations = new SvelteMap<string, ShareAction>();
// A list fetch may have started before the title event committed.
const titlesDuringLoad = new SvelteMap<string, string | null>();
let loadMoreAbortController: AbortController | null = null;
let isLoadingOlderMessages: boolean = $state(false);
let isLoadingMoreArchivedThreads: boolean = $state(false);
const hasMoreMessages: SvelteMap<string, boolean> = new SvelteMap();
const messagesPageMap: SvelteMap<string, number> = new SvelteMap();

class Conversation {
	readonly artifacts = createArtifactStore();
	deferredThread: ThreadSummary | null = null;
	streamRevision = 0;
	readRevisionAtStart = 0;
	streamingContent: string = $state('');
	receipt?: string;
	partial = $state<{
		text: string;
		requestId: string;
		receipt?: string;
		error?: string;
		saving?: boolean;
	} | null>(null);
	streamingThinking: string = $state('');
	get running() {
		return (
			this.responsePhase !== 'idle' &&
			this.responsePhase !== 'syncing' &&
			this.responsePhase !== 'sync_failed'
		);
	}
	get busy() {
		return this.running || this.cancelling || this.responsePhase === 'syncing';
	}
	get activity(): ConversationActivity {
		if (this.pendingApprovals.length || this.activeTaskState === 'waiting_for_approval')
			return 'approval';
		if (this.running || (this.activeTaskState && !TERMINAL_TASK_STATES.has(this.activeTaskState)))
			return 'running';
		if (this.unseenError) return 'error';
		return null;
	}
	unseenError = $state(false);
	cancelling = $state(false);
	pendingStop = $state<string | null>(null);
	streamStoppedByUser: boolean = $state(false);
	streamingToolCalls: ToolCallInfo[] = $state([]);
	lastUsage: UsageInfo | null = $state(null);
	usageModel = $state<UsageModel | null>(null);
	dispatchModel: UsageModel | null = null;
	routeWarning = $state('');
	streamingError: StreamingErrorInfo | null = $state(null);
	pendingApprovals: ApprovalRequest[] = $state([]);
	activeTaskId: string | null = $state(null);
	activeTaskState: string | null = $state(null);
	taskSteps: TaskStepInfo[] = $state([]);
	followUpSuggestions: string[] = $state([]);
	streamingModelId: string | null = $state(null);
	provenance = $state<import('./types.ts').ResponseProvenance>();
	citations = $state<import('./types.ts').DocumentCitation[]>([]);
	webRequested = $state(false);
	memoryRecalledCount: number = $state(0);
	abortController = $state.raw<AbortController | null>(null);
	activeManagedRequestId: string | null = null;
	streamingId = $state('');
	responsePhase = $state<ResponsePhase>('idle');
	phaseStartedAt = $state(0);
	waitTimer: ReturnType<typeof setTimeout> | undefined;

	lastSentContent: string | null = null;
	lastSentThreadId: string | null = null;
	submittedFiles: typeof uploadStore.files = [];
	lastSentFileIds: string[] | undefined = undefined;
	lastSentExpectedHeadId: string | null = null;
	lastSentBranch: { action: 'edit'; targetId: string; expectedHeadId: string | null } | null = null;
	lastRegenerateMessageId: string | null = null;
	lastAttemptHadToolActivity = $state(false);
	setPhase(next: ResponsePhase) {
		if (this.waitTimer !== undefined) {
			clearTimeout(this.waitTimer);
			this.waitTimer = undefined;
		}
		if (next !== this.responsePhase && next !== 'slow') this.phaseStartedAt = Date.now();
		this.responsePhase = next;
		if (next === 'waiting') this.waitTimer = setTimeout(() => this.setPhase('slow'), 30_000);
	}

	dispose() {
		this.streamRevision++;
		this.setPhase('idle');
		this.abortController?.abort();
		this.abortController = null;
		this.artifacts.clearOnLogout();
	}
}
const conversations = new SvelteMap<string, Conversation>();
const empty = new Conversation();
const active = $derived((activeThreadId && conversations.get(activeThreadId)) || empty);
function pruneConversations() {
	for (const [id, entry] of conversations) {
		if (conversations.size <= 24) break;
		if (
			entry.busy ||
			entry.pendingStop ||
			entry.partial ||
			entry.artifacts.isDirty ||
			entry.artifacts.saving ||
			id === activeThreadId ||
			entry.activity === 'approval' ||
			entry.activity === 'running' ||
			branchChanges.has(id)
		)
			continue;
		entry.dispose();
		conversations.delete(id);
		messagesCache.delete(id);
		historyGaps.delete(id);
		messagesPageMap.delete(id);
		hasMoreMessages.delete(id);
		messageLoads.delete(id);
	}
}

function selectedArtifact(): Record<string, string> {
	const canvas = active.artifacts;
	const id = canvas.activeArtifactId;
	if (!id || canvas.canvasMode === 'hidden') return {};
	const item = canvas.getCurrentThreadArtifacts(activeThreadId).find((a) => a.artifactId === id);
	if (!item) return {};
	const version = canvas.selectedVersion ?? ('version' in item ? item.version : null);
	return {
		active_artifact_id: id,
		...(version ? { active_artifact_version: String(version) } : {})
	};
}

let titleUpdateSubscribed = false;
let titleUpdateUnsubscribe: (() => void) | null = null;
let suggestionsUnsubscribe: (() => void) | null = null;
let taskEventUnsubscribes: (() => void)[] = [];
let taskEventsSubscribed = false;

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

export type ConversationActivity = 'approval' | 'running' | 'error' | 'unread' | null;
type Receipt = { unreadAnswerId?: string | null; readRevision?: number };
const receipts = new SvelteMap<string, Receipt>();
const acknowledging = new SvelteMap<string, string>();
function mergeReceipt(id: string, value: Receipt) {
	if (
		value.readRevision === undefined ||
		(receipts.get(id)?.readRevision ?? -1) >= value.readRevision
	)
		return false;
	receipts.set(id, {
		readRevision: value.readRevision,
		unreadAnswerId: value.unreadAnswerId || null
	});
	return true;
}
function highestActivity(states: ConversationActivity[]): ConversationActivity {
	return (
		(['approval', 'running', 'error', 'unread'] as const).find((s) => states.includes(s)) ?? null
	);
}
function activityFor(id: string, snapshot?: Receipt): ConversationActivity {
	const latest = receipts.get(id);
	const receipt = (snapshot?.readRevision ?? -1) > (latest?.readRevision ?? -1) ? snapshot : latest;
	return conversations.get(id)?.activity ?? (receipt?.unreadAnswerId ? 'unread' : null);
}
async function markVisible(id: string, answerId: string) {
	if (
		id !== activeThreadId ||
		receipts.get(id)?.unreadAnswerId !== answerId ||
		acknowledging.get(id) === answerId
	)
		return;
	const guard = authService.createSessionGuard();
	acknowledging.set(id, answerId);
	try {
		const response = await api.post<Receipt>(
			`/api/threads/${encodeURIComponent(id)}/read/${encodeURIComponent(answerId)}`,
			{}
		);
		if (guard.isValid() && receipts.has(id) && response) mergeReceipt(id, response);
	} catch {
		// Keep the marker. The next visibility transition can retry the same receipt.
	} finally {
		if (guard.isValid() && acknowledging.get(id) === answerId) acknowledging.delete(id);
	}
}
async function retrySync() {
	const run = active;
	if (!activeThreadId || run.cancelling || run.responsePhase !== 'sync_failed') return;
	if (run.pendingStop) await settleStop(run, activeThreadId, run.streamRevision);
	else await reconcileStream(run, activeThreadId, run.streamRevision);
}
function beginTask(run: Conversation, taskId: string, state: string) {
	if (!run.running || run.activeTaskId === taskId) return;
	run.activeTaskId = taskId;
	run.activeTaskState = state.toLowerCase();
	run.taskSteps = [];
}
function recordStep(run: Conversation, event: TaskStepInfo) {
	if (run.activeTaskId !== event.taskId) return;
	const step = { ...event, type: event.type.toLowerCase(), status: event.status.toLowerCase() };
	const i = run.taskSteps.findIndex((s) => s.step === event.step);
	if (i < 0) run.taskSteps.push(step);
	else run.taskSteps[i] = step;
}
function subscribeToTaskEvents(): void {
	if (taskEventsSubscribed) return;
	taskEventsSubscribed = true;

	taskEventUnsubscribes.push(
		eventStore.subscribe('agent.task.started', (event) => {
			const p = event.payload as { threadId: string; taskId: string; state: string; mode?: string };
			const run = conversations.get(p.threadId);
			if (!run) return;
			beginTask(run, p.taskId, p.state);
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
			const run = Array.from(conversations.values()).find((c) => c.activeTaskId === p.taskId);
			if (!run) return;
			recordStep(run, p);
		})
	);

	taskEventUnsubscribes.push(
		eventStore.subscribe('agent.task.state_changed', (event) => {
			const p = event.payload as { taskId: string; state: string; reason?: string };
			const run = Array.from(conversations.values()).find((c) => c.activeTaskId === p.taskId);
			if (!run || TERMINAL_TASK_STATES.has(run.activeTaskState ?? '')) return;
			const normalizedState = p.state.toLowerCase();
			run.activeTaskState = normalizedState;
			if (TERMINAL_TASK_STATES.has(normalizedState)) {
				pruneConversations();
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
		taskEventUnsubscribes.push(
			eventStore.subscribe('system.gap', () => {
				void loadThreads(true);
			})
		);
		taskEventUnsubscribes.push(
			eventStore.subscribe('thread.read_state', (event) => {
				const state = event.payload as Receipt & { threadId: string };
				const id = state.threadId;
				if (
					!isLoadingThreads &&
					!conversations.has(id) &&
					!receipts.has(id) &&
					!threads.some((t) => t.id === id) &&
					!projectStore.projectThreads.some((t) => t.id === id)
				)
					return;
				if (!mergeReceipt(id, state)) return;
				const run = conversations.get(id);
				if (
					!state.unreadAnswerId ||
					run?.busy ||
					!run ||
					messagesCache.get(id)?.some((m) => m.id === state.unreadAnswerId)
				)
					return;
				if (id !== activeThreadId) messagesCache.delete(id);
				else if (!messageLoads.has(id)) {
					void loadMessages(id, true, true);
					void run.artifacts.loadArtifacts(id);
				}
			})
		);
		titleUpdateUnsubscribe = eventStore.subscribe('thread.title_updated', (event) => {
			const { threadId, title } = event.payload as { threadId: string; title: string };
			applyTitle(threadId, title);
		});
		suggestionsUnsubscribe = eventStore.subscribe('thread.suggestions_generated', (event) => {
			const { threadId, suggestions } = event.payload as {
				threadId: string;
				suggestions: string[];
			};
			const entry = conversations.get(threadId);
			if (entry) {
				entry.followUpSuggestions = suggestions;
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

	try {
		const response = await api.get<PageResponse<ThreadSummary>>(
			'/api/threads?page=0&size=50&sort=updatedAt,desc'
		);
		if (!guard.isValid() || gen !== threadsGeneration) return;
		for (const item of response.content) {
			mergeReceipt(item.id, item);
			const title = titlesDuringLoad.get(item.id);
			if (title !== undefined) item.title = title;
		}
		threads = response.content;
		const visible = new Set([...threads, ...projectStore.projectThreads].map((t) => t.id));
		for (const id of receipts.keys())
			if (!visible.has(id) && !conversations.has(id) && !acknowledging.has(id)) receipts.delete(id);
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
		for (const t of newThreads) mergeReceipt(t.id, t);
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
	if (!preserveHistory && conversations.get(threadId)?.busy) return true;
	if (!force && messagesCache.has(threadId) && !messageLoads.has(threadId)) return true;
	const guard = authService.createSessionGuard();
	const load = Symbol();
	messageLoads.set(threadId, load);
	if (threadId === activeThreadId) isLoadingMessages = true;
	try {
		const response = await messagePage(threadId, 0);
		if (!guard.isValid() || messageLoads.get(threadId) !== load) return false;
		const conversation = conversations.get(threadId);
		if (conversation) {
			conversation.deferredThread = null;
			const head = response.content.at(-1);
			if (head?.role === 'assistant' && head.usage) {
				conversation.lastUsage = head.usage;
				conversation.usageModel = snapshotModel(
					modelStore.models,
					head.usage.modelId ?? head.modelId ?? undefined,
					head.usage.window
				);
			} else if (!preserveHistory) {
				conversation.lastUsage = null;
				conversation.usageModel = null;
			}
		}
		const existing = messagesCache.get(threadId);
		if (existing && preserveHistory) {
			const tail = existing.at(-1);
			const saved = response.content.at(-1);
			if (
				tail?.optimistic &&
				tail.role === 'assistant' &&
				saved?.role === 'assistant' &&
				saved.content === tail.content
			) {
				renderKeys.set(saved, tail.id);
			}
			const keys = new Map(existing.map((m) => [m.id, renderKeys.get(m)]));
			for (const item of response.content) {
				const key = keys.get(item.id);
				if (key) renderKeys.set(item, key);
			}
		}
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
		if (
			guard.isValid() &&
			cause instanceof HttpError &&
			cause.status === 403 &&
			messageLoads.get(threadId) === load
		)
			forgetThread(threadId, true);
		// The first turn may fail before admission (for example attachment
		// extraction). Retry can safely repeat the insert-only operation.
		if (
			guard.isValid() &&
			messageLoads.get(threadId) === load &&
			cause instanceof HttpError &&
			cause.status === 404
		) {
			if (conversations.get(threadId)?.deferredThread) {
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
	if (active.busy && around) return false;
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

function changeConversation(threadId: string | null) {
	navigationRevision++;
	pageRequest++;
	isLoadingOlderMessages = false;
	creatingConversation = false;
	if (activeThreadId !== threadId) {
		composerBridge.consume();
		activeThreadId = threadId;
		if (threadId) {
			const entry = conversations.get(threadId) ?? new Conversation();
			conversations.delete(threadId);
			conversations.set(threadId, entry);
			if (entry.streamingModelId) modelStore.setAutoResolvedModel(entry.streamingModelId);
			pruneConversations();
		}
		isLoadingMessages = false;
	}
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
	if (active.busy) return true;
	if (active.pendingStop) return true;
	const pending = storedStop(threadId);
	if (pending) {
		active.pendingStop = pending;
		await settleStop(active, threadId, active.streamRevision);
		return true;
	}
	if (active.responsePhase === 'sync_failed') refresh = true;
	const loaded = await loadMessages(threadId, refresh);
	if (loaded && revision === navigationRevision && active.deferredThread?.id !== threadId) {
		if (active.responsePhase === 'sync_failed') active.setPhase('idle');
		if (!threads.some((t) => t.id === threadId) && titleUpdateSubscribed)
			void refreshThreadTitle(threadId);
		active.artifacts.loadArtifacts(threadId);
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
		if (!guard.isValid() || !thread || !conversations.has(threadId)) return;
		mergeReceipt(threadId, thread);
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
	if (creatingConversation || active.busy) throw new Error('A conversation is already starting');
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
		active.deferredThread = thread;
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

function requireResolvedPartial() {
	if (active.partial) throw new Error('Keep or discard the unsaved response first.');
}

async function sendMessage(
	content: string,
	targetThreadId: string,
	fileIds?: string[],
	systemComponent?: string,
	webSearchEnabled?: boolean,
	branch?: { action: 'edit'; targetId: string; expectedHeadId: string | null }
): Promise<string> {
	requireResolvedPartial();
	if (active.deferredThread?.id === targetThreadId)
		requireActiveProject(active.deferredThread.projectId);
	if (!targetThreadId || targetThreadId !== activeThreadId)
		throw new Error('Conversation is no longer active');
	if (active.busy) throw new Error('A message is already being streamed');
	if (active.pendingStop) throw new Error('Confirm the previous stop before sending.');
	if (activeThreadId && branchChanges.has(activeThreadId)) throw new Error('Switching response');
	// Reconciliation can fail while offline. A local placeholder must never
	// be sent as the expected head of a persisted conversation.
	if (
		active.responsePhase === 'sync_failed' ||
		messagesCache.get(targetThreadId)?.at(-1)?.optimistic
	) {
		const revision = navigationRevision;
		if (!(await loadMessages(targetThreadId, true))) {
			throw new Error('Cannot continue until the conversation reloads');
		}
		if (revision !== navigationRevision || active.busy || branchChanges.has(targetThreadId)) {
			throw new Error('Conversation changed while loading history');
		}
	}
	if (active.artifacts.isDirty || active.artifacts.saving)
		throw new Error('Save or discard your Canvas changes before sending.');
	active.followUpSuggestions = [];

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
		inline_visualizations: 'true',
		request_id: crypto.randomUUID()
	};
	if (active.deferredThread?.id === targetThreadId) {
		auxiliaryFields.create_thread = 'true';
		if (active.deferredThread.projectId)
			auxiliaryFields.new_project_id = active.deferredThread.projectId;
	}
	if (expectedHeadId) auxiliaryFields.expected_head_id = expectedHeadId;
	if (branch) {
		auxiliaryFields.branch_action = branch.action;
		auxiliaryFields.branch_target_id = branch.targetId;
	}
	if (systemComponent) {
		auxiliaryFields.prompt_system_component = systemComponent;
	}
	if (!branch) Object.assign(auxiliaryFields, selectedArtifact());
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

	const run = active;
	run.lastSentContent = content;
	run.lastSentThreadId = targetThreadId;
	run.lastSentFileIds = fileIds;
	run.submittedFiles = fileIds?.length
		? uploadStore.files.filter((f) => f.serverId && fileIds.includes(f.serverId))
		: [];
	run.lastSentExpectedHeadId = expectedHeadId;
	run.lastSentBranch = branch ?? null;
	run.lastRegenerateMessageId = null;
	startStream(run, targetThreadId, request);
	return targetThreadId;
}

function warningForModel(model: import('#lib/model/types.ts').ModelInfo) {
	if (!activeThreadId) return '';
	return switchWarning(
		model,
		active.usageModel,
		active.lastUsage,
		activeMessages(),
		active.lastAttemptHadToolActivity
	);
}

function responseCallbacks(run: Conversation, revision: number, threadId: string) {
	const previous = {
		model: run.usageModel,
		usage: run.lastUsage,
		tools: run.lastAttemptHadToolActivity
	};
	const automatic = modelStore.isAutoMode;
	return {
		onContent(text: string, receipt?: string) {
			if (revision !== run.streamRevision || !run.abortController) return;
			if (text.trim()) run.setPhase('text');
			run.streamingContent += text;
			run.receipt = receipt;
		},
		onModelResolved: (id, window) => {
			if (revision !== run.streamRevision || !run.abortController) return;
			const priorWindow = run.dispatchModel?.window;
			run.dispatchModel = snapshotModel(modelStore.models, id, window);
			const capacity = run.dispatchModel?.window ?? null;
			if (automatic && (run.streamingModelId !== id || priorWindow !== capacity)) {
				const target = modelStore.models.find((m) => m.id === id);
				run.routeWarning = target
					? switchWarning(
							{ ...target, effectiveWindow: capacity, contextWindow: capacity },
							previous.model,
							previous.usage,
							messagesCache.get(threadId) ?? [],
							previous.tools
						)
					: '';
			}
			if (run.streamingModelId === id) return;
			run.streamingModelId = id;
			if (run === active) modelStore.setAutoResolvedModel(id);
		},
		onThinking(text: string) {
			if (revision !== run.streamRevision || !run.abortController) return;
			if (text.trim()) run.setPhase('thinking');
			run.streamingThinking += text;
		},
		onToolCall(
			index: number,
			id: string | undefined,
			name: string | undefined,
			args: string | undefined
		) {
			if (revision !== run.streamRevision || !run.abortController) return;
			run.setPhase('tools');
			run.lastAttemptHadToolActivity = true;
			run.streamingToolCalls = mergeToolCallDelta(run.streamingToolCalls, index, id, name, args);
		},
		onToolStarted(id: string) {
			if (revision !== run.streamRevision || !run.abortController) return;
			const call = run.streamingToolCalls.findLast((t) => t.id === id && t.status === 'pending');
			if (call) {
				call.status = 'running';
				call.startedAt = Date.now();
			}
		},
		onToolResult(toolCallId: string, content: string, failed = false) {
			if (revision !== run.streamRevision || !run.abortController) return;
			const tc = run.streamingToolCalls.findLast((t) => t.id === toolCallId);
			if (tc) {
				run.pendingApprovals = run.pendingApprovals.filter((a) => a.toolCallId !== toolCallId);
				if (tc.result === content && tc.completedAt !== undefined) return;
				tc.result = content;
				const outcome = memoryOutcome(tc);
				tc.status = failed || outcome?.failure ? 'failed' : 'completed';
				if (tc.status === 'completed' && outcome?.change) memoryChanged();
				tc.completedAt = Date.now();
				run.streamingToolCalls = [...run.streamingToolCalls];
			}
		},
		onProvenance(event) {
			if (revision !== run.streamRevision || !run.abortController) return;
			run.provenance = event;
		},
		onCitation(event) {
			if (revision !== run.streamRevision || !run.abortController || run.citations.length >= 256)
				return;
			if (!run.citations.some((c) => c.locator === event.locator)) run.citations.push(event);
		},
		onMemoryEvent(event) {
			if (revision !== run.streamRevision || !run.abortController) return;
			if (event.type === 'recalled') {
				run.memoryRecalledCount = event.count;
			}
		}
	} satisfies Partial<StreamCallbacks>;
}

function releaseStream(run: Conversation, phase: ResponsePhase = 'idle') {
	run.streamingModelId = null;
	run.setPhase(phase);
	run.abortController = null;
	run.activeManagedRequestId = null;
	run.pendingApprovals = [];
	pruneConversations();
}
async function reconcileStream(
	run: Conversation,
	threadId: string,
	revision: number,
	canvas?: Promise<void>
) {
	run.abortController = null;
	run.setPhase('syncing');
	run.pendingApprovals = [];
	const loaded = await loadMessages(threadId, true, true);
	if (revision !== run.streamRevision) return;
	if (
		loaded &&
		!run.streamingError &&
		titleUpdateSubscribed &&
		(!threads.find((t) => t.id === threadId)?.title ||
			(receipts.get(threadId)?.readRevision ?? 0) <= run.readRevisionAtStart)
	)
		void refreshThreadTitle(threadId);
	if (canvas) await canvas;
	if (revision !== run.streamRevision) return;
	if (!run.streamingError || run.lastAttemptHadToolActivity) run.submittedFiles = [];
	releaseStream(run, loaded ? 'idle' : 'sync_failed');
}
function startStream(run: Conversation, capturedThreadId: string, request: CompletionRequest) {
	const guard = authService.createSessionGuard();
	run.streamingContent = '';
	run.streamingThinking = '';
	run.streamingToolCalls = [];
	run.streamingModelId = null;
	run.webRequested = request.auxiliary_fields?.web_search_enabled === 'true';
	run.memoryRecalledCount = 0;
	run.provenance = undefined;
	run.citations = [];
	run.streamingId = crypto.randomUUID();
	const revision = ++run.streamRevision;
	const response = responseCallbacks(run, revision, capturedThreadId);
	run.usageModel = null;
	run.dispatchModel = snapshotModel(modelStore.models, request.model);
	run.routeWarning = '';
	run.lastUsage = null;
	run.receipt = undefined;
	run.streamingError = null;
	run.unseenError = false;
	run.streamStoppedByUser = false;
	messageLoads.delete(capturedThreadId);
	isLoadingMessages = false;

	run.readRevisionAtStart = receipts.get(capturedThreadId)?.readRevision ?? 0;
	run.setPhase('waiting');
	run.abortController = new AbortController();

	run.activeManagedRequestId = request.auxiliary_fields?.request_id ?? null;
	run.lastAttemptHadToolActivity = false;

	let finalized = false;
	let closedUsage: UsageInfo | null = null;
	let receivedArtifact = false;

	function finalizeStream() {
		if (finalized || revision !== run.streamRevision || !guard.isValid()) return;
		finalized = true;
		// The server emitted [DONE] after the durable answer commit. Stop
		// must no longer cancel this request while UI reconciliation runs.
		run.abortController = null;
		const completedToolCalls = run.streamingToolCalls.map((tc) => ({
			...tc,
			status: tc.status === 'failed' ? tc.status : ('completed' as const),
			completedAt: tc.completedAt ?? Date.now()
		}));
		if (run.streamingContent || receivedArtifact) {
			if (preferencesStore.preferences.notificationSound) playCompletionSound();
			const assistantMessage: ChatMessage = {
				id: run.streamingId,
				optimistic: true,
				threadId: capturedThreadId,
				role: 'assistant',
				modelId: run.streamingModelId ?? undefined,
				content: run.streamingContent,
				createdAt: new Date().toISOString(),
				thinkingContent: run.streamingThinking || undefined,
				provenance: run.provenance,
				citations: run.citations,
				toolCalls: completedToolCalls.length > 0 ? completedToolCalls : undefined,
				usage: run.lastUsage ?? undefined
			};
			appendMessage(capturedThreadId, assistantMessage);
		}
		run.streamingContent = '';
		run.streamingThinking = '';
		run.streamingToolCalls = [];
		run.pendingApprovals = [];
		if (!run.activeTaskState || TERMINAL_TASK_STATES.has(run.activeTaskState)) {
			run.activeTaskId = null;
			run.activeTaskState = null;
			run.taskSteps = [];
		}
		const canvas = run.artifacts.finalizeStreamingArtifacts(
			capturedThreadId,
			!!request.auxiliary_fields?.branch_action
		);
		// Replace temporary IDs with server-authored message IDs before accepting
		// another send, edit or regeneration from this thread.
		void reconcileStream(run, capturedThreadId, revision, canvas);
	}

	const callbacks: StreamCallbacks = {
		...response,
		onApprovalRequired(request) {
			if (revision !== run.streamRevision || !run.abortController) return;
			run.setPhase('tools');
			run.lastAttemptHadToolActivity = true;
			if (run.pendingApprovals.some((a) => a.approvalId === request.approvalId)) return;
			const candidates = run.streamingToolCalls.filter(
				(t) => (t.status === 'running' || t.status === 'pending') && t.name === request.toolName
			);
			const tc = request.toolCallId
				? run.streamingToolCalls.findLast((t) => t.id === request.toolCallId)
				: candidates.length === 1
					? candidates[0]
					: undefined;
			const toolCallId = tc?.id ?? request.toolCallId ?? 'approval-' + request.approvalId;
			if (!tc)
				run.streamingToolCalls = [
					...run.streamingToolCalls,
					{
						index: -1,
						id: toolCallId,
						name: request.toolName,
						arguments: request.arguments,
						status: 'awaiting_approval',
						startedAt: Date.now()
					}
				];
			run.pendingApprovals = [...run.pendingApprovals, { ...request, toolCallId }];
			if (tc) {
				tc.status = 'awaiting_approval';
				run.streamingToolCalls = [...run.streamingToolCalls];
			}
		},
		onArtifact(event) {
			if (revision !== run.streamRevision || !run.abortController) return;
			run.setPhase('artifact');
			receivedArtifact = true;
			run.artifacts.handleArtifactEvent(capturedThreadId, event);
		},
		onTaskStarted(event) {
			if (revision !== run.streamRevision || !run.abortController) return;
			run.setPhase('task');
			beginTask(run, event.taskId, event.state);
		},
		onTaskStep(event) {
			if (revision !== run.streamRevision || !run.abortController) return;
			recordStep(run, event);
		},
		onTaskStateChange(event) {
			if (revision !== run.streamRevision || !run.abortController) return;
			if (run.activeTaskId === event.taskId && !TERMINAL_TASK_STATES.has(run.activeTaskState ?? ''))
				run.activeTaskState = event.state.toLowerCase();
		},
		onUsageProgress(usage, index) {
			if (revision !== run.streamRevision || !run.abortController) return;
			const current = accumulateUsage(closedUsage, usage, index);
			if (current === closedUsage) return;
			run.usageModel = run.dispatchModel;
			run.lastUsage = accumulateUsage(current, {});
		},
		onUsage(usage: UsageCounters, callIndex?: number) {
			if (revision !== run.streamRevision || !run.abortController) return;
			const next = accumulateUsage(closedUsage, usage, callIndex);
			if (next === closedUsage) return;
			closedUsage = next;
			run.usageModel = run.dispatchModel;
			run.lastUsage = next;
		},
		onFinish() {
			// Finalize only after [DONE] confirms backend persistence.
		},
		onInterrupted(error) {
			if (finalized || revision !== run.streamRevision || !guard.isValid()) return;
			if (run.lastUsage) run.lastUsage = accumulateUsage(run.lastUsage, {});
			run.pendingStop = run.activeManagedRequestId;
			storedStop(capturedThreadId, run.pendingStop);
			callbacks.onError(error);
		},
		onError(error: Error) {
			if (finalized || revision !== run.streamRevision || !guard.isValid()) return;
			finalized = true;
			run.artifacts.discardStreamingArtifacts(capturedThreadId, true);
			if (!run.pendingStop && run.artifacts.hasArtifacts)
				void run.artifacts.loadArtifacts(capturedThreadId);
			run.unseenError = true;
			run.activeTaskState = null;
			run.activeTaskId = null;
			for (const tc of run.streamingToolCalls) {
				if (tc.status !== 'completed') {
					tc.status = 'failed';
					tc.completedAt = Date.now();
				}
			}
			const wasAborted = run.abortController?.signal.aborted ?? false;
			if (wasAborted) {
				// stopStreaming owns the cancellation acknowledgment and reload.
				run.streamingContent = '';
				run.streamingThinking = '';
				run.streamingToolCalls = [];
				return;
			}
			if (error instanceof RateLimitError && run === active) {
				run.unseenError = false;
				errorStore.setRateLimit(error.retryAfterMs);
				run.streamingContent = '';
				run.streamingThinking = '';
				run.streamingToolCalls = [];
				void reconcileStream(run, capturedThreadId, revision);
				return;
			}
			const correlationId = extractCorrelationId(error);
			if (run.streamingContent) {
				freezePartial(run);
				if (run.partial?.receipt && run.activeManagedRequestId) {
					run.pendingStop = run.activeManagedRequestId;
					storedStop(capturedThreadId, run.pendingStop);
				}
				run.streamingError = {
					phase: 'mid-stream',
					message: error.message || 'Connection lost during response',
					correlationId
				};
			} else {
				run.streamingError = {
					phase: 'pre-stream',
					message: error.message || 'Failed to get a response',
					correlationId
				};
			}
			run.streamingContent = '';
			run.streamingThinking = '';
			run.streamingToolCalls = [];
			if (run.pendingStop) {
				releaseStream(run);
				void settleStop(run, capturedThreadId, revision);
			} else void reconcileStream(run, capturedThreadId, revision);
		}
	};

	const thisStream = run.abortController;
	streamCompletion(request, callbacks, thisStream.signal)
		.then(() => {
			if (thisStream.signal.aborted) return;
			finalizeStream();
		})
		.catch((err) => {
			callbacks.onError(err instanceof Error ? err : new Error(String(err)));
		});
}
// Persist only the opaque request ID so a reload can finish an interrupted Stop.
function storedStop(threadId: string, value?: string | null): string | null {
	const user = authService.user;
	if (!user) return null;
	const key = 'nyravio_stop_' + JSON.stringify([user.id, threadId]);
	try {
		if (value === undefined) return sessionStorage.getItem(key);
		if (value) sessionStorage.setItem(key, value);
		else sessionStorage.removeItem(key);
	} catch {
		// Restricted storage still permits in-memory recovery.
	}
	return null;
}

async function settleStop(run: Conversation, threadId: string, revision: number) {
	const requestId = run.pendingStop;
	run.cancelling = true;
	try {
		if (requestId) {
			const result = await api.post<{ status: 'completed' } | undefined>(
				`/api/chat/turns/${encodeURIComponent(requestId)}/cancel`,
				{},
				false,
				{ Prefer: 'settle-turn' }
			);
			if (revision !== run.streamRevision) return;
			if (result?.status === 'completed') {
				if (run.partial?.requestId === requestId) run.partial = null;
				run.streamingError = null;
				run.streamStoppedByUser = false;
			}
		}
		const loaded = await loadMessages(threadId, true, true);
		if (revision !== run.streamRevision) return;
		if (loaded) {
			if (!run.deferredThread) void run.artifacts.loadArtifacts(threadId);
			if (
				run.lastAttemptHadToolActivity ||
				(messagesCache.get(threadId)?.at(-1)?.id ?? null) !== run.lastSentExpectedHeadId
			)
				run.submittedFiles = [];
			run.pendingStop = null;
			storedStop(threadId, null);
			run.setPhase('idle');
		} else run.setPhase('sync_failed');
	} catch {
		// A readable transcript alone cannot establish a terminal operation.
		if (revision === run.streamRevision) run.setPhase('sync_failed');
	} finally {
		if (revision === run.streamRevision) run.cancelling = false;
	}
}

function freezePartial(run: Conversation) {
	if (run.streamingContent.trim() && run.activeManagedRequestId) {
		run.partial = {
			text: run.streamingContent,
			receipt: run.receipt,
			requestId: run.activeManagedRequestId
		};
	}
}

async function keepPartial() {
	const run = active,
		threadId = activeThreadId,
		draft = run.partial;
	if (!threadId || !draft?.receipt || run.busy || run.pendingStop || run.responsePhase !== 'idle')
		return;
	const guard = authService.createSessionGuard();
	draft.saving = true;
	draft.error = undefined;
	run.setPhase('syncing');
	try {
		await api.post(`/api/chat/turns/${encodeURIComponent(draft.requestId)}/partial`, {
			threadId,
			text: draft.text,
			receipt: draft.receipt
		});
		if (!guard.isValid() || run.partial !== draft) return;
		run.partial = null;
		run.streamingError = null;
		run.streamStoppedByUser = false;
		await reconcileStream(run, threadId, run.streamRevision);
	} catch (error) {
		if (!guard.isValid()) return;
		draft.saving = false;
		if (error instanceof HttpError && [403, 404].includes(error.status)) {
			forgetThread(threadId, true);
			return;
		}
		if (error instanceof HttpError && error.status === 409) {
			draft.error = 'History changed. Copy this text before discarding it.';
			draft.receipt = undefined;
		} else draft.error = 'Save not confirmed. Try again or copy the text.';
		run.setPhase('idle');
	}
}

function stopStreaming(): void {
	const run = active;
	if (run.abortController && !run.abortController.signal.aborted) {
		const revision = ++run.streamRevision;
		freezePartial(run);
		run.streamStoppedByUser = true;
		if (run.lastUsage) run.lastUsage = accumulateUsage(run.lastUsage, {});
		run.activeTaskId = null;
		run.activeTaskState = null;
		run.taskSteps = [];
		run.abortController.abort();
		const requestId = run.activeManagedRequestId;
		const threadId = activeThreadId;
		if (threadId) {
			run.artifacts.discardStreamingArtifacts(threadId, true);
		}
		run.streamingContent = '';
		run.streamingThinking = '';
		run.streamingToolCalls = [];
		// Stop rendering immediately. The next turn must use the persisted head
		// after cancellation, never an optimistic message or a concurrent reload.
		run.cancelling = !!threadId;
		releaseStream(run);
		if (threadId) {
			run.pendingStop = requestId;
			storedStop(threadId, requestId);
			void settleStop(run, threadId, revision);
		}
	}
	run.followUpSuggestions = [];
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
	branchChanges.delete(threadId);
	receipts.delete(threadId);
	const removed = conversations.get(threadId);
	if (removed) {
		removed.dispose();
		conversations.delete(threadId);
	}
	if (deleted) {
		// The delete transaction has already removed the turn. Abort the
		// transport locally without issuing a second cancellation for it.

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

async function reviewSharing(
	threadId: string,
	state: Publication,
	includeCanvas: boolean,
	operation: 'create' | 'update',
	hours?: number
) {
	if ((operation === 'update' && !state.publicationId) || !threads.some((t) => t.id === threadId))
		throw new Error('Unavailable publication');
	const guard = authService.createSessionGuard();
	const params = new SvelteURLSearchParams({
		revision: String(state.policy.revision),
		includeCanvas: String(includeCanvas)
	});
	if (operation === 'update' && state.publicationId)
		params.set('publicationId', state.publicationId);
	if (operation === 'create' && hours !== undefined) params.set('expiresInHours', String(hours));
	const result = await api.post<SnapshotReview>(
		'/api/threads/' + threadId + '/share/review?' + params
	);
	if (!guard.isValid() || !result.confirmation) throw new Error('Review unavailable');
	return result;
}

async function updateSharing(
	threadId: string,
	operation: ShareAction,
	hours?: number,
	state?: Publication,
	includeCanvas = false,
	confirmation?: string
) {
	if (!threads.some((t) => t.id === threadId) || shareOperations.has(threadId))
		throw new Error('Cannot update sharing');
	const guard = authService.createSessionGuard();
	const route = '/api/threads/' + threadId + '/share';
	shareOperations.set(threadId, operation);
	try {
		if (operation === 'revoke') {
			await api.delete(route);
			return null;
		}
		const params = new SvelteURLSearchParams({ action: operation.toUpperCase() });
		if (includeCanvas && (operation === 'create' || operation === 'update'))
			params.set('includeCanvas', 'true');
		if ((operation === 'create' || operation === 'renew') && hours !== undefined)
			params.set('expiresInHours', String(hours));
		if (state) params.set('revision', String(state.policy.revision));
		if (operation !== 'create' && state?.publicationId)
			params.set('publicationId', state.publicationId);
		const publishing = operation === 'create' || operation === 'update';
		if (publishing && !confirmation) throw new Error('Review required');
		const result = await api.post<Publication>(
			route + '?' + params,
			undefined,
			false,
			publishing ? { 'X-Snapshot-Review': confirmation! } : undefined
		);
		if (!guard.isValid() || !result.shareId) throw new Error('Missing share link');
		return result;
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
	requireResolvedPartial();
	if (
		threadId !== activeThreadId ||
		active.busy ||
		active.responsePhase === 'sync_failed' ||
		branchChanges.has(threadId)
	)
		return;
	const run = active;
	if (run.artifacts.saving) return;
	if (run.artifacts.isDirty && !window.confirm('Discard unsaved changes?')) return;
	const token = Symbol();
	branchChanges.set(threadId, token);
	try {
		await api.post(
			`/api/threads/${encodeURIComponent(threadId)}/messages/${encodeURIComponent(targetMessageId)}/activate`
		);
		if (branchChanges.get(threadId) !== token || conversations.get(threadId) !== run) return;
		run.artifacts.clearOnLogout();
		run.lastUsage = null;
		run.usageModel = null;
		run.routeWarning = '';
		run.lastAttemptHadToolActivity = false;
		run.followUpSuggestions = [];
		run.streamingError = null;
		run.unseenError = false;
		await run.artifacts.loadArtifacts(threadId);
		if (branchChanges.get(threadId) !== token) return;
		if (threadId !== activeThreadId) {
			messagesCache.delete(threadId);
		} else if (!(await loadMessages(threadId, true)) && threadId === activeThreadId) {
			messagesCache.delete(threadId);
			throw new Error('Failed to reload active branch');
		}
	} finally {
		if (branchChanges.get(threadId) === token) branchChanges.delete(threadId);
		pruneConversations();
	}
}

function prepareBranchChange() {
	if (active.artifacts.saving) throw new Error('Wait for Canvas to finish saving');
	if (active.responsePhase === 'sync_failed')
		throw new Error('Reload the conversation before editing');
	if (active.artifacts.isDirty) {
		if (!window.confirm('Discard unsaved changes?')) throw new Error('Unsaved changes retained');
		active.artifacts.cancelEditing();
	}
}
async function regenerateFrom(messageId: string): Promise<void> {
	requireResolvedPartial();
	if (active.busy) throw new Error('A message is already being streamed');
	if (activeThreadId && branchChanges.has(activeThreadId)) throw new Error('Switching response');
	const threadId = activeThreadId;
	if (!threadId) throw new Error('No active thread');
	active.followUpSuggestions = [];

	const messages = messagesCache.get(threadId) ?? [];
	const targetIdx = messages.findIndex((m) => m.id === messageId);
	if (targetIdx < 0) throw new Error('Message not found');

	const target = messages[targetIdx];
	if (target.role !== 'assistant' && target.role !== 'user') {
		throw new Error('Can only regenerate from user or assistant messages');
	}
	prepareBranchChange();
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
			inline_visualizations: 'true',
			request_id: crypto.randomUUID(),
			branch_action: 'regenerate',
			...(target.role === 'user' ? selectedArtifact() : {}),
			branch_target_id: messageId,
			...(expectedHeadId ? { expected_head_id: expectedHeadId } : {})
		}
	};

	active.lastRegenerateMessageId = messageId;
	startStream(active, threadId, request);
}

async function editAndResend(messageId: string, newContent: string): Promise<string> {
	requireResolvedPartial();
	if (active.busy) throw new Error('A message is already being streamed');
	if (activeThreadId && branchChanges.has(activeThreadId)) throw new Error('Switching response');
	const threadId = activeThreadId;
	if (!threadId) throw new Error('No active thread');

	const messages = messagesCache.get(threadId) ?? [];
	const targetIdx = messages.findIndex((m) => m.id === messageId);
	if (targetIdx < 0) throw new Error('Message not found');

	prepareBranchChange();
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
	active.streamingError = null;
	active.unseenError = false;
}

async function retryLastMessage(): Promise<string | void> {
	requireResolvedPartial();
	const run = active;
	if (run.busy || run.responsePhase === 'sync_failed' || !run.streamingError) return;
	const revision = navigationRevision;
	// Stream cancellation cannot undo an external MCP action that already ran.
	// Block one-click replay after observed tool activity; the user must first
	// inspect the external state and intentionally issue a new instruction.
	if (run.lastAttemptHadToolActivity) {
		throw new Error(
			'The interrupted request may have executed tools. Verify external changes before sending a new instruction.'
		);
	}
	// Keep the failure visible until reconciliation admits a retry.
	if (run.lastRegenerateMessageId) {
		const threadId = activeThreadId;
		if (!threadId) return;
		if (!(await loadMessages(threadId, true))) throw new Error('Failed to reload conversation');
		if (revision !== navigationRevision) return;
		const current = messagesCache.get(threadId) ?? [];
		const target = current.find((m) => m.id === run.lastRegenerateMessageId);
		if (target) return regenerateFrom(target.id);
		const lastUser = [...current].reverse().find((m) => m.role === 'user');
		if (!lastUser) throw new Error('No persisted user turn to regenerate');
		return regenerateFrom(lastUser.id);
	}
	if (run.lastSentContent === null || !run.lastSentThreadId) return;
	if (!(await loadMessages(run.lastSentThreadId, true))) {
		throw new Error('Cannot safely retry until the server conversation reloads');
	}
	if (revision !== navigationRevision) return;
	const threadMessages = messagesCache.get(run.lastSentThreadId) ?? [];
	if (run.lastSentBranch) {
		const target = threadMessages.find((m) => m.id === run.lastSentBranch!.targetId);
		if (!target || target.role !== 'user') {
			throw new Error('The edited message is no longer on the active branch');
		}
		const currentHead = threadMessages.at(-1)?.id ?? null;
		if (currentHead !== run.lastSentBranch.expectedHeadId) {
			throw new Error('Conversation changed after the failed edit; reload before retry');
		}
		if (activeThreadId !== run.lastSentThreadId) return;
		return editAndResend(target.id, run.lastSentContent);
	}
	const expectedIndex = run.lastSentExpectedHeadId
		? threadMessages.findIndex((m) => m.id === run.lastSentExpectedHeadId)
		: -1;
	if (run.lastSentExpectedHeadId && expectedIndex < 0) {
		throw new Error('Conversation head is outside the loaded history; reload before retry');
	}
	const subsequent = threadMessages.slice(expectedIndex + 1);
	const savedUserIndex = subsequent.findIndex(
		(m) =>
			m.role === 'user' &&
			(run.lastSentContent
				? m.content === run.lastSentContent
				: !!run.lastSentFileIds?.length &&
					m.attachments?.length === run.lastSentFileIds.length &&
					m.attachments.every((file, i) => file.fileId === run.lastSentFileIds?.[i]))
	);
	if (savedUserIndex >= 0) {
		if (activeThreadId !== run.lastSentThreadId) return;
		const generatedReply = subsequent.slice(savedUserIndex + 1).find((m) => m.role === 'assistant');
		if (generatedReply) {
			clearStreamingError();
			return;
		}
		return regenerateFrom(subsequent[savedUserIndex].id);
	}
	if (subsequent.length > 0) {
		throw new Error('Conversation changed during the failed request; reload before retry');
	}
	return sendMessage(run.lastSentContent, run.lastSentThreadId, run.lastSentFileIds);
}

function clearOnLogout(): void {
	threadsGeneration++;
	archiveGeneration++;
	isLoadingThreads =
		isLoadingMoreThreads =
		isLoadingArchivedThreads =
		isLoadingMoreArchivedThreads =
			false;
	navigationRevision++;
	for (const run of conversations.values()) run.dispose();
	conversations.clear();
	receipts.clear();
	acknowledging.clear();
	empty.dispose();
	creatingConversation = false;
	isLoadingMessages = false;
	messageLoads.clear();
	branchChanges.clear();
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
	shareOperations.clear();
	threads = [];
	archivedThreads = [];
	activeThreadId = null;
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
	uploadStore.clearAll();
	preferencesStore.clearOnLogout();

	composerBridge.clearOnLogout();
}

async function decide(
	run: Conversation,
	approvalId: string,
	decision: 'APPROVED' | 'REJECTED' | 'CANCELLED',
	trust?: TrustLevel
) {
	const approval = run.pendingApprovals.find((a) => a.approvalId === approvalId);
	if (!approval || approval.submitting) return;
	const revision = run.streamRevision;
	approval.submitting = true;
	approval.decisionError = undefined;
	const result = await confirmDecision(approval, decision, trust);
	if (revision !== run.streamRevision || !run.pendingApprovals.includes(approval)) return;
	if (result === 'unknown') {
		approval.submitting = false;
		approval.decisionError = 'Decision not confirmed. Try again.';
		return;
	}
	run.pendingApprovals = run.pendingApprovals.filter((a) => a.approvalId !== approvalId);
	if (result === 'resolved') return;
	const tc = run.streamingToolCalls.findLast((t) => t.id === approval.toolCallId);
	if (!tc || tc.status !== 'awaiting_approval') return;
	tc.status = decision === 'APPROVED' ? 'running' : 'failed';
	if (decision === 'APPROVED') tc.startedAt = Date.now();
	else {
		tc.completedAt = Date.now();
		tc.error = decision === 'REJECTED' ? 'Rejected by user' : 'Cancelled by user';
	}
}
function approveToolCall(id: string, trust?: TrustLevel) {
	return decide(active, id, 'APPROVED', trust);
}
function rejectToolCall(id: string) {
	return decide(active, id, 'REJECTED');
}
async function cancelAllApprovals() {
	const run = active;
	await Promise.all(run.pendingApprovals.map((a) => decide(run, a.approvalId, 'CANCELLED')));
}
async function cancelAgentTask(): Promise<void> {
	const run = active;
	const revision = run.streamRevision;
	const taskId = run.activeTaskId;
	if (!taskId) return;
	try {
		await cancelAgentTaskApi(taskId);
		if (revision !== run.streamRevision || taskId !== run.activeTaskId) return;
		run.activeTaskState = 'cancelled';
	} catch {
		// best-effort — task may have already completed
	}
}

registerSessionStore(clearOnLogout);

export const chatStore = {
	highestActivity,
	activityFor,
	markVisible,
	retrySync,
	get unreadAnswerId() {
		return activeThreadId ? receipts.get(activeThreadId)?.unreadAnswerId : null;
	},
	markErrorVisible(id: string) {
		if (activeThreadId === id) active.unseenError = false;
	},
	get artifacts() {
		return active.artifacts;
	},
	get threads() {
		return threads;
	},
	get activeThreadId() {
		return activeThreadId;
	},
	get messages() {
		return activeMessages();
	},
	get hasUnsavedResponses() {
		return Array.from(conversations.values()).some((run) => !!run.partial);
	},
	get partial() {
		return active.partial;
	},
	keepPartial,
	discardPartial() {
		if (!active.partial?.saving) active.partial = null;
	},
	get streamingContent() {
		return active.streamingContent;
	},
	get streamingThinking() {
		return active.streamingThinking;
	},
	get streamingToolCalls(): ToolCallInfo[] {
		return active.streamingToolCalls;
	},
	get streamingId() {
		return active.streamingId;
	},
	renderKey(message: ChatMessage) {
		return renderKeys.get(message) ?? message.id;
	},
	get hasLiveStream() {
		return active.running;
	},
	get streamingModelId(): string | null {
		return active.streamingModelId;
	},
	get provenance() {
		return active.provenance;
	},
	get citations() {
		return active.citations;
	},
	get webRequested() {
		return (
			active.webRequested &&
			!active.provenance &&
			active.streamingToolCalls.length === 0 &&
			!active.streamingContent
		);
	},
	get memoryRecalledCount(): number {
		return active.memoryRecalledCount;
	},
	warningForModel,
	get usageModel() {
		return active.usageModel;
	},
	get modelWarning() {
		if (modelStore.isAutoMode) return active.routeWarning;
		const selected = modelStore.resolveEffectiveModelInfo();
		return selected ? warningForModel(selected) : '';
	},
	get lastUsage(): UsageInfo | null {
		return active.lastUsage;
	},
	// Only recover input if reconciliation found no committed user turn.
	recoverAttachments() {
		if (!active.submittedFiles.length || chatStore.unsentContent === null) return;
		uploadStore.restoreReady(active.submittedFiles);
		active.submittedFiles = [];
	},
	get unsentContent() {
		if (
			active.busy ||
			(!active.streamStoppedByUser && active.streamingError?.phase !== 'pre-stream') ||
			active.pendingStop ||
			active.lastSentThreadId !== activeThreadId ||
			active.lastRegenerateMessageId ||
			active.lastSentBranch ||
			active.lastAttemptHadToolActivity
		)
			return null;
		return (activeMessages().at(-1)?.id ?? null) === active.lastSentExpectedHeadId
			? active.lastSentContent
			: null;
	},
	get streamingError(): StreamingErrorInfo | null {
		return active.streamingError;
	},
	get isStopping() {
		return active.cancelling;
	},
	get stopUnconfirmed() {
		return !!active.pendingStop;
	},
	get canRetryStream() {
		return (
			!active.lastAttemptHadToolActivity && !active.busy && active.responsePhase !== 'sync_failed'
		);
	},
	get isSynchronizing() {
		return active.cancelling || active.responsePhase === 'syncing';
	},
	get synchronizationFailed() {
		return active.responsePhase === 'sync_failed';
	},
	get isStreaming() {
		return active.running;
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
		return active.pendingApprovals;
	},
	get activeTaskId(): string | null {
		return active.activeTaskId;
	},
	get activeTaskState(): string | null {
		return active.activeTaskState;
	},
	get taskSteps(): TaskStepInfo[] {
		return active.taskSteps;
	},
	get followUpSuggestions(): string[] {
		return active.followUpSuggestions;
	},
	get phaseStartedAt() {
		return active.phaseStartedAt;
	},
	get responsePhase() {
		return active.pendingApprovals.length ? 'approval' : active.responsePhase;
	},
	get streamStoppedByUser(): boolean {
		return active.streamStoppedByUser;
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
	reviewSharing,
	updateSharing,

	loadArchivedThreads,
	loadMoreArchivedThreads,
	unarchiveThread,
	updateThreadSystemPrompt,
	approveToolCall,
	rejectToolCall,
	cancelAllApprovals,
	cancelAgentTask,
	dismissSuggestions() {
		active.followUpSuggestions = [];
	},
	clearOnLogout
};

function playCompletionSound() {
	if (typeof AudioContext === 'undefined') return;
	try {
		const context = new AudioContext();
		if (context.state !== 'running') {
			void context.close();
			return;
		}
		const tone = context.createOscillator();
		const gain = context.createGain();
		gain.gain.setValueAtTime(0.05, context.currentTime);
		gain.gain.exponentialRampToValueAtTime(0.001, context.currentTime + 0.12);
		tone.connect(gain).connect(context.destination);
		tone.onended = () => void context.close();
		tone.start();
		tone.stop(context.currentTime + 0.13);
	} catch {
		/* Audio may be disabled by browser policy. */
	}
}
