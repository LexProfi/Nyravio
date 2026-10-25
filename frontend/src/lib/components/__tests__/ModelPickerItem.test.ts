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
import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/svelte';
import ModelPickerItem from '../ModelPickerItem.svelte';
import type { ModelInfo } from '#lib/model/types.ts';

function makeModel(overrides: Partial<ModelInfo> = {}): ModelInfo {
	return {
		id: 'model-1',
		displayName: 'GPT-4o',
		shortDescription: 'Fast multimodal model',
		longDescription: null,
		baseModelId: 'gpt-4o',
		providerConnectionId: null,
		capabilities: '',
		contextWindow: 128000,
		maxOutputTokens: 16384,
		costTier: 'standard',
		iconBadge: null,
		defaultModel: false,
		pinned: false,
		displayOrder: 0,
		...overrides
	};
}

describe('ModelPickerItem', () => {
	it('renders the model display name', () => {
		render(ModelPickerItem, { model: makeModel(), onselect: vi.fn() });
		expect(screen.getByText('GPT-4o')).toBeTruthy();
	});

	it('renders the short description', () => {
		render(ModelPickerItem, { model: makeModel(), onselect: vi.fn() });
		expect(screen.getByText('Fast multimodal model')).toBeTruthy();
	});

	it('shows Default label when defaultModel is true', () => {
		render(ModelPickerItem, {
			model: makeModel({ defaultModel: true }),
			onselect: vi.fn()
		});
		expect(screen.getByText('Default')).toBeTruthy();
	});

	it('does not show Default label when defaultModel is false', () => {
		render(ModelPickerItem, { model: makeModel(), onselect: vi.fn() });
		expect(screen.queryByText('Default')).toBeNull();
	});

	it('shows pin icon when pinned', () => {
		const { container } = render(ModelPickerItem, {
			model: makeModel({ pinned: true }),
			onselect: vi.fn()
		});
		expect(container.querySelector('.pin-icon')).toBeTruthy();
	});

	it('has role="option" and aria-selected', () => {
		render(ModelPickerItem, {
			model: makeModel(),
			active: true,
			onselect: vi.fn()
		});
		const option = screen.getByRole('option');
		expect(option.getAttribute('aria-selected')).toBe('true');
	});

	it('calls onselect when clicked', async () => {
		const onselect = vi.fn();
		render(ModelPickerItem, { model: makeModel(), onselect });
		await fireEvent.click(screen.getByRole('option'));
		expect(onselect).toHaveBeenCalledOnce();
	});

	it('renders capability badges for models with capabilities', () => {
		const { container } = render(ModelPickerItem, {
			model: makeModel({ capabilities: 'VISION_INPUT,FUNCTION_CALLING' }),
			onselect: vi.fn()
		});
		const badges = container.querySelectorAll('.badge');
		expect(badges.length).toBe(2);
	});

	it('applies focused class when focused prop is true', () => {
		render(ModelPickerItem, {
			model: makeModel(),
			focused: true,
			onselect: vi.fn()
		});
		const option = screen.getByRole('option');
		expect(option.classList.contains('focused')).toBe(true);
	});

	it('does not render description when shortDescription is null', () => {
		const { container } = render(ModelPickerItem, {
			model: makeModel({ shortDescription: null }),
			onselect: vi.fn()
		});
		expect(container.querySelector('.item-desc')).toBeNull();
	});

	it('applies active class when active prop is true', () => {
		render(ModelPickerItem, {
			model: makeModel(),
			active: true,
			onselect: vi.fn()
		});
		const option = screen.getByRole('option');
		expect(option.classList.contains('active')).toBe(true);
	});

	it('has a unique id based on model id', () => {
		render(ModelPickerItem, {
			model: makeModel({ id: 'test-model-42' }),
			onselect: vi.fn()
		});
		const option = screen.getByRole('option');
		expect(option.id).toBe('model-option-test-model-42');
	});
});
