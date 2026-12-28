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
	let _isLoading = false;
	const models = [
		{
			id: 'gpt-4o',
			displayName: 'GPT-4o',
			shortDescription: 'Fast multimodal',
			longDescription: null,
			baseModelId: 'gpt-4o',
			providerConnectionId: null,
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
			longDescription: null,
			baseModelId: 'claude-3-5-sonnet',
			providerConnectionId: null,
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
			longDescription: null,
			baseModelId: 'gemini-pro',
			providerConnectionId: null,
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

	const _pinnedModelIds = new Set<string>();
	let _groupingMode = 'flat';
	let _autoRoutingEnabled = true;
	let _personalDefaultModelId: string | null = null;
	let _autoResolvedModelId: string | null = null;

	return {
		modelStore: {
			get models() {
				return models;
			},
			get selectedModelId() {
				return _selectedModelId;
			},
			get isLoading() {
				return _isLoading;
			},
			set _testIsLoading(v: boolean) {
				_isLoading = v;
			},
			get selectedModel() {
				if (!_selectedModelId) return null;
				return models.find((m) => m.id === _selectedModelId) ?? null;
			},
			get defaultModel() {
				return models.find((m) => m.defaultModel) ?? null;
			},
			get displayLabel() {
				if (_autoRoutingEnabled && !_selectedModelId) {
					if (_autoResolvedModelId) {
						const r = models.find((m) => m.id === _autoResolvedModelId);
						if (r) return r.displayName;
					}
					return 'Auto';
				}
				if (_selectedModelId) {
					const m = models.find((m) => m.id === _selectedModelId);
					if (m) return m.displayName;
				}
				const def = models.find((m) => m.defaultModel);
				if (def) return def.displayName;
				return 'Select model';
			},
			get pinnedModelIds() {
				return _pinnedModelIds;
			},
			get groupingMode() {
				return _groupingMode;
			},
			get autoRoutingEnabled() {
				return _autoRoutingEnabled;
			},
			get personalDefaultModelId() {
				return _personalDefaultModelId;
			},
			get isAutoMode() {
				return _autoRoutingEnabled && !_selectedModelId;
			},
			get autoResolvedModelId() {
				return _autoResolvedModelId;
			},
			get personalDefaultModel() {
				if (!_personalDefaultModelId) return null;
				return models.find((m) => m.id === _personalDefaultModelId) ?? null;
			},
			selectModel: vi.fn((id: string) => {
				_selectedModelId = id;
			}),
			clearSelection: vi.fn(() => {
				_selectedModelId = null;
			}),
			togglePin: vi.fn((id: string) => {
				if (_pinnedModelIds.has(id)) {
					_pinnedModelIds.delete(id);
					return false;
				}
				_pinnedModelIds.add(id);
				return true;
			}),
			isPinned: vi.fn((id: string) => _pinnedModelIds.has(id)),
			setGroupingMode: vi.fn((mode: string) => {
				_groupingMode = mode;
			}),
			enableAutoMode: vi.fn(() => {
				_autoRoutingEnabled = true;
				_selectedModelId = null;
			}),
			setAutoRouting: vi.fn((enabled: boolean) => {
				_autoRoutingEnabled = enabled;
			}),
			setPersonalDefault: vi.fn((id: string) => {
				_personalDefaultModelId = id;
			}),
			clearPersonalDefault: vi.fn(() => {
				_personalDefaultModelId = null;
			}),
			setAutoResolvedModel: vi.fn((id: string) => {
				_autoResolvedModelId = id;
			}),
			resolveEffectiveModel: vi.fn(() => {
				if (_autoRoutingEnabled) return undefined;
				return _selectedModelId ?? _personalDefaultModelId ?? 'gpt-4o';
			}),
			syncFromPreferences: vi.fn(),
			loadModels: vi.fn(),
			clearOnLogout: vi.fn(),
			_testPinModel(id: string) {
				_pinnedModelIds.add(id);
			},
			_resetTestState() {
				_selectedModelId = null;
				_isLoading = false;
				_pinnedModelIds.clear();
				_groupingMode = 'flat';
				_autoRoutingEnabled = true;
				_personalDefaultModelId = null;
				_autoResolvedModelId = null;
			}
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
		// eslint-disable-next-line @typescript-eslint/no-explicit-any -- test-only helper on mock
		(modelStore as Record<string, any>)._resetTestState();
	});

	it('renders trigger button with Auto label in auto mode', () => {
		render(ModelPicker);
		expect(screen.getByText('Auto')).toBeTruthy();
	});

	it('has aria-haspopup and aria-expanded on trigger', () => {
		render(ModelPicker);
		const trigger = screen.getByLabelText('Select model');
		expect(trigger.getAttribute('aria-haspopup')).toBe('dialog');
		expect(trigger.getAttribute('aria-expanded')).toBe('false');
	});

	it('exposes an accessible combobox linked to the options list', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const searchInput = screen.getByRole('combobox');
		expect(searchInput.getAttribute('aria-controls')).toBe('model-picker-options');
		expect(searchInput.getAttribute('aria-expanded')).toBe('true');
		expect(screen.getByRole('listbox').id).toBe('model-picker-options');
	});

	it('hides advanced capability filters and grouping until requested', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		expect(screen.queryByText('By Capability')).toBeNull();
		const disclosure = screen.getByRole('button', { name: /Filters & sorting/ });
		expect(disclosure.getAttribute('aria-expanded')).toBe('false');
		await fireEvent.click(disclosure);
		expect(disclosure.getAttribute('aria-expanded')).toBe('true');
		expect(screen.getByText('By Capability')).toBeTruthy();
	});

	it('shows pinned favorites only once in the model list', async () => {
		// eslint-disable-next-line @typescript-eslint/no-explicit-any -- test-only hook
		(modelStore as Record<string, any>)._testPinModel('claude-sonnet');
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		expect(screen.getByText('Favorites')).toBeTruthy();
		const claudeOptions = screen
			.getAllByRole('option')
			.filter((el) => el.textContent?.includes('Claude Sonnet'));
		expect(claudeOptions).toHaveLength(1);
	});

	it('uses a nonmodal desktop dialog with accessible search', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const dialog = screen.getByRole('dialog', { name: 'Model picker' });
		expect(dialog.getAttribute('aria-modal')).toBe('false');
		const input = screen.getByRole('combobox');
		expect(input.getAttribute('aria-controls')).toBe('model-picker-options');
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
		const options = screen.getAllByRole('option');
		// auto entry + 1 matched model
		expect(options).toHaveLength(2);
		expect(options[1].textContent).toContain('Claude Sonnet');
		expect(screen.queryByText('Gemini Pro')).toBeNull();
	});

	it('shows the base model ID when it is the only search match', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const searchInput = screen.getByPlaceholderText('Search models...');
		await fireEvent.input(searchInput, { target: { value: '3-5' } });

		const options = screen.getAllByRole('option');
		expect(options).toHaveLength(2);
		expect(options[1].textContent).toContain('Claude Sonnet');
		expect(options[1].textContent).toContain('claude-3-5-sonnet');
	});

	it('shows "No models match your search" for unmatched search', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const searchInput = screen.getByPlaceholderText('Search models...');
		await fireEvent.input(searchInput, { target: { value: 'llama' } });
		expect(screen.getByText('No models match your search')).toBeTruthy();
	});

	it('closes on Escape key', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		expect(screen.getByPlaceholderText('Search models...')).toBeTruthy();
		await fireEvent.keyDown(window, { key: 'Escape' });
		expect(screen.queryByPlaceholderText('Search models...')).toBeNull();
	});

	it('calls selectModel when model item is clicked', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const options = screen.getAllByRole('option');
		// options[0] is auto entry, options[1] is first model
		await fireEvent.click(options[1]);
		expect(modelStore.selectModel).toHaveBeenCalled();
	});

	it('closes dropdown after selection', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const options = screen.getAllByRole('option');
		await fireEvent.click(options[1]);
		expect(screen.queryByPlaceholderText('Search models...')).toBeNull();
	});

	it('sets aria-expanded to true when open', async () => {
		render(ModelPicker);
		const trigger = screen.getByLabelText('Select model');
		await fireEvent.click(trigger);
		expect(trigger.getAttribute('aria-expanded')).toBe('true');
	});

	it('navigates down with ArrowDown through auto and models', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const options = screen.getAllByRole('option');
		// options[0]=auto, options[1..3]=models

		// First ArrowDown: auto entry focused
		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		expect(options[0].classList.contains('focused')).toBe(true);

		// Second ArrowDown: first model
		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		expect(options[1].classList.contains('focused')).toBe(true);

		// Third: second model
		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		expect(options[2].classList.contains('focused')).toBe(true);

		// Fourth: third model
		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		expect(options[3].classList.contains('focused')).toBe(true);

		// Fifth: wraps to auto
		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		expect(options[0].classList.contains('focused')).toBe(true);
	});

	it('navigates up with ArrowUp and wraps around', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const options = screen.getAllByRole('option');

		// First ArrowUp from NO_FOCUS: last model
		await fireEvent.keyDown(window, { key: 'ArrowUp' });
		expect(options[3].classList.contains('focused')).toBe(true);

		await fireEvent.keyDown(window, { key: 'ArrowUp' });
		expect(options[2].classList.contains('focused')).toBe(true);
	});

	it('selects focused model on Enter', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));

		// ArrowDown twice: auto entry, then first model
		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		await fireEvent.keyDown(window, { key: 'Enter' });

		expect(modelStore.selectModel).toHaveBeenCalled();
		expect(screen.queryByPlaceholderText('Search models...')).toBeNull();
	});

	it('Enter on auto entry calls enableAutoMode', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));

		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		await fireEvent.keyDown(window, { key: 'Enter' });

		expect(modelStore.enableAutoMode).toHaveBeenCalled();
	});

	it('Home key moves focus to auto entry', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const options = screen.getAllByRole('option');

		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		await fireEvent.keyDown(window, { key: 'Home' });

		expect(options[0].classList.contains('focused')).toBe(true);
	});

	it('End key moves focus to last model item', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const options = screen.getAllByRole('option');

		await fireEvent.keyDown(window, { key: 'End' });
		expect(options[3].classList.contains('focused')).toBe(true);
	});

	it('does not crash ArrowDown on empty filtered list', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const searchInput = screen.getByPlaceholderText('Search models...');
		await fireEvent.input(searchInput, { target: { value: 'zzzzz' } });

		await fireEvent.keyDown(window, { key: 'ArrowDown' });
		await fireEvent.keyDown(window, { key: 'ArrowUp' });
		expect(screen.getByText('No models match your search')).toBeTruthy();
	});

	it('shows aria-live empty state', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		const searchInput = screen.getByPlaceholderText('Search models...');
		await fireEvent.input(searchInput, { target: { value: 'nonexistent' } });
		const empty = screen.getByText('No models match your search');
		expect(empty.getAttribute('role')).toBe('status');
		expect(empty.getAttribute('aria-live')).toBe('polite');
	});

	it('resets search between open cycles', async () => {
		render(ModelPicker);
		const trigger = screen.getByLabelText('Select model');

		await fireEvent.click(trigger);
		const searchInput = screen.getByPlaceholderText('Search models...');
		await fireEvent.input(searchInput, { target: { value: 'claude' } });
		await fireEvent.keyDown(window, { key: 'Escape' });

		await fireEvent.click(trigger);
		const newSearch = screen.getByPlaceholderText('Search models...');
		expect((newSearch as HTMLInputElement).value).toBe('');
		expect(screen.getAllByRole('option')).toHaveLength(4);
	});

	it('Enter with no focused item is a no-op', async () => {
		render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));

		await fireEvent.keyDown(window, { key: 'Enter' });

		expect(modelStore.selectModel).not.toHaveBeenCalled();
		expect(screen.getByPlaceholderText('Search models...')).toBeTruthy();
	});

	it('shows a spinner while loading the first snapshot', async () => {
		const empty = vi.spyOn(modelStore, 'models', 'get').mockReturnValue([]);
		try {
			Object.assign(modelStore, { _testIsLoading: true });
			const { container } = render(ModelPicker);
			await fireEvent.click(screen.getByLabelText('Select model'));
			expect(container.querySelector('.picker-loading')).toBeTruthy();
			expect(screen.queryAllByRole('option')).toHaveLength(0);
		} finally {
			empty.mockRestore();
		}
	});

	it('retains available options during a background refresh', async () => {
		Object.assign(modelStore, { _testIsLoading: true });
		const { container } = render(ModelPicker);
		await fireEvent.click(screen.getByLabelText('Select model'));
		expect(container.querySelector('.picker-loading')).toBeNull();
		expect(screen.getByText('GPT-4o')).toBeTruthy();
	});
});
