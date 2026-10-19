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

// @vitest-environment jsdom
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/svelte';
import ModelPicker from '../ModelPicker.svelte';

vi.mock('#lib/model/store.svelte.ts', () => {
	let _selectedModelId: string | null = null;
	const models = [
		{
			id: 'gpt-4o',
			displayName: 'GPT-4o',
			shortDescription: 'Fast multimodal',
			baseModelId: 'gpt-4o',
			capabilities: 'VISION_INPUT',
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
			shortDescription: 'Balanced',
			baseModelId: 'claude-3-5-sonnet',
			capabilities: 'REASONING_TRACE',
			contextWindow: 200000,
			maxOutputTokens: 8192,
			costTier: 'standard',
			iconBadge: null,
			defaultModel: false,
			pinned: true,
			displayOrder: 1
		},
		{
			id: 'gemini-pro',
			displayName: 'Gemini Pro',
			shortDescription: 'Google model',
			baseModelId: 'gemini-pro',
			capabilities: '',
			contextWindow: 100000,
			maxOutputTokens: 8192,
			costTier: 'standard',
			iconBadge: null,
			defaultModel: false,
			pinned: false,
			displayOrder: 2
		}
	];

	return {
		modelStore: {
			get models() {
				return models;
			},
			get selectedModelId() {
				return _selectedModelId;
			},
			get isLoading() {
				return false;
			},
			get selectedModel() {
				if (!_selectedModelId) return null;
				return models.find((m) => m.id === _selectedModelId) ?? null;
			},
			get defaultModel() {
				return models.find((m) => m.defaultModel) ?? null;
			},
			get displayLabel() {
				if (_selectedModelId) {
					const m = models.find((m) => m.id === _selectedModelId);
					if (m) return m.displayName;
				}
				const def = models.find((m) => m.defaultModel);
				if (def) return def.displayName;
				return 'Select model';
			},
			selectModel: vi.fn((id: string) => {
				_selectedModelId = id;
			}),
			clearSelection: vi.fn(() => {
				_selectedModelId = null;
			}),
			loadModels: vi.fn(),
			clearOnLogout: vi.fn()
		}
	};
});

vi.mock('#lib/stores/breakpoint.svelte.ts', () => ({
	breakpointStore: {
		get isCompact() {
			return false;
		},
		get current() {
			return 'expanded';
		},
		get hasPersistentSidebar() {
			return true;
		}
	}
}));

const { modelStore } = await import('#lib/model/store.svelte.ts');

describe('ModelPicker', () => {
	beforeEach(() => {
		vi.clearAllMocks();
	});

	it('renders trigger button with model name', () => {
		render(ModelPicker);
		expect(screen.getByText('GPT-4o')).toBeTruthy();
	});

	it('has aria-haspopup and aria-expanded on trigger', () => {
		render(ModelPicker);
		const trigger = screen.getByLabelText('Select model');
		expect(trigger.getAttribute('aria-haspopup')).toBe('listbox');
		expect(trigger.getAttribute('aria-expanded')).toBe('false');
	});

	it('opens dropdown on trigger click', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		expect(screen.getByPlaceholderText('Search models...')).toBeTruthy();
	});

	it('shows all models in dropdown', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		expect(screen.getByText('Claude Sonnet')).toBeTruthy();
		expect(screen.getByText('Gemini Pro')).toBeTruthy();
	});

	it('filters models by search query', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const searchInput = screen.getByPlaceholderText('Search models...');
		await fireEvent.input(searchInput, { target: { value: 'claude' } });
		expect(screen.getByText('Claude Sonnet')).toBeTruthy();
		const options = screen.getAllByRole('option');
		expect(options).toHaveLength(1);
		expect(screen.queryByText('Gemini Pro')).toBeNull();
	});

	it('shows "No models found" for unmatched search', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const searchInput = screen.getByPlaceholderText('Search models...');
		await fireEvent.input(searchInput, { target: { value: 'llama' } });
		expect(screen.getByText('No models found')).toBeTruthy();
	});

	it('closes on Escape key', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		expect(screen.getByPlaceholderText('Search models...')).toBeTruthy();
		await fireEvent.keyDown(window, { key: 'Escape' });
		expect(screen.queryByPlaceholderText('Search models...')).toBeNull();
	});

	it('calls selectModel when item is clicked', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const options = screen.getAllByRole('option');
		await fireEvent.click(options[0]);
		expect(modelStore.selectModel).toHaveBeenCalled();
	});

	it('closes dropdown after selection', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const options = screen.getAllByRole('option');
		await fireEvent.click(options[0]);
		expect(screen.queryByPlaceholderText('Search models...')).toBeNull();
	});

	it('sets aria-expanded to true when open', async () => {
		render(ModelPicker);
		const trigger = screen.getByLabelText('Select model');
		await fireEvent.click(trigger);
		expect(trigger.getAttribute('aria-expanded')).toBe('true');
	});
});
