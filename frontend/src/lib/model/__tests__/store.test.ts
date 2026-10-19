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
		post: vi.fn(),
		put: vi.fn(),
		patch: vi.fn(),
		delete: vi.fn()
	}
}));

const { api } = await import('#lib/api/client.ts');
const { modelStore } = await import('../store.svelte.ts');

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
			vi.mocked(api.get).mockResolvedValueOnce(mockModels);
			await modelStore.loadModels();
			expect(api.get).toHaveBeenCalledWith('/api/models');
			expect(modelStore.models).toHaveLength(2);
			expect(modelStore.models[0].id).toBe('gpt-4o');
		});

		it('handles API failure gracefully', async () => {
			vi.mocked(api.get).mockRejectedValueOnce(new Error('Network error'));
			await modelStore.loadModels();
			expect(modelStore.models).toHaveLength(0);
		});

		it('maps response fields to ModelInfo', async () => {
			vi.mocked(api.get).mockResolvedValueOnce(mockModels);
			await modelStore.loadModels();
			const model = modelStore.models[0];
			expect(model.displayName).toBe('GPT-4o');
			expect(model.capabilities).toBe('VISION_INPUT,FUNCTION_CALLING');
			expect(model.defaultModel).toBe(true);
		});
	});

	describe('selectModel', () => {
		it('sets selectedModelId', () => {
			modelStore.selectModel('claude-sonnet');
			expect(modelStore.selectedModelId).toBe('claude-sonnet');
		});
	});

	describe('clearSelection', () => {
		it('resets selectedModelId to null', () => {
			modelStore.selectModel('claude-sonnet');
			modelStore.clearSelection();
			expect(modelStore.selectedModelId).toBeNull();
		});
	});

	describe('clearOnLogout', () => {
		it('resets all state', async () => {
			vi.mocked(api.get).mockResolvedValueOnce(mockModels);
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
			vi.mocked(api.get).mockResolvedValueOnce(mockModels);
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

		it('displayLabel returns default model name when no selection', () => {
			expect(modelStore.displayLabel).toBe('GPT-4o');
		});

		it('displayLabel returns "Select model" when no models loaded', () => {
			modelStore.clearOnLogout();
			expect(modelStore.displayLabel).toBe('Select model');
		});
	});
});
