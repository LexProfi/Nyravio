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

import { describe, it, expect, vi, beforeEach } from 'vitest';

vi.mock('#lib/api/client.ts', () => ({
	api: {
		get: vi.fn(),
		getWithHeaders: vi.fn(),
		post: vi.fn(),
		put: vi.fn(),
		patch: vi.fn(),
		delete: vi.fn()
	}
}));

vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: {
		createSessionGuard: () => ({ isValid: () => true, signal: new AbortController().signal })
	}
}));

vi.mock('#lib/notifications/store.svelte.ts', () => ({
	notificationStore: {
		add: vi.fn(),
		get notifications() {
			return [];
		},
		get visible() {
			return [];
		},
		get unreadCount() {
			return 0;
		},
		markRead: vi.fn(),
		markAllRead: vi.fn(),
		dismiss: vi.fn(),
		clearOnLogout: vi.fn()
	}
}));

const { api } = await import('#lib/api/client.ts');
const { notificationStore } = await import('#lib/notifications/store.svelte.ts');
const { modelStore } = await import('../store.svelte.ts');

function pagedResponse(data: unknown[]) {
	return { data, headers: new Headers() };
}

const mockModels = [
	{
		id: 'gpt-4o',
		displayName: 'GPT-4o',
		shortDescription: 'Fast multimodal model',
		baseModelId: 'gpt-4o',
		capabilities: 'VISION_INPUT,FUNCTION_CALLING',
		contextWindow: 128000,
		maxOutputTokens: 16384,
		costTier: 'standard',
		iconBadge: null,
		defaultModel: true,
		pinned: false,
		displayOrder: 0
	},
	{
		id: 'claude-sonnet',
		displayName: 'Claude Sonnet',
		shortDescription: 'Balanced model',
		baseModelId: 'claude-3-5-sonnet',
		capabilities: 'REASONING_TRACE,FUNCTION_CALLING',
		contextWindow: 200000,
		maxOutputTokens: 8192,
		costTier: 'standard',
		iconBadge: null,
		defaultModel: false,
		pinned: true,
		displayOrder: 1
	}
];

describe('modelStore', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		modelStore.clearOnLogout();
	});

	describe('loadModels', () => {
		it('fetches models from API and stores them', async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			expect(api.getWithHeaders).toHaveBeenCalledWith('/api/models');
			expect(modelStore.models).toHaveLength(2);
			expect(modelStore.models[0].id).toBe('gpt-4o');
		});

		it('handles API failure gracefully', async () => {
			vi.mocked(api.getWithHeaders).mockRejectedValueOnce(new Error('Network error'));
			await modelStore.loadModels();
			expect(modelStore.models).toHaveLength(0);
		});

		it('guards against concurrent loadModels calls', async () => {
			let resolveFirst: (v: unknown) => void;
			const firstCall = new Promise<{ data: unknown; headers: Headers }>(
				(r) => (resolveFirst = r as (v: unknown) => void)
			);
			vi.mocked(api.getWithHeaders).mockReturnValueOnce(firstCall);

			const p1 = modelStore.loadModels();
			const p2 = modelStore.loadModels();

			resolveFirst!(pagedResponse(mockModels));
			await p1;
			await p2;

			expect(api.getWithHeaders).toHaveBeenCalledTimes(1);
		});

		it('maps response fields to ModelInfo', async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			const model = modelStore.models[0];
			expect(model.displayName).toBe('GPT-4o');
			expect(model.capabilities).toBe('VISION_INPUT,FUNCTION_CALLING');
			expect(model.defaultModel).toBe(true);
		});

		it('coalesces null capabilities to empty string', async () => {
			const modelsWithNullCaps = [{ ...mockModels[0], capabilities: null }];
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(modelsWithNullCaps));
			await modelStore.loadModels();
			expect(modelStore.models[0].capabilities).toBe('');
		});
	});

	describe('selectModel', () => {
		it('sets selectedModelId for a valid model', async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			modelStore.selectModel('claude-sonnet');
			expect(modelStore.selectedModelId).toBe('claude-sonnet');
		});

		it('ignores selection of unknown model id', async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			modelStore.selectModel('nonexistent-model');
			expect(modelStore.selectedModelId).toBeNull();
		});

		it('selectedModel returns null for a stale selectedModelId after model reload', async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			modelStore.selectModel('gpt-4o');
			expect(modelStore.selectedModel?.id).toBe('gpt-4o');

			// Clear and reload with a set that excludes gpt-4o
			modelStore.clearOnLogout();
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse([mockModels[1]]));
			await modelStore.loadModels();

			// selectedModelId was reset by clearOnLogout, so selectedModel is null
			expect(modelStore.selectedModel).toBeNull();
		});
	});

	describe('clearSelection', () => {
		it('resets selectedModelId to null', async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			modelStore.selectModel('claude-sonnet');
			modelStore.clearSelection();
			expect(modelStore.selectedModelId).toBeNull();
		});
	});

	describe('clearOnLogout', () => {
		it('clears in-memory preferences even when browser storage rejects every write', () => {
			const denied = () => {
				throw new DOMException('Unavailable', 'SecurityError');
			};
			vi.stubGlobal('localStorage', { setItem: denied, removeItem: denied });
			try {
				modelStore.setGroupingMode('alphabetical');
				modelStore.setPersonalDefault('model-a');
				modelStore.setAutoRouting(false);
				expect(modelStore.personalDefaultModelId).toBe('model-a');
				modelStore.clearOnLogout();
				expect(modelStore.personalDefaultModelId).toBeNull();
				expect(modelStore.groupingMode).toBe('flat');
				expect(modelStore.autoRoutingEnabled).toBe(true);
			} finally {
				vi.unstubAllGlobals();
			}
		});

		it('resets all state', async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			modelStore.selectModel('gpt-4o');
			modelStore.clearOnLogout();
			expect(modelStore.models).toHaveLength(0);
			expect(modelStore.selectedModelId).toBeNull();
			expect(modelStore.isLoading).toBe(false);
		});
	});

	describe('derived getters', () => {
		beforeEach(async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
		});

		it('selectedModel returns null when nothing selected', () => {
			expect(modelStore.selectedModel).toBeNull();
		});

		it('selectedModel returns the model when selected', () => {
			modelStore.selectModel('claude-sonnet');
			expect(modelStore.selectedModel?.id).toBe('claude-sonnet');
		});

		it('defaultModel returns the model with defaultModel=true', () => {
			expect(modelStore.defaultModel?.id).toBe('gpt-4o');
		});

		it('displayLabel returns selected model name when selected', () => {
			modelStore.selectModel('claude-sonnet');
			expect(modelStore.displayLabel).toBe('Claude Sonnet');
		});

		it('displayLabel returns "Auto" when auto mode with no resolution', () => {
			modelStore.enableAutoMode();
			expect(modelStore.displayLabel).toBe('Auto');
		});

		it('displayLabel returns resolved model name in auto mode', () => {
			modelStore.enableAutoMode();
			modelStore.setAutoResolvedModel('claude-sonnet');
			expect(modelStore.displayLabel).toBe('Claude Sonnet');
		});

		it('displayLabel returns personal default when manual mode', () => {
			modelStore.setAutoRouting(false);
			modelStore.setPersonalDefault('claude-sonnet');
			expect(modelStore.displayLabel).toBe('Claude Sonnet');
		});

		it('displayLabel returns default model name when no selection and no personal default', () => {
			modelStore.setAutoRouting(false);
			expect(modelStore.displayLabel).toBe('GPT-4o');
		});

		it('displayLabel returns "Auto" when no models loaded (auto mode default)', () => {
			modelStore.clearOnLogout();
			expect(modelStore.displayLabel).toBe('Auto');
		});

		it('displayLabel returns "Select model" when no models and manual mode', () => {
			modelStore.clearOnLogout();
			modelStore.setAutoRouting(false);
			expect(modelStore.displayLabel).toBe('Select model');
		});
	});

	describe('auto-routing', () => {
		beforeEach(async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
		});

		it('defaults to auto-routing enabled', () => {
			expect(modelStore.autoRoutingEnabled).toBe(true);
		});

		it('isAutoMode is true when auto-routing enabled and no selection', () => {
			expect(modelStore.isAutoMode).toBe(true);
		});

		it('isAutoMode is false when a model is explicitly selected', () => {
			modelStore.selectModel('claude-sonnet');
			expect(modelStore.isAutoMode).toBe(false);
		});

		it('isAutoMode is false when auto-routing disabled', () => {
			modelStore.setAutoRouting(false);
			expect(modelStore.isAutoMode).toBe(false);
		});

		it('setAutoRouting(false) disables auto mode', () => {
			modelStore.setAutoRouting(false);
			expect(modelStore.autoRoutingEnabled).toBe(false);
		});

		it('setAutoRouting(true) clears autoResolvedModelId', () => {
			modelStore.setAutoResolvedModel('gpt-4o');
			modelStore.setAutoRouting(true);
			expect(modelStore.autoResolvedModelId).toBeNull();
		});

		it('enableAutoMode sets auto-routing and clears selection', () => {
			modelStore.selectModel('claude-sonnet');
			modelStore.setAutoRouting(false);
			modelStore.enableAutoMode();
			expect(modelStore.autoRoutingEnabled).toBe(true);
			expect(modelStore.selectedModelId).toBeNull();
		});

		it('setAutoResolvedModel stores resolved model id', () => {
			modelStore.setAutoResolvedModel('gpt-4o');
			expect(modelStore.autoResolvedModelId).toBe('gpt-4o');
		});
	});

	describe('personal default model', () => {
		beforeEach(async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
		});

		it('defaults to null', () => {
			expect(modelStore.personalDefaultModelId).toBeNull();
		});

		it('setPersonalDefault stores the model id', () => {
			modelStore.setPersonalDefault('claude-sonnet');
			expect(modelStore.personalDefaultModelId).toBe('claude-sonnet');
		});

		it('clearPersonalDefault resets to null', () => {
			modelStore.setPersonalDefault('claude-sonnet');
			modelStore.clearPersonalDefault();
			expect(modelStore.personalDefaultModelId).toBeNull();
		});

		it('personalDefaultModel returns ModelInfo for valid id', () => {
			modelStore.setPersonalDefault('claude-sonnet');
			expect(modelStore.personalDefaultModel?.id).toBe('claude-sonnet');
		});

		it('personalDefaultModel returns null for invalid id', () => {
			modelStore.setPersonalDefault('nonexistent');
			expect(modelStore.personalDefaultModel).toBeNull();
		});

		it('personalDefaultModel returns null when not set', () => {
			expect(modelStore.personalDefaultModel).toBeNull();
		});
	});

	describe('resolveEffectiveModel', () => {
		beforeEach(async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
		});

		it('returns default model in auto mode', () => {
			expect(modelStore.resolveEffectiveModel()).toBe('gpt-4o');
		});

		it('returns selected model when manually selected', () => {
			modelStore.setAutoRouting(false);
			modelStore.selectModel('claude-sonnet');
			expect(modelStore.resolveEffectiveModel()).toBe('claude-sonnet');
		});

		it('falls back to personal default when no selection', () => {
			modelStore.setAutoRouting(false);
			modelStore.setPersonalDefault('claude-sonnet');
			expect(modelStore.resolveEffectiveModel()).toBe('claude-sonnet');
		});

		it('falls back to tenant default when no personal default', () => {
			modelStore.setAutoRouting(false);
			expect(modelStore.resolveEffectiveModel()).toBe('gpt-4o');
		});

		it('falls back to first model when no defaults', async () => {
			modelStore.clearOnLogout();
			const noDefault = mockModels.map((m) => ({ ...m, defaultModel: false }));
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(noDefault));
			await modelStore.loadModels();
			modelStore.setAutoRouting(false);
			expect(modelStore.resolveEffectiveModel()).toBe('gpt-4o');
		});

		it('returns undefined when no models and manual mode', () => {
			modelStore.clearOnLogout();
			modelStore.setAutoRouting(false);
			expect(modelStore.resolveEffectiveModel()).toBeUndefined();
		});

		it('skips stale personal default in fallback chain', () => {
			modelStore.setAutoRouting(false);
			modelStore.setPersonalDefault('nonexistent');
			expect(modelStore.resolveEffectiveModel()).toBe('gpt-4o');
		});
	});

	describe('syncFromPreferences', () => {
		beforeEach(async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
		});

		it('syncs autoRoutingEnabled from preferences', () => {
			modelStore.syncFromPreferences({
				autoRoutingEnabled: false,
				personalDefaultModelId: null,
				customInstructions: null,
				verbosity: null,
				formality: null,
				codeStyle: null,
				preferredResponseLanguage: null,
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
			});
			expect(modelStore.autoRoutingEnabled).toBe(false);
		});

		it('syncs personalDefaultModelId from preferences', () => {
			modelStore.syncFromPreferences({
				autoRoutingEnabled: null,
				personalDefaultModelId: 'claude-sonnet',
				customInstructions: null,
				verbosity: null,
				formality: null,
				codeStyle: null,
				preferredResponseLanguage: null,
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
			});
			expect(modelStore.personalDefaultModelId).toBe('claude-sonnet');
		});

		it('does not change autoRouting when preferences value is null', () => {
			modelStore.setAutoRouting(false);
			modelStore.syncFromPreferences({
				autoRoutingEnabled: null,
				personalDefaultModelId: null,
				customInstructions: null,
				verbosity: null,
				formality: null,
				codeStyle: null,
				preferredResponseLanguage: null,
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
			});
			expect(modelStore.autoRoutingEnabled).toBe(false);
		});
	});

	describe('stale personal default detection', () => {
		it('fires notification for stale personal default', async () => {
			modelStore.clearOnLogout();
			modelStore.setPersonalDefault('removed-model');
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			expect(notificationStore.add).toHaveBeenCalledWith(
				expect.objectContaining({
					severity: 'warning',
					title: 'Default model unavailable'
				})
			);
		});

		it('does not fire notification when personal default exists', async () => {
			modelStore.clearOnLogout();
			modelStore.setPersonalDefault('gpt-4o');
			vi.mocked(notificationStore.add).mockClear();
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			expect(notificationStore.add).not.toHaveBeenCalled();
		});

		it('does not fire notification when no personal default set', async () => {
			modelStore.clearOnLogout();
			vi.mocked(notificationStore.add).mockClear();
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			expect(notificationStore.add).not.toHaveBeenCalled();
		});
	});

	describe('clearOnLogout with model preferences', () => {
		it('resets auto-routing state', async () => {
			vi.mocked(api.getWithHeaders).mockResolvedValueOnce(pagedResponse(mockModels));
			await modelStore.loadModels();
			modelStore.setAutoRouting(false);
			modelStore.setPersonalDefault('gpt-4o');
			modelStore.setAutoResolvedModel('claude-sonnet');
			modelStore.clearOnLogout();
			expect(modelStore.autoRoutingEnabled).toBe(true);
			expect(modelStore.personalDefaultModelId).toBeNull();
			expect(modelStore.autoResolvedModelId).toBeNull();
		});
	});
});
