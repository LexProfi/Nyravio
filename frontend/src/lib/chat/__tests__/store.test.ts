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

import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';

let fetchMock: ReturnType<typeof vi.fn>;

function mockPageResponse<T>(content: T[]) {
	return {
		content,
		totalElements: content.length,
		totalPages: 1,
		number: 0,
		size: 50
	};
}

function mockFetchJson(data: unknown): Response {
	return {
		ok: true,
		status: 200,
		statusText: 'OK',
		json: () => Promise.resolve(data),
		headers: new Headers(),
		redirected: false,
		type: 'basic',
		url: '',
		body: null,
		bodyUsed: false,
		clone: vi.fn(),
		arrayBuffer: vi.fn(),
		blob: vi.fn(),
		formData: vi.fn(),
		text: vi.fn(),
		bytes: vi.fn()
	} as unknown as Response;
}

function mockFetch204(): Response {
	return {
		ok: true,
		status: 204,
		statusText: 'No Content',
		json: vi.fn(),
		headers: new Headers(),
		redirected: false,
		type: 'basic',
		url: '',
		body: null,
		bodyUsed: false,
		clone: vi.fn(),
		arrayBuffer: vi.fn(),
		blob: vi.fn(),
		formData: vi.fn(),
		text: vi.fn(),
		bytes: vi.fn()
	} as unknown as Response;
}

beforeEach(() => {
	vi.resetModules();
	fetchMock = vi.fn();
	vi.stubGlobal('fetch', fetchMock);
	vi.stubGlobal('localStorage', {
		getItem: vi.fn(() => null),
		setItem: vi.fn(),
		removeItem: vi.fn()
	});
});

afterEach(() => {
	vi.unstubAllGlobals();
});

describe('chatStore.loadThreads', () => {
	it('loads threads from API', async () => {
		const threads = [
			{
				id: 't1',
				title: 'First chat',
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T01:00:00Z',
				pinned: false,
				archived: false
			}
		];

		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse(threads)));

		const { chatStore } = await import('../store.svelte');
		await chatStore.loadThreads();

		expect(chatStore.threads).toHaveLength(1);
		expect(chatStore.threads[0].title).toBe('First chat');
	});

	it('handles load failure gracefully', async () => {
		fetchMock.mockRejectedValue(new Error('Network error'));

		const { chatStore } = await import('../store.svelte');
		await chatStore.loadThreads();

		expect(chatStore.threads).toHaveLength(0);
	});

	it('does not double-load while loading', async () => {
		let resolveFirst: ((value: Response) => void) | undefined;
		const firstPromise = new Promise<Response>((r) => {
			resolveFirst = r;
		});

		fetchMock.mockReturnValueOnce(firstPromise);

		const { chatStore } = await import('../store.svelte');
		const load1 = chatStore.loadThreads();
		const load2 = chatStore.loadThreads();

		resolveFirst!(mockFetchJson(mockPageResponse([])));

		await Promise.all([load1, load2]);
		expect(fetchMock).toHaveBeenCalledOnce();
	});
});

describe('chatStore.loadMessages', () => {
	it('loads messages for a thread', async () => {
		const messages = [
			{
				id: 'm1',
				threadId: 't1',
				role: 'user' as const,
				content: 'Hello',
				createdAt: '2026-01-01T00:00:00Z'
			}
		];

		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse(messages)));

		const { chatStore } = await import('../store.svelte');
		await chatStore.setActiveThread('t1');

		expect(chatStore.messages).toHaveLength(1);
		expect(chatStore.messages[0].content).toBe('Hello');
	});

	it('uses cache on second load', async () => {
		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse([])));

		const { chatStore } = await import('../store.svelte');
		await chatStore.setActiveThread('t1');
		await chatStore.setActiveThread('t1');

		const messageFetchCalls = fetchMock.mock.calls.filter(
			(call: unknown[]) => typeof call[0] === 'string' && call[0].includes('/messages')
		);
		expect(messageFetchCalls).toHaveLength(1);
	});
});

describe('chatStore.createThread', () => {
	it('creates thread and adds to list', async () => {
		const newThread = {
			id: 't-new',
			title: null,
			createdAt: '2026-01-01T00:00:00Z',
			updatedAt: '2026-01-01T00:00:00Z',
			archived: false
		};

		fetchMock.mockResolvedValue(mockFetchJson(newThread));

		const { chatStore } = await import('../store.svelte');
		const thread = await chatStore.createThread();

		expect(thread.id).toBe('t-new');
		expect(chatStore.threads).toHaveLength(1);
		expect(chatStore.threads[0].id).toBe('t-new');
	});
});

describe('chatStore.stopStreaming', () => {
	it('is callable without error when not streaming', async () => {
		const { chatStore } = await import('../store.svelte');
		expect(() => chatStore.stopStreaming()).not.toThrow();
	});
});

describe('chatStore.clearOnLogout', () => {
	it('resets all state', async () => {
		const threads = [
			{
				id: 't1',
				title: 'Chat',
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T01:00:00Z',
				archived: false
			}
		];
		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse(threads)));

		const { chatStore } = await import('../store.svelte');
		await chatStore.loadThreads();
		expect(chatStore.threads).toHaveLength(1);

		chatStore.clearOnLogout();

		expect(chatStore.threads).toHaveLength(0);
		expect(chatStore.activeThreadId).toBeNull();
		expect(chatStore.isStreaming).toBe(false);
	});
});

describe('chatStore.archiveThread', () => {
	it('removes thread from list', async () => {
		const threads = [
			{
				id: 't1',
				title: 'Chat',
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T01:00:00Z',
				pinned: false,
				archived: false
			}
		];

		fetchMock
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse(threads)))
			.mockResolvedValueOnce(mockFetchJson(undefined));

		const { chatStore } = await import('../store.svelte');
		await chatStore.loadThreads();
		expect(chatStore.threads).toHaveLength(1);

		await chatStore.archiveThread('t1');
		expect(chatStore.threads).toHaveLength(0);
	});
});

describe('chatStore streaming state', () => {
	it('exposes streamingToolCalls as empty array initially', async () => {
		const { chatStore } = await import('../store.svelte');
		expect(chatStore.streamingToolCalls).toEqual([]);
	});

	it('exposes lastUsage as null initially', async () => {
		const { chatStore } = await import('../store.svelte');
		expect(chatStore.lastUsage).toBeNull();
	});

	it('clearOnLogout resets streaming state', async () => {
		const { chatStore } = await import('../store.svelte');
		chatStore.clearOnLogout();
		expect(chatStore.streamingToolCalls).toEqual([]);
		expect(chatStore.lastUsage).toBeNull();
		expect(chatStore.isStreaming).toBe(false);
	});
});

describe('chatStore.regenerateFrom', () => {
	it('throws when no active thread', async () => {
		const { chatStore } = await import('../store.svelte');
		await expect(chatStore.regenerateFrom('msg-1')).rejects.toThrow('No active thread');
	});

	it('throws when already streaming', async () => {
		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse([])));
		const { chatStore } = await import('../store.svelte');
		await chatStore.setActiveThread('t1');

		const streamingBody = new ReadableStream({
			start(controller) {
				controller.enqueue(new TextEncoder().encode('data: {"choices":[]}\n\n'));
			}
		});

		fetchMock.mockResolvedValue({
			ok: true,
			status: 200,
			headers: new Headers({ 'content-type': 'text/event-stream' }),
			body: streamingBody
		} as unknown as Response);

		const sendPromise = chatStore.sendMessage('hello', 't1');
		await expect(chatStore.regenerateFrom('msg-1')).rejects.toThrow(
			'A message is already being streamed'
		);
		chatStore.stopStreaming();
		await sendPromise.catch(() => {});
	});
});

describe('chatStore.editAndResend', () => {
	it('throws when no active thread', async () => {
		const { chatStore } = await import('../store.svelte');
		await expect(chatStore.editAndResend('msg-1', 'new text')).rejects.toThrow('No active thread');
	});
});

describe('chatStore.renameThread', () => {
	it('updates thread title in local state', async () => {
		const threads = [
			{
				id: 't1',
				title: 'Old title',
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T01:00:00Z',
				pinned: false,
				archived: false
			}
		];

		fetchMock
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse(threads)))
			.mockResolvedValueOnce(mockFetchJson({ ...threads[0], title: 'New title' }));

		const { chatStore } = await import('../store.svelte');
		await chatStore.loadThreads();
		await chatStore.renameThread('t1', 'New title');
		expect(chatStore.threads[0].title).toBe('New title');
	});

	it('reverts on API failure', async () => {
		const threads = [
			{
				id: 't1',
				title: 'Old title',
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T01:00:00Z',
				pinned: false,
				archived: false
			}
		];

		fetchMock
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse(threads)))
			.mockRejectedValueOnce(new Error('Server error'));

		const { chatStore } = await import('../store.svelte');
		await chatStore.loadThreads();
		await chatStore.renameThread('t1', 'New title');
		expect(chatStore.threads[0].title).toBe('Old title');
	});
});

describe('chatStore.togglePinThread', () => {
	it('toggles pin state', async () => {
		const threads = [
			{
				id: 't1',
				title: 'Chat',
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T01:00:00Z',
				pinned: false,
				archived: false
			}
		];

		fetchMock
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse(threads)))
			.mockResolvedValueOnce(mockFetchJson({ ...threads[0], pinned: true }));

		const { chatStore } = await import('../store.svelte');
		await chatStore.loadThreads();
		expect(chatStore.threads[0].pinned).toBe(false);

		await chatStore.togglePinThread('t1');
		expect(chatStore.threads[0].pinned).toBe(true);
	});

	it('reverts on API failure', async () => {
		const threads = [
			{
				id: 't1',
				title: 'Chat',
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T01:00:00Z',
				pinned: false,
				archived: false
			}
		];

		fetchMock
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse(threads)))
			.mockRejectedValueOnce(new Error('Server error'));

		const { chatStore } = await import('../store.svelte');
		await chatStore.loadThreads();
		await chatStore.togglePinThread('t1');
		expect(chatStore.threads[0].pinned).toBe(false);
	});
});

describe('chatStore.pinnedThreads / recentThreads', () => {
	it('splits threads by pinned status', async () => {
		const threads = [
			{
				id: 't1',
				title: 'Pinned',
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T01:00:00Z',
				pinned: true,
				archived: false
			},
			{
				id: 't2',
				title: 'Recent',
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T01:00:00Z',
				pinned: false,
				archived: false
			}
		];

		fetchMock.mockResolvedValueOnce(mockFetchJson(mockPageResponse(threads)));

		const { chatStore } = await import('../store.svelte');
		await chatStore.loadThreads();
		expect(chatStore.pinnedThreads).toHaveLength(1);
		expect(chatStore.pinnedThreads[0].id).toBe('t1');
		expect(chatStore.recentThreads).toHaveLength(1);
		expect(chatStore.recentThreads[0].id).toBe('t2');
	});
});

describe('chatStore.deleteThread', () => {
	it('removes thread from list', async () => {
		const threads = [
			{
				id: 't1',
				title: 'Chat',
				createdAt: '2026-01-01T00:00:00Z',
				updatedAt: '2026-01-01T01:00:00Z',
				pinned: false,
				archived: false
			}
		];

		fetchMock
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse(threads)))
			.mockResolvedValueOnce(mockFetch204());

		const { chatStore } = await import('../store.svelte');
		await chatStore.loadThreads();
		expect(chatStore.threads).toHaveLength(1);

		await chatStore.deleteThread('t1');
		expect(chatStore.threads).toHaveLength(0);
	});
});

describe('chatStore.followUpSuggestions', () => {
	it('starts with empty suggestions', async () => {
		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse([])));
		const { chatStore } = await import('../store.svelte');
		expect(chatStore.followUpSuggestions).toEqual([]);
	});

	it('dismissSuggestions resets to empty', async () => {
		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse([])));
		const { chatStore } = await import('../store.svelte');
		chatStore.dismissSuggestions();
		expect(chatStore.followUpSuggestions).toEqual([]);
	});

	it('clearOnLogout resets followUpSuggestions', async () => {
		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse([])));
		const { chatStore } = await import('../store.svelte');
		chatStore.clearOnLogout();
		expect(chatStore.followUpSuggestions).toEqual([]);
	});

	it('setActiveThread clears suggestions', async () => {
		fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse([])));
		const { chatStore } = await import('../store.svelte');
		await chatStore.setActiveThread('t1');
		expect(chatStore.followUpSuggestions).toEqual([]);
	});
});

describe('sharing a conversation', () => {
	it('keeps lifetime out of rotation and requires review before publishing edits', async () => {
		const { chatStore } = await import('../store.svelte');
		fetchMock.mockResolvedValueOnce(mockFetchJson(mockPageResponse([{ id: 't' }])));
		await chatStore.loadThreads();
		await expect(chatStore.updateSharing('t', 'create')).rejects.toThrow('Review required');
		await expect(chatStore.updateSharing('t', 'update')).rejects.toThrow('Review required');
		fetchMock.mockResolvedValueOnce(mockFetchJson({ shareId: 'replacement' }));
		await chatStore.updateSharing('t', 'reissue', 12);
		const url = String(fetchMock.mock.calls.at(-1)?.[0]);
		expect(url).toContain('action=REISSUE');
		expect(url).not.toContain('expiresInHours');
	});
	it('serializes changes and preserves a newly created link across a stale list response', async () => {
		const { chatStore } = await import('../store.svelte');
		const page = mockPageResponse([{ id: 't', shareId: null }]);
		fetchMock.mockResolvedValueOnce(mockFetchJson(page));
		await chatStore.loadThreads();
		const stale = Promise.withResolvers<Response>();
		const create = Promise.withResolvers<Response>();
		fetchMock.mockReturnValueOnce(stale.promise).mockReturnValueOnce(create.promise);
		const refresh = chatStore.loadThreads();
		const sharing = chatStore.updateSharing('t', 'create', undefined, undefined, false, 'approval');
		await expect(
			chatStore.updateSharing('t', 'create', undefined, undefined, false, 'approval')
		).rejects.toThrow();
		expect(chatStore.shareOperation('t')).toBe('create');
		create.resolve(mockFetchJson({ shareId: 'shared' }));
		expect((await sharing)?.shareId).toBe('shared');
		stale.resolve(mockFetchJson(page));
		await refresh;
		expect(JSON.stringify(chatStore.threads)).not.toContain('shared');
		expect(fetchMock).toHaveBeenCalledTimes(3);
	});
	it('leaves a failed create private and allows another attempt', async () => {
		const { chatStore } = await import('../store.svelte');
		fetchMock.mockResolvedValueOnce(mockFetchJson(mockPageResponse([{ id: 't', shareId: null }])));
		await chatStore.loadThreads();
		fetchMock.mockResolvedValueOnce(mockFetchJson({}));
		await expect(
			chatStore.updateSharing('t', 'create', undefined, undefined, false, 'approval')
		).rejects.toThrow();
		expect(JSON.stringify(chatStore.threads)).not.toContain('shared');
		expect(chatStore.shareOperation('t')).toBeUndefined();
	});
});

describe('conversation boundaries', () => {
	it('recovers the persisted head before continuing after offline reconciliation failed', async () => {
		const { chatStore } = await import('../store.svelte');
		const streaming = await import('../streaming');
		const stream = vi
			.spyOn(streaming, 'streamCompletion')
			.mockImplementation(() => new Promise(() => {}));
		fetchMock.mockResolvedValueOnce(mockFetchJson(mockPageResponse([])));
		await chatStore.setActiveThread('active');
		await chatStore.sendMessage('First', 'active');
		fetchMock.mockRejectedValueOnce(new TypeError('Offline'));
		stream.mock.calls[0][1].onContent('Partial');
		stream.mock.calls[0][1].onError(new TypeError('Disconnected'));
		await vi.waitFor(() => expect(chatStore.isStreaming).toBe(false));
		await vi.waitFor(() => expect(chatStore.isSynchronizing).toBe(false));
		expect(chatStore.partial?.text).toBe('Partial');
		await expect(chatStore.sendMessage('Next', 'active')).rejects.toThrow('unsaved response');
		chatStore.discardPartial();
		const history = Promise.withResolvers<Response>();
		fetchMock.mockReturnValueOnce(history.promise);
		const next = chatStore.sendMessage('Next', 'active');
		expect(stream).toHaveBeenCalledTimes(1);
		history.resolve(
			mockFetchJson(mockPageResponse([{ id: 'stored', role: 'USER', content: 'First' }]))
		);
		await next;
		expect(stream.mock.calls[1][0].auxiliary_fields?.expected_head_id).toBe('stored');
	});

	it.each([undefined, 'project-b'])(
		'creates a separate thread with the selected context %s',
		async (projectId) => {
			const { chatStore } = await import('../store.svelte');
			const { projectStore } = await import('../../projects/store.svelte');
			const streaming = await import('../streaming');
			const stream = vi
				.spyOn(streaming, 'streamCompletion')
				.mockImplementation(() => new Promise(() => {}));
			fetchMock
				.mockResolvedValue(mockFetchJson([]))
				.mockResolvedValueOnce(
					mockFetchJson(mockPageResponse([{ id: 'old-head', role: 'assistant' }]))
				);
			await chatStore.setActiveThread('published');
			projectStore.setContext(
				projectId ? { type: 'project', projectId, projectName: 'Beta' } : { type: 'personal' }
			);
			fetchMock.mockResolvedValueOnce(mockFetchJson({ id: 'private', projectId }));
			expect(await chatStore.startConversation('draft', ['file'])).toBe('private');
			expect(JSON.parse(fetchMock.mock.calls.at(-1)![1].body)).toEqual({
				deferUntilFirstTurn: true,
				projectId
			});
			expect(stream.mock.calls[0][0]).toMatchObject({ chat_id: 'private', file_ids: ['file'] });
			expect(stream.mock.calls[0][0].auxiliary_fields?.create_thread).toBe('true');
			expect(stream.mock.calls[0][0].auxiliary_fields?.new_project_id).toBe(projectId);
			expect(stream.mock.calls[0][0].auxiliary_fields).not.toHaveProperty('expected_head_id');
			const signal = stream.mock.calls[0][2];
			await chatStore.setActiveThread('published');
			expect(signal.aborted).toBe(false);
			expect(chatStore.messages.map((m) => m.id)).toEqual(['old-head']);
			await expect(chatStore.sendMessage('stale', 'private')).rejects.toThrow();
			stream.mockRestore();
		}
	);
	it('rejects duplicate submissions and ignores creation completed after navigation', async () => {
		const { chatStore } = await import('../store.svelte');
		const create = Promise.withResolvers<Response>();
		fetchMock
			.mockReturnValueOnce(create.promise)
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse([])))
			.mockResolvedValue(mockFetchJson([]));
		const pending = chatStore.startConversation('one');
		await expect(chatStore.startConversation('two')).rejects.toThrow();
		expect(fetchMock).toHaveBeenCalledTimes(1);
		await chatStore.setActiveThread('other');
		create.resolve(mockFetchJson({ id: 'late' }));
		expect(await pending).toBeNull();
		expect(chatStore.threads).toHaveLength(0);
		expect(chatStore.activeThreadId).toBe('other');
		expect(chatStore.isStreaming).toBe(false);
	});
	it('keeps newer history if a previous load completes last', async () => {
		const { chatStore } = await import('../store.svelte');
		const old = Promise.withResolvers<Response>();
		fetchMock
			.mockReturnValueOnce(old.promise)
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse([{ id: 'new', role: 'user' }])))
			.mockResolvedValue(mockFetchJson([]));
		const first = chatStore.setActiveThread('t');
		chatStore.beginNewConversation();
		await chatStore.setActiveThread('t');
		old.resolve(mockFetchJson(mockPageResponse([])));
		await first;
		expect(chatStore.messages[0].id).toBe('new');
	});
});

it('unlocks creation after a failure without posting to the previous conversation', async () => {
	const { chatStore } = await import('../store.svelte');
	fetchMock.mockResolvedValueOnce(new Response('{}', { status: 409 }));
	await expect(chatStore.startConversation('Private draft')).rejects.toThrow();
	expect(chatStore.isCreatingConversation).toBe(false);
	expect(fetchMock).toHaveBeenCalledTimes(1);
	expect(chatStore.isStreaming).toBe(false);
});

describe('branch activation', () => {
	it('serializes activation and leaves the displayed history intact on rejection', async () => {
		const { chatStore } = await import('../store.svelte');
		fetchMock
			.mockResolvedValueOnce(mockFetchJson(mockPageResponse([{ id: 'a', role: 'assistant' }])))
			.mockResolvedValue(mockFetchJson([]));
		await chatStore.setActiveThread('t');
		const activation = Promise.withResolvers<Response>();
		fetchMock.mockClear().mockReturnValueOnce(activation.promise);
		const first = chatStore.switchToBranch('t', 'b');
		await chatStore.switchToBranch('t', 'c');
		expect(fetchMock).toHaveBeenCalledTimes(1);
		expect(chatStore.isSwitchingBranch).toBe(true);
		activation.resolve(new Response('{}', { status: 409 }));
		await expect(first).rejects.toThrow();
		expect(chatStore.isSwitchingBranch).toBe(false);
		expect(chatStore.messages[0].id).toBe('a');
	});
});

it('discards a pending history response after deletion and leaves a different chat active', async () => {
	const { chatStore } = await import('../store.svelte');
	const pending = Promise.withResolvers<Response>();
	fetchMock.mockReturnValueOnce(pending.promise).mockResolvedValueOnce(mockFetch204());
	const loading = chatStore.setActiveThread('removed');
	await chatStore.deleteThread('removed');
	pending.resolve(mockFetchJson(mockPageResponse([{ id: 'late', role: 'user' }])));
	expect(await loading).toBe(false);
	expect(chatStore.activeThreadId).toBeNull();
	fetchMock
		.mockResolvedValueOnce(mockFetchJson(mockPageResponse([{ id: 'current', role: 'user' }])))
		.mockResolvedValue(mockFetchJson([]));
	await chatStore.setActiveThread('current');
	await chatStore.deleteThread('other');
	expect(chatStore.activeThreadId).toBe('current');
	expect(chatStore.messages[0].id).toBe('current');
	fetchMock.mockResolvedValueOnce(new Response('{}', { status: 409 }));
	await expect(chatStore.deleteThread('current')).rejects.toThrow();
	expect(chatStore.activeThreadId).toBe('current');
	expect(chatStore.messages[0].id).toBe('current');
});

it('refreshes previously loaded pages after restore and ignores a stale next page', async () => {
	const { chatStore } = await import('../store.svelte');
	const page = (number: number, id: string) =>
		mockFetchJson({ ...mockPageResponse([{ id }]), number, totalPages: 3 });
	const late = Promise.withResolvers<Response>();
	fetchMock
		.mockResolvedValueOnce(page(0, 'first'))
		.mockResolvedValueOnce(page(1, 'second'))
		.mockReturnValueOnce(late.promise)
		.mockResolvedValueOnce(mockFetch204())
		.mockResolvedValueOnce(page(0, 'restored'))
		.mockResolvedValueOnce(page(1, 'first'));
	await chatStore.loadThreads();
	await chatStore.loadMoreThreads();
	const loading = chatStore.loadMoreThreads();
	await chatStore.unarchiveThread('restored');
	late.resolve(page(2, 'stale'));
	await loading;
	expect(chatStore.threads.map((t) => t.id)).toEqual(['restored', 'first']);
	fetchMock.mockResolvedValueOnce(page(2, 'second'));
	await chatStore.loadMoreThreads();
	expect(chatStore.threads.map((t) => t.id)).toEqual(['restored', 'first', 'second']);
});

it('does not retry an uncommitted first turn after its project is archived', async () => {
	const { chatStore } = await import('../store.svelte');
	const { projectStore } = await import('../../projects/store.svelte');
	const streaming = await import('../streaming');
	const stream = vi
		.spyOn(streaming, 'streamCompletion')
		.mockImplementation(() => new Promise(() => {}));
	const project = { id: 'bay', name: 'Bay', archived: false };
	fetchMock.mockResolvedValueOnce(mockFetchJson(project));
	await projectStore.loadProject('bay');
	projectStore.setContext({ type: 'project', projectId: 'bay', projectName: 'Bay' });
	fetchMock.mockResolvedValueOnce(mockFetchJson({ id: 'draft', projectId: 'bay' }));
	expect(await chatStore.startConversation('Keep this')).toBe('draft');
	fetchMock.mockResolvedValueOnce(new Response('{}', { status: 404 }));
	stream.mock.calls[0][1].onError(new Error('Unavailable'));
	await vi.waitFor(() => expect(chatStore.isStreaming).toBe(false));
	await vi.waitFor(() => expect(chatStore.isSynchronizing).toBe(false));
	expect(chatStore.unsentContent).toBe('Keep this');
	fetchMock.mockResolvedValueOnce(mockFetchJson({ ...project, archived: true }));
	await projectStore.archiveProject('bay');
	expect(projectStore.activeContext.type).toBe('personal');
	await expect(chatStore.createThread('bay')).rejects.toThrow(/archived/);
	fetchMock.mockResolvedValueOnce(new Response('{}', { status: 404 }));
	await expect(chatStore.retryLastMessage()).rejects.toThrow(/archived/);
	expect(stream).toHaveBeenCalledTimes(1);
	expect(chatStore.unsentContent).toBe('Keep this');
	stream.mockRestore();
});

it('aborts a deleted stream without sending a cancellation for the removed turn', async () => {
	const { chatStore } = await import('../store.svelte');
	const streaming = await import('../streaming');
	const stream = vi
		.spyOn(streaming, 'streamCompletion')
		.mockImplementation(() => new Promise(() => {}));
	fetchMock
		.mockResolvedValueOnce(mockFetchJson(mockPageResponse([])))
		.mockResolvedValue(mockFetchJson([]));
	await chatStore.setActiveThread('old');
	await chatStore.sendMessage('In flight', 'old');
	const signal = stream.mock.calls[0][2];
	fetchMock.mockClear();
	await chatStore.deleteThread('old');
	expect(signal.aborted).toBe(true);
	expect(chatStore.activeThreadId).toBeNull();
	expect(chatStore.isStreaming).toBe(false);
	expect(fetchMock).toHaveBeenCalledTimes(1);
	stream.mockRestore();
});

it('keeps an incoming title when an older conversation list finishes later', async () => {
	const { eventStore } = await import('../../events/store.svelte');
	const subscribe = vi.spyOn(eventStore, 'subscribe');
	const { chatStore } = await import('../store.svelte');
	fetchMock.mockResolvedValueOnce(mockFetchJson(mockPageResponse([{ id: 't1', title: null }])));
	const load = chatStore.loadThreads();
	const handler = subscribe.mock.calls.find(([name]) => name === 'thread.title_updated')![1];
	handler({
		id: '1',
		type: 'thread.title_updated',
		timestamp: new Date().toISOString(),
		payload: { threadId: 't1', title: 'Saved question' }
	});
	await load;
	expect(chatStore.threads[0].title).toBe('Saved question');
	subscribe.mockRestore();
});

it('keeps the original waiting clock and ignores superseded callbacks', async () => {
	const { chatStore } = await import('../store.svelte');
	const stream = vi
		.spyOn(await import('../streaming'), 'streamCompletion')
		.mockImplementation(() => new Promise(() => {}));
	fetchMock.mockResolvedValue(mockFetchJson(mockPageResponse([])));
	vi.useFakeTimers();
	try {
		await chatStore.setActiveThread('clock');
		await chatStore.sendMessage('first', 'clock');
		const cb = stream.mock.calls[0][1];
		cb.onModelResolved?.('registered');
		vi.advanceTimersByTime(25000);
		await chatStore.setActiveThread('other');
		expect(chatStore.responsePhase).toBe('idle');
		vi.advanceTimersByTime(5001);
		await chatStore.setActiveThread('clock');
		expect(chatStore.responsePhase).toBe('slow');
		expect(chatStore.streamingModelId).toBe('registered');
		chatStore.stopStreaming();
		expect(chatStore.isSynchronizing).toBe(true);
		await expect(chatStore.sendMessage('new turn', 'clock')).rejects.toThrow(
			'A message is already being streamed'
		);
		cb.onContent('late');
		expect(chatStore.streamingContent).toBe('');
		expect(chatStore.responsePhase).toBe('idle');
		expect(stream).toHaveBeenCalledTimes(1);
	} finally {
		chatStore.clearOnLogout();
		vi.useRealTimers();
		stream.mockRestore();
	}
});

it('keeps the latest receipt across cache eviction, stale events and a late acknowledgement', async () => {
	const { eventStore } = await import('../../events/store.svelte');
	const subscribe = vi.spyOn(eventStore, 'subscribe');
	const { chatStore } = await import('../store.svelte');
	fetchMock.mockImplementation(() => Promise.resolve(mockFetchJson(mockPageResponse([]))));
	await chatStore.loadThreads();
	const receive = subscribe.mock.calls.find(([name]) => name === 'thread.read_state')![1];
	const deliver = (readRevision: number, unreadAnswerId: string) =>
		receive({
			id: String(readRevision),
			type: 'thread.read_state',
			timestamp: new Date().toISOString(),
			payload: { threadId: 'first', readRevision, unreadAnswerId }
		});
	await chatStore.setActiveThread('first');
	deliver(1, 'a');
	const ack = Promise.withResolvers<Response>();
	fetchMock.mockReturnValueOnce(ack.promise);
	const pending = chatStore.markVisible('first', 'a');
	deliver(3, 'b');
	ack.resolve(mockFetchJson({ readRevision: 2, unreadAnswerId: null }));
	await pending;
	deliver(2, '');
	expect(chatStore.unreadAnswerId).toBe('b');
	for (let i = 0; i < 26; i++) await chatStore.setActiveThread('other' + i);
	expect(chatStore.activityFor('first')).toBe('unread');
	deliver(4, '');
	deliver(3, 'b');
	expect(chatStore.activityFor('first')).toBeNull();
	chatStore.clearOnLogout();
	expect(chatStore.activityFor('first')).toBeNull();
	subscribe.mockRestore();
});

it('routes decisions by call within the original stream and retains an unconfirmed decision', async () => {
	const { chatStore } = await import('../store.svelte');
	const stream = vi
		.spyOn(await import('../streaming'), 'streamCompletion')
		.mockImplementation(() => new Promise(() => {}));
	const submit = vi
		.spyOn(await import('../../personalToolServers/approvalApi'), 'submitApprovalDecision')
		.mockRejectedValueOnce(new Error('offline'))
		.mockResolvedValue(undefined);
	fetchMock.mockImplementation(() => Promise.resolve(mockFetchJson(mockPageResponse([]))));
	await chatStore.setActiveThread('one');
	await chatStore.sendMessage('do both', 'one');
	const cb = stream.mock.calls[0][1];
	for (const i of [0, 1]) {
		cb.onToolCall?.(i, 'call' + i, 'same', '{}');
		expect(chatStore.streamingToolCalls[i].status).toBe('pending');
		cb.onToolStarted?.('call' + i);
		expect(chatStore.streamingToolCalls[i].status).toBe('running');
		cb.onApprovalRequired?.({
			toolCallId: 'call' + i,
			approvalId: 'a' + i,
			toolName: 'same',
			toolDescription: null,
			arguments: '{}',
			serverName: 'server',
			isPersonal: true
		});
	}
	await chatStore.setActiveThread('two');
	expect(chatStore.activityFor('one')).toBe('approval');
	await chatStore.setActiveThread('one');
	await chatStore.approveToolCall('a1');
	expect(chatStore.pendingApprovals[1].decisionError).toBeTruthy();
	expect(chatStore.streamingToolCalls.map((t) => t.status)).toEqual([
		'awaiting_approval',
		'awaiting_approval'
	]);
	await Promise.all([chatStore.approveToolCall('a1'), chatStore.approveToolCall('a1')]);
	expect(submit).toHaveBeenCalledTimes(2);
	expect(chatStore.streamingToolCalls.map((t) => t.status)).toEqual([
		'awaiting_approval',
		'running'
	]);
	await chatStore.cancelAllApprovals();
	expect(chatStore.streamingToolCalls.map((t) => t.status)).toEqual(['failed', 'running']);
	expect(chatStore.activityFor('one')).toBe('running');
	chatStore.clearOnLogout();
	cb.onContent('late');
	expect(chatStore.activityFor('one')).toBeNull();
	stream.mockRestore();
	submit.mockRestore();
});

it('retains reasoning and one task step across navigation, then ignores late task events after Stop', async () => {
	const { chatStore } = await import('../store.svelte');
	const stream = vi
		.spyOn(await import('../streaming'), 'streamCompletion')
		.mockImplementation(() => new Promise(() => {}));
	fetchMock.mockImplementation(() => Promise.resolve(mockFetchJson(mockPageResponse([]))));
	await chatStore.setActiveThread('one');
	await chatStore.sendMessage('investigate', 'one');
	const cb = stream.mock.calls[0][1];
	cb.onThinking('progress');
	cb.onUsage({ promptTokens: 100, completionTokens: 12, reasoningTokens: 5 });
	cb.onUsage({ promptTokens: 130, completionTokens: 10, cacheReadTokens: 50 });
	expect(chatStore.lastUsage).toEqual({
		promptTokens: 130,
		completionTokens: 10,
		cacheReadTokens: 50,
		totalTokens: 140,
		reportedTokens: 252,
		totals: { promptTokens: 230, completionTokens: 22, reasoningTokens: 5, cacheReadTokens: 50 },
		partial: { reasoningTokens: true, cacheReadTokens: true, cacheWriteTokens: true }
	});
	await chatStore.setActiveThread('two');
	expect(chatStore.streamingThinking).toBe('');
	const task = { taskId: 'task', state: 'running' };
	cb.onTaskStarted?.(task);
	const step = { taskId: 'task', step: 1, type: 'execute', status: 'running' };
	cb.onTaskStep?.(step);
	cb.onTaskStarted?.(task);
	cb.onTaskStep?.({ ...step, status: 'completed' });
	cb.onTaskStateChange?.({ ...task, state: 'waiting_for_approval' });
	expect(chatStore.activityFor('one')).toBe('approval');
	await chatStore.setActiveThread('three');
	await chatStore.setActiveThread('one');
	expect(chatStore.streamingThinking).toBe('progress');
	expect(chatStore.taskSteps).toHaveLength(1);
	expect(chatStore.taskSteps[0].status).toBe('completed');
	cb.onTaskStateChange?.(task);
	expect(chatStore.activityFor('one')).toBe('running');
	chatStore.stopStreaming();
	expect(chatStore.lastUsage?.reportedTokens).toBe(252);
	expect(chatStore.lastUsage?.totalTokens).toBeUndefined();
	expect(chatStore.lastUsage?.partial?.completionTokens).toBe(true);
	cb.onTaskStarted?.(task);
	cb.onTaskStep?.(step);
	expect(chatStore.activityFor('one')).toBeNull();
	expect(chatStore.taskSteps).toHaveLength(0);
	expect(stream).toHaveBeenCalledTimes(1);
	chatStore.clearOnLogout();
	stream.mockRestore();
});

it.each([409, 'network', 'timeout'])(
	'keeps Stop pending after %s even when history is readable',
	async (failure) => {
		const { chatStore } = await import('../store.svelte');
		const stream = vi
			.spyOn(await import('../streaming'), 'streamCompletion')
			.mockImplementation(() => new Promise(() => {}));
		const attempts: string[] = [];
		fetchMock.mockImplementation(async (url: string) => {
			if (url.endsWith('/cancel')) {
				attempts.push(url);
				if (attempts.length === 1) {
					if (failure === 'network') throw new TypeError('offline');
					if (failure === 'timeout') throw new DOMException('timeout', 'TimeoutError');
					return new Response(null, { status: 409 });
				}
				return mockFetch204();
			}
			return mockFetchJson(mockPageResponse([]));
		});
		try {
			await chatStore.setActiveThread('one');
			await chatStore.sendMessage('report', 'one');
			const callbacks = stream.mock.calls[0][1];
			callbacks.onContent('unfinished');
			chatStore.stopStreaming();
			chatStore.stopStreaming();
			await vi.waitFor(() => expect(chatStore.synchronizationFailed).toBe(true));
			expect(chatStore.streamingError).toBeNull();
			expect(chatStore.stopUnconfirmed).toBe(true);
			await expect(chatStore.sendMessage('next', 'one')).rejects.toThrow();
			await chatStore.setActiveThread('two');
			expect(chatStore.synchronizationFailed).toBe(false);
			await chatStore.setActiveThread('one');
			expect(chatStore.synchronizationFailed).toBe(true);
			expect(attempts).toHaveLength(1);
			await chatStore.retrySync();
			expect(attempts).toEqual([attempts[0], attempts[0]]);
			expect(chatStore.synchronizationFailed).toBe(false);
			expect(chatStore.messages).toHaveLength(0);
			expect(chatStore.partial?.text).toBe('unfinished');
			await expect(chatStore.sendMessage('next', 'one')).rejects.toThrow('unsaved response');
			await expect(chatStore.regenerateFrom('previous')).rejects.toThrow('unsaved response');
			await expect(chatStore.editAndResend('previous', 'edit')).rejects.toThrow('unsaved response');
			await expect(chatStore.switchToBranch('one', 'sibling')).rejects.toThrow('unsaved response');
			expect(stream).toHaveBeenCalledTimes(1);
			chatStore.discardPartial();
			await chatStore.sendMessage('next', 'one');
			callbacks.onContent('late');
			expect(chatStore.streamingContent).toBe('');
			expect(stream).toHaveBeenCalledTimes(2);
		} finally {
			chatStore.clearOnLogout();
			stream.mockRestore();
		}
	}
);
