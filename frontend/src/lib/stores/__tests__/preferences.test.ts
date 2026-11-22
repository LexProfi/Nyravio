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

const MOCK_PREFS = {
	customInstructions: 'Be concise',
	verbosity: 'CONCISE' as const,
	formality: 'NEUTRAL' as const,
	codeStyle: 'STANDARD' as const,
	preferredResponseLanguage: 'en',
	autoRoutingEnabled: true,
	personalDefaultModelId: null,
	sendBehavior: null,
	messageFontSize: null,
	codeBlockTheme: null,
	autoTitleEnabled: null,
	autoScrollEnabled: null,
	notificationSound: null,
	thinkingBlockDefault: null,
	notifySharedConversation: null,
	notifySystemAnnouncements: null,
	notifyQuotaWarnings: null,
	customKeybindings: null,
	maxCustomInstructionsLength: 2000
};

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

describe('preferencesStore', () => {
	it('starts with default preferences', async () => {
		const { preferencesStore } = await import('../preferences.svelte');
		expect(preferencesStore.preferences.customInstructions).toBeNull();
		expect(preferencesStore.preferences.verbosity).toBeNull();
		expect(preferencesStore.isLoading).toBe(false);
		expect(preferencesStore.loaded).toBe(false);
	});

	it('loads preferences from API', async () => {
		fetchMock.mockResolvedValue(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();
		expect(preferencesStore.preferences.customInstructions).toBe('Be concise');
		expect(preferencesStore.preferences.verbosity).toBe('CONCISE');
		expect(preferencesStore.loaded).toBe(true);
	});

	it('handles load failure gracefully', async () => {
		fetchMock.mockRejectedValue(new Error('Network error'));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();
		expect(preferencesStore.loaded).toBe(false);
		expect(preferencesStore.isLoading).toBe(false);
	});

	it('updates preferences via API', async () => {
		const updated = { ...MOCK_PREFS, verbosity: 'DETAILED' as const };
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		fetchMock.mockResolvedValueOnce(mockFetchJson(updated));
		await preferencesStore.update({ verbosity: 'DETAILED' });
		expect(preferencesStore.preferences.verbosity).toBe('DETAILED');
		expect(preferencesStore.lastSavedAt).not.toBeNull();
	});

	it('reverts on update failure', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		fetchMock.mockRejectedValueOnce(new Error('Server error'));
		await preferencesStore.update({ verbosity: 'DETAILED' });
		expect(preferencesStore.preferences.verbosity).toBe('CONCISE');
		expect(preferencesStore.saveError).toBe('Failed to save preferences');
	});

	it('resets preferences via DELETE', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		fetchMock.mockResolvedValueOnce(mockFetch204());
		await preferencesStore.reset();
		expect(preferencesStore.preferences.customInstructions).toBeNull();
		expect(preferencesStore.preferences.verbosity).toBeNull();
	});

	it('reverts on reset failure', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		fetchMock.mockRejectedValueOnce(new Error('Server error'));
		await preferencesStore.reset();
		expect(preferencesStore.preferences.verbosity).toBe('CONCISE');
		expect(preferencesStore.saveError).toBe('Failed to reset preferences');
	});

	it('sets isSaving during update', async () => {
		let resolveFetch: (v: Response) => void;
		const fetchPromise = new Promise<Response>((r) => (resolveFetch = r));

		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		fetchMock.mockReturnValueOnce(fetchPromise);
		const updatePromise = preferencesStore.update({ verbosity: 'DETAILED' });
		expect(preferencesStore.isSaving).toBe(true);

		resolveFetch!(mockFetchJson({ ...MOCK_PREFS, verbosity: 'DETAILED' }));
		await updatePromise;
		expect(preferencesStore.isSaving).toBe(false);
	});

	it('clearOnLogout resets all state', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();
		preferencesStore.clearOnLogout();
		expect(preferencesStore.preferences.customInstructions).toBeNull();
		expect(preferencesStore.loaded).toBe(false);
		expect(preferencesStore.lastSavedAt).toBeNull();
	});

	it('prevents concurrent loads', async () => {
		fetchMock.mockResolvedValue(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		const p1 = preferencesStore.load();
		const p2 = preferencesStore.load();
		await Promise.all([p1, p2]);
		expect(fetchMock).toHaveBeenCalledTimes(1);
	});

	it('loads autoRoutingEnabled from API', async () => {
		fetchMock.mockResolvedValue(mockFetchJson({ ...MOCK_PREFS, autoRoutingEnabled: false }));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();
		expect(preferencesStore.preferences.autoRoutingEnabled).toBe(false);
	});

	it('loads personalDefaultModelId from API', async () => {
		fetchMock.mockResolvedValue(mockFetchJson({ ...MOCK_PREFS, personalDefaultModelId: 'gpt-4o' }));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();
		expect(preferencesStore.preferences.personalDefaultModelId).toBe('gpt-4o');
	});

	it('defaults new fields to null', async () => {
		const { preferencesStore } = await import('../preferences.svelte');
		expect(preferencesStore.preferences.autoRoutingEnabled).toBeNull();
		expect(preferencesStore.preferences.personalDefaultModelId).toBeNull();
	});

	it('handles null autoRoutingEnabled from API as null', async () => {
		fetchMock.mockResolvedValue(mockFetchJson({ ...MOCK_PREFS, autoRoutingEnabled: null }));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();
		expect(preferencesStore.preferences.autoRoutingEnabled).toBeNull();
	});

	it('updates autoRoutingEnabled via API', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		const updated = { ...MOCK_PREFS, autoRoutingEnabled: false };
		fetchMock.mockResolvedValueOnce(mockFetchJson(updated));
		await preferencesStore.update({ autoRoutingEnabled: false });
		expect(preferencesStore.preferences.autoRoutingEnabled).toBe(false);
	});

	it('updates personalDefaultModelId via API', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		const updated = { ...MOCK_PREFS, personalDefaultModelId: 'claude-sonnet' };
		fetchMock.mockResolvedValueOnce(mockFetchJson(updated));
		await preferencesStore.update({ personalDefaultModelId: 'claude-sonnet' });
		expect(preferencesStore.preferences.personalDefaultModelId).toBe('claude-sonnet');
	});

	it('resets new fields on clearOnLogout', async () => {
		fetchMock.mockResolvedValueOnce(
			mockFetchJson({ ...MOCK_PREFS, autoRoutingEnabled: false, personalDefaultModelId: 'x' })
		);
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();
		preferencesStore.clearOnLogout();
		expect(preferencesStore.preferences.autoRoutingEnabled).toBeNull();
		expect(preferencesStore.preferences.personalDefaultModelId).toBeNull();
	});

	it('defaults chat preference fields to null', async () => {
		const { preferencesStore } = await import('../preferences.svelte');
		expect(preferencesStore.preferences.sendBehavior).toBeNull();
		expect(preferencesStore.preferences.messageFontSize).toBeNull();
		expect(preferencesStore.preferences.codeBlockTheme).toBeNull();
		expect(preferencesStore.preferences.autoTitleEnabled).toBeNull();
		expect(preferencesStore.preferences.autoScrollEnabled).toBeNull();
		expect(preferencesStore.preferences.notificationSound).toBeNull();
		expect(preferencesStore.preferences.thinkingBlockDefault).toBeNull();
	});

	it('loads chat preferences from API', async () => {
		fetchMock.mockResolvedValue(
			mockFetchJson({
				...MOCK_PREFS,
				sendBehavior: 'MODIFIER_SENDS',
				messageFontSize: 'LARGE',
				codeBlockTheme: 'DARK',
				autoTitleEnabled: true,
				autoScrollEnabled: false,
				notificationSound: true,
				thinkingBlockDefault: 'ALWAYS_EXPANDED'
			})
		);
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();
		expect(preferencesStore.preferences.sendBehavior).toBe('MODIFIER_SENDS');
		expect(preferencesStore.preferences.messageFontSize).toBe('LARGE');
		expect(preferencesStore.preferences.codeBlockTheme).toBe('DARK');
		expect(preferencesStore.preferences.autoTitleEnabled).toBe(true);
		expect(preferencesStore.preferences.autoScrollEnabled).toBe(false);
		expect(preferencesStore.preferences.notificationSound).toBe(true);
		expect(preferencesStore.preferences.thinkingBlockDefault).toBe('ALWAYS_EXPANDED');
	});

	it('updates sendBehavior via API', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		const updated = { ...MOCK_PREFS, sendBehavior: 'ENTER_SENDS' as const };
		fetchMock.mockResolvedValueOnce(mockFetchJson(updated));
		await preferencesStore.update({ sendBehavior: 'ENTER_SENDS' });
		expect(preferencesStore.preferences.sendBehavior).toBe('ENTER_SENDS');
	});

	it('resets chat preferences on clearOnLogout', async () => {
		fetchMock.mockResolvedValueOnce(
			mockFetchJson({
				...MOCK_PREFS,
				sendBehavior: 'MODIFIER_SENDS',
				notificationSound: true,
				thinkingBlockDefault: 'ALWAYS_COLLAPSED'
			})
		);
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();
		preferencesStore.clearOnLogout();
		expect(preferencesStore.preferences.sendBehavior).toBeNull();
		expect(preferencesStore.preferences.notificationSound).toBeNull();
		expect(preferencesStore.preferences.thinkingBlockDefault).toBeNull();
	});

	// --- Concurrency / queue tests ---

	it('merges consecutive PUTs when first is in-flight', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		// First PUT — will stay in-flight
		let resolveFirst: (v: Response) => void;
		const firstPut = new Promise<Response>((r) => (resolveFirst = r));
		fetchMock.mockReturnValueOnce(firstPut);

		const p1 = preferencesStore.update({ verbosity: 'DETAILED' });
		expect(preferencesStore.isSaving).toBe(true);

		// Second PUT while first is in-flight — queues and returns immediately
		preferencesStore.update({ formality: 'FORMAL' });

		// Optimistic: both changes visible immediately
		expect(preferencesStore.preferences.verbosity).toBe('DETAILED');
		expect(preferencesStore.preferences.formality).toBe('FORMAL');

		// Set up mock for queued PUT BEFORE resolving first — drainQueue
		// fires in the finally block of the first doSave.
		fetchMock.mockResolvedValueOnce(
			mockFetchJson({ ...MOCK_PREFS, verbosity: 'DETAILED', formality: 'FORMAL' })
		);

		// Resolve first PUT — this also drains the queue
		resolveFirst!(mockFetchJson({ ...MOCK_PREFS, verbosity: 'DETAILED' }));
		await p1;

		// Verify merged state persisted
		expect(preferencesStore.preferences.verbosity).toBe('DETAILED');
		expect(preferencesStore.preferences.formality).toBe('FORMAL');
		expect(preferencesStore.isSaving).toBe(false);
	});

	it('reset supersedes queued PUT', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		// First PUT in-flight
		let resolveFirst: (v: Response) => void;
		const firstPut = new Promise<Response>((r) => (resolveFirst = r));
		fetchMock.mockReturnValueOnce(firstPut);

		const p1 = preferencesStore.update({ verbosity: 'DETAILED' });

		// Reset while PUT is in-flight — queues and returns immediately
		preferencesStore.reset();

		// Optimistic reset applied: values should be defaults
		expect(preferencesStore.preferences.verbosity).toBeNull();
		expect(preferencesStore.preferences.customInstructions).toBeNull();

		// Set up mock for queued DELETE BEFORE resolving first PUT
		fetchMock.mockResolvedValueOnce(mockFetch204());

		// Resolve first PUT — drainQueue will fire the queued reset
		resolveFirst!(mockFetchJson({ ...MOCK_PREFS, verbosity: 'DETAILED' }));
		await p1;

		// All values reset
		expect(preferencesStore.preferences.verbosity).toBeNull();
		expect(preferencesStore.preferences.customInstructions).toBeNull();
		expect(preferencesStore.isSaving).toBe(false);
	});

	it('PUT after reset queues correctly', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		// Reset in-flight
		let resolveReset: (v: Response) => void;
		const resetPromise = new Promise<Response>((r) => (resolveReset = r));
		fetchMock.mockReturnValueOnce(resetPromise);

		const pReset = preferencesStore.reset();

		// Optimistic reset
		expect(preferencesStore.preferences.verbosity).toBeNull();

		// PUT while reset is in-flight — should NOT be silently dropped
		// (the update during a queued reset is ignored because reset supersedes)
		const pPut = preferencesStore.update({ verbosity: 'DETAILED' });

		// Resolve reset
		resolveReset!(mockFetch204());
		await pReset;
		await pPut;

		// After reset, state should be default (reset supersedes the PUT that came after)
		expect(preferencesStore.isSaving).toBe(false);
	});

	it('failed PUT rolls back then succeeds on queued retry', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		// First PUT will fail
		let rejectFirst: (e: Error) => void;
		const firstPut = new Promise<Response>((_, r) => (rejectFirst = r));
		fetchMock.mockReturnValueOnce(firstPut);

		const p1 = preferencesStore.update({ verbosity: 'DETAILED' });

		// Second PUT while first is in-flight — queues and returns immediately
		preferencesStore.update({ formality: 'FORMAL' });

		// Optimistic values visible
		expect(preferencesStore.preferences.verbosity).toBe('DETAILED');
		expect(preferencesStore.preferences.formality).toBe('FORMAL');

		// Set up mock for queued PUT BEFORE failing the first
		fetchMock.mockResolvedValueOnce(mockFetchJson({ ...MOCK_PREFS, formality: 'FORMAL' }));

		// Fail the first PUT — rollback + drainQueue fires the queued PUT
		rejectFirst!(new Error('Server error'));
		await p1;

		// formality persisted, verbosity rolled back to original
		expect(preferencesStore.preferences.formality).toBe('FORMAL');
		expect(preferencesStore.preferences.verbosity).toBe('CONCISE');
		expect(preferencesStore.isSaving).toBe(false);
	});

	it('clearOnLogout cancels in-flight save', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		const { authService } = await import('../../auth/service.svelte');
		await preferencesStore.load();

		// PUT in-flight
		let resolveFirst: (v: Response) => void;
		const firstPut = new Promise<Response>((r) => (resolveFirst = r));
		fetchMock.mockReturnValueOnce(firstPut);

		const p1 = preferencesStore.update({ verbosity: 'DETAILED' });

		// Logout during save — advance session to invalidate guards, then clear store
		void authService.logout();
		preferencesStore.clearOnLogout();

		expect(preferencesStore.preferences.verbosity).toBeNull();
		expect(preferencesStore.isSaving).toBe(false);
		expect(preferencesStore.loaded).toBe(false);

		// Resolve the orphaned PUT — session guard should prevent state corruption
		resolveFirst!(mockFetchJson({ ...MOCK_PREFS, verbosity: 'DETAILED' }));
		await p1;

		// State should remain clean after logout
		expect(preferencesStore.preferences.verbosity).toBeNull();
		expect(preferencesStore.loaded).toBe(false);
	});

	it('handles HTTP 401 with session expired error', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		// Simulate 401 response
		fetchMock.mockResolvedValueOnce({
			ok: false,
			status: 401,
			statusText: 'Unauthorized',
			json: () => Promise.resolve({ message: 'Unauthorized' }),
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
		} as unknown as Response);

		await preferencesStore.update({ verbosity: 'DETAILED' });

		// Should rollback and show session-expired error
		expect(preferencesStore.preferences.verbosity).toBe('CONCISE');
		expect(preferencesStore.saveError).toContain('Session expired');
	});

	it('rapid updates merge into single queued PUT', async () => {
		fetchMock.mockResolvedValueOnce(mockFetchJson(MOCK_PREFS));
		const { preferencesStore } = await import('../preferences.svelte');
		await preferencesStore.load();

		// First PUT in-flight
		let resolveFirst: (v: Response) => void;
		const firstPut = new Promise<Response>((r) => (resolveFirst = r));
		fetchMock.mockReturnValueOnce(firstPut);

		const p1 = preferencesStore.update({ verbosity: 'DETAILED' });

		// Rapid successive updates while in-flight — all queue and merge
		preferencesStore.update({ formality: 'FORMAL' });
		preferencesStore.update({ codeStyle: 'VERBOSE' });
		preferencesStore.update({ formality: 'CASUAL' }); // overwrites formality

		// Optimistic: latest values visible
		expect(preferencesStore.preferences.verbosity).toBe('DETAILED');
		expect(preferencesStore.preferences.formality).toBe('CASUAL');
		expect(preferencesStore.preferences.codeStyle).toBe('VERBOSE');

		// Set up mock for the merged queued PUT BEFORE resolving first
		fetchMock.mockResolvedValueOnce(
			mockFetchJson({
				...MOCK_PREFS,
				verbosity: 'DETAILED',
				formality: 'CASUAL',
				codeStyle: 'VERBOSE'
			})
		);

		// Resolve first PUT — drainQueue fires the single merged PUT
		resolveFirst!(mockFetchJson({ ...MOCK_PREFS, verbosity: 'DETAILED' }));
		await p1;

		expect(preferencesStore.preferences.formality).toBe('CASUAL');
		expect(preferencesStore.preferences.codeStyle).toBe('VERBOSE');
		expect(preferencesStore.isSaving).toBe(false);

		// Only 3 fetches total: load GET + first PUT + merged queued PUT
		// (4 updates should produce at most 2 PUTs due to merging)
		const putCalls = fetchMock.mock.calls.filter((call: unknown[]) => {
			const opts = call[1] as { method?: string } | undefined;
			return opts?.method === 'PUT';
		});
		expect(putCalls.length).toBeLessThanOrEqual(2);
	});
});
