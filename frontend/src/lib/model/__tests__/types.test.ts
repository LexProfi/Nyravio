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

import { describe, it, expect } from 'vitest';
import {
	parseCapabilities,
	filterModels,
	sortModels,
	sortModelsAlphabetical,
	filterByCapabilities,
	getPrimaryCapability,
	groupModelsByCapability,
	formatContextWindow,
	highlightSearchMatch,
	type ModelInfo,
	type UserFacingCapability
} from '../types.ts';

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

describe('parseCapabilities', () => {
	it('returns empty array for empty string', () => {
		expect(parseCapabilities('')).toEqual([]);
	});

	it('maps VISION_INPUT to Vision', () => {
		expect(parseCapabilities('VISION_INPUT')).toEqual(['Vision']);
	});

	it('maps FUNCTION_CALLING to Tools', () => {
		expect(parseCapabilities('FUNCTION_CALLING')).toEqual(['Tools']);
	});

	it('maps WEB_SEARCH to Web', () => {
		expect(parseCapabilities('WEB_SEARCH')).toEqual(['Web']);
	});

	it('maps CODE_INTERPRETER to Code', () => {
		expect(parseCapabilities('CODE_INTERPRETER')).toEqual(['Code']);
	});

	it('maps REASONING_TRACE to Reasoning', () => {
		expect(parseCapabilities('REASONING_TRACE')).toEqual(['Reasoning']);
	});

	it('maps LONG_CONTEXT to Long context', () => {
		expect(parseCapabilities('LONG_CONTEXT')).toEqual(['Long context']);
	});

	it('maps IMAGE_GENERATION to Image gen', () => {
		expect(parseCapabilities('IMAGE_GENERATION')).toEqual(['Image gen']);
	});

	it('maps AUDIO_INPUT to Audio', () => {
		expect(parseCapabilities('AUDIO_INPUT')).toEqual(['Audio']);
	});

	it('handles multiple comma-separated capabilities', () => {
		const result = parseCapabilities('VISION_INPUT,FUNCTION_CALLING,WEB_SEARCH');
		expect(result).toEqual(['Vision', 'Tools', 'Web']);
	});

	it('skips non-user-facing capabilities', () => {
		const result = parseCapabilities(
			'TEXT_INPUT,TEXT_OUTPUT,STREAMING,VISION_INPUT,PARALLEL_FUNCTION_CALLING'
		);
		expect(result).toEqual(['Vision']);
	});

	it('handles whitespace around values', () => {
		const result = parseCapabilities(' VISION_INPUT , FUNCTION_CALLING ');
		expect(result).toEqual(['Vision', 'Tools']);
	});

	it('deduplicates repeated capabilities', () => {
		const result = parseCapabilities('VISION_INPUT,VISION_INPUT');
		expect(result).toEqual(['Vision']);
	});
});

describe('filterModels', () => {
	const models = [
		makeModel({ id: '1', displayName: 'GPT-4o' }),
		makeModel({ id: '2', displayName: 'Claude Sonnet', baseModelId: 'claude-3-5-sonnet' }),
		makeModel({ id: '3', displayName: 'Gemini Pro', baseModelId: 'gemini-pro' })
	];

	it('returns all models for empty query', () => {
		expect(filterModels(models, '')).toHaveLength(3);
	});

	it('returns all models for whitespace-only query', () => {
		expect(filterModels(models, '   ')).toHaveLength(3);
	});

	it('filters by case-insensitive substring on displayName', () => {
		const result = filterModels(models, 'gpt');
		expect(result).toHaveLength(1);
		expect(result[0].id).toBe('1');
	});

	it('matches partial strings', () => {
		const result = filterModels(models, 'son');
		expect(result).toHaveLength(1);
		expect(result[0].id).toBe('2');
	});

	it('matches a base model ID case-insensitively and trims the query', () => {
		const model = makeModel({
			id: 'local',
			displayName: 'Local Coder',
			baseModelId: 'qwen3-coder'
		});
		expect(filterModels([model], ' QWEN3 ')).toEqual([model]);
	});

	it('matches the display name when the base model ID is null', () => {
		const model = makeModel({ id: 'custom', displayName: 'Local Coder', baseModelId: null });
		expect(filterModels([model], ' local ')).toEqual([model]);
	});

	it('returns a model once when the query matches both fields', () => {
		const model = makeModel({
			id: 'custom',
			displayName: 'Qwen3 Coder',
			baseModelId: 'qwen3-coder'
		});
		expect(filterModels([model], 'qwen3')).toEqual([model]);
	});

	it('returns empty array for no match', () => {
		expect(filterModels(models, 'llama')).toHaveLength(0);
	});
});

describe('sortModels', () => {
	it('sorts pinned models first', () => {
		const models = [
			makeModel({ id: '1', displayName: 'A', pinned: false, displayOrder: 0 }),
			makeModel({ id: '2', displayName: 'B', pinned: true, displayOrder: 1 })
		];
		const sorted = sortModels(models);
		expect(sorted[0].id).toBe('2');
		expect(sorted[1].id).toBe('1');
	});

	it('sorts default models before non-default, non-pinned', () => {
		const models = [
			makeModel({ id: '1', displayName: 'A', defaultModel: false, displayOrder: 0 }),
			makeModel({ id: '2', displayName: 'B', defaultModel: true, displayOrder: 1 })
		];
		const sorted = sortModels(models);
		expect(sorted[0].id).toBe('2');
		expect(sorted[1].id).toBe('1');
	});

	it('sorts by displayOrder within same tier', () => {
		const models = [
			makeModel({ id: '1', displayName: 'A', displayOrder: 3 }),
			makeModel({ id: '2', displayName: 'B', displayOrder: 1 }),
			makeModel({ id: '3', displayName: 'C', displayOrder: 2 })
		];
		const sorted = sortModels(models);
		expect(sorted.map((m) => m.id)).toEqual(['2', '3', '1']);
	});

	it('does not mutate the original array', () => {
		const models = [
			makeModel({ id: '1', displayOrder: 2 }),
			makeModel({ id: '2', displayOrder: 1 })
		];
		const original = [...models];
		sortModels(models);
		expect(models[0].id).toBe(original[0].id);
	});

	it('pinned > default > displayOrder priority', () => {
		const models = [
			makeModel({ id: '1', pinned: false, defaultModel: false, displayOrder: 0 }),
			makeModel({ id: '2', pinned: false, defaultModel: true, displayOrder: 1 }),
			makeModel({ id: '3', pinned: true, defaultModel: false, displayOrder: 2 })
		];
		const sorted = sortModels(models);
		expect(sorted.map((m) => m.id)).toEqual(['3', '2', '1']);
	});

	it('user-pinned models sort above backend-pinned', () => {
		const userPinned = new Set(['3']);
		const models = [
			makeModel({ id: '1', pinned: false, displayOrder: 0 }),
			makeModel({ id: '2', pinned: true, displayOrder: 1 }),
			makeModel({ id: '3', pinned: false, displayOrder: 2 })
		];
		const sorted = sortModels(models, userPinned);
		expect(sorted[0].id).toBe('3');
		expect(sorted[1].id).toBe('2');
	});

	it('user-pinned + backend-pinned both above unpinned', () => {
		const userPinned = new Set(['1']);
		const models = [
			makeModel({ id: '1', pinned: false, displayOrder: 2 }),
			makeModel({ id: '2', pinned: true, displayOrder: 1 }),
			makeModel({ id: '3', pinned: false, displayOrder: 0 })
		];
		const sorted = sortModels(models, userPinned);
		expect(sorted[0].id).toBe('1');
		expect(sorted[1].id).toBe('2');
		expect(sorted[2].id).toBe('3');
	});
});

describe('sortModelsAlphabetical', () => {
	it('sorts by displayName alphabetically', () => {
		const models = [
			makeModel({ id: '1', displayName: 'Gemini Pro' }),
			makeModel({ id: '2', displayName: 'Claude Sonnet' }),
			makeModel({ id: '3', displayName: 'GPT-4o' })
		];
		const sorted = sortModelsAlphabetical(models);
		expect(sorted.map((m) => m.id)).toEqual(['2', '1', '3']);
	});

	it('does not mutate original', () => {
		const models = [
			makeModel({ id: '1', displayName: 'Z' }),
			makeModel({ id: '2', displayName: 'A' })
		];
		sortModelsAlphabetical(models);
		expect(models[0].id).toBe('1');
	});
});

describe('filterByCapabilities', () => {
	const models = [
		makeModel({ id: '1', capabilities: 'VISION_INPUT,FUNCTION_CALLING' }),
		makeModel({ id: '2', capabilities: 'FUNCTION_CALLING,WEB_SEARCH' }),
		makeModel({ id: '3', capabilities: 'REASONING_TRACE' }),
		makeModel({ id: '4', capabilities: '' })
	];

	it('returns all models when no filters active', () => {
		expect(filterByCapabilities(models, new Set())).toHaveLength(4);
	});

	it('filters by single capability', () => {
		const result = filterByCapabilities(models, new Set<UserFacingCapability>(['Vision']));
		expect(result).toHaveLength(1);
		expect(result[0].id).toBe('1');
	});

	it('AND logic for multiple filters', () => {
		const result = filterByCapabilities(models, new Set<UserFacingCapability>(['Tools', 'Web']));
		expect(result).toHaveLength(1);
		expect(result[0].id).toBe('2');
	});

	it('returns empty when no model matches all filters', () => {
		const result = filterByCapabilities(
			models,
			new Set<UserFacingCapability>(['Vision', 'Reasoning'])
		);
		expect(result).toHaveLength(0);
	});
});

describe('getPrimaryCapability', () => {
	it('returns null for model with no capabilities', () => {
		const model = makeModel({ capabilities: '' });
		expect(getPrimaryCapability(model)).toBeNull();
	});

	it('returns the single capability', () => {
		const model = makeModel({ capabilities: 'VISION_INPUT' });
		expect(getPrimaryCapability(model)).toBe('Vision');
	});

	it('returns highest-ranked capability', () => {
		const model = makeModel({ capabilities: 'FUNCTION_CALLING,REASONING_TRACE,WEB_SEARCH' });
		expect(getPrimaryCapability(model)).toBe('Reasoning');
	});

	it('Vision outranks Code and Tools', () => {
		const model = makeModel({ capabilities: 'CODE_INTERPRETER,VISION_INPUT,FUNCTION_CALLING' });
		expect(getPrimaryCapability(model)).toBe('Vision');
	});
});

describe('groupModelsByCapability', () => {
	it('groups models by primary capability', () => {
		const models = [
			makeModel({ id: '1', capabilities: 'REASONING_TRACE' }),
			makeModel({ id: '2', capabilities: 'VISION_INPUT' }),
			makeModel({ id: '3', capabilities: 'REASONING_TRACE,FUNCTION_CALLING' })
		];
		const groups = groupModelsByCapability(models);
		expect(groups[0].label).toBe('Reasoning');
		expect(groups[0].models).toHaveLength(2);
		expect(groups[1].label).toBe('Vision');
		expect(groups[1].models).toHaveLength(1);
	});

	it('puts models without capabilities in Other', () => {
		const models = [
			makeModel({ id: '1', capabilities: '' }),
			makeModel({ id: '2', capabilities: 'VISION_INPUT' })
		];
		const groups = groupModelsByCapability(models);
		const otherGroup = groups.find((g) => g.label === 'Other');
		expect(otherGroup).toBeDefined();
		expect(otherGroup!.models).toHaveLength(1);
		expect(otherGroup!.models[0].id).toBe('1');
	});

	it('sorts groups by capability prominence, Other last', () => {
		const models = [
			makeModel({ id: '1', capabilities: 'WEB_SEARCH' }),
			makeModel({ id: '2', capabilities: 'REASONING_TRACE' }),
			makeModel({ id: '3', capabilities: '' })
		];
		const groups = groupModelsByCapability(models);
		expect(groups.map((g) => g.label)).toEqual(['Reasoning', 'Web', 'Other']);
	});
});

describe('formatContextWindow', () => {
	it('returns empty for null', () => {
		expect(formatContextWindow(null)).toBe('');
	});

	it('returns empty for 0', () => {
		expect(formatContextWindow(0)).toBe('');
	});

	it('returns empty for negative', () => {
		expect(formatContextWindow(-100)).toBe('');
	});

	it('formats millions', () => {
		expect(formatContextWindow(1_000_000)).toBe('1M tokens');
	});

	it('formats fractional millions', () => {
		expect(formatContextWindow(2_500_000)).toBe('2.5M tokens');
	});

	it('formats thousands', () => {
		expect(formatContextWindow(128_000)).toBe('128K tokens');
	});

	it('formats fractional thousands', () => {
		expect(formatContextWindow(32_500)).toBe('32.5K tokens');
	});

	it('formats sub-thousand values', () => {
		expect(formatContextWindow(512)).toBe('512 tokens');
	});
});

describe('highlightSearchMatch', () => {
	it('returns null for empty query', () => {
		expect(highlightSearchMatch('GPT-4o', '')).toBeNull();
	});

	it('returns null for whitespace query', () => {
		expect(highlightSearchMatch('GPT-4o', '   ')).toBeNull();
	});

	it('returns null for no match', () => {
		expect(highlightSearchMatch('GPT-4o', 'claude')).toBeNull();
	});

	it('splits on case-insensitive match', () => {
		const result = highlightSearchMatch('GPT-4o Mini', 'gpt');
		expect(result).toEqual({ before: '', match: 'GPT', after: '-4o Mini' });
	});

	it('handles mid-string match', () => {
		const result = highlightSearchMatch('Claude Sonnet', 'son');
		expect(result).toEqual({ before: 'Claude ', match: 'Son', after: 'net' });
	});

	it('handles full-string match', () => {
		const result = highlightSearchMatch('GPT', 'gpt');
		expect(result).toEqual({ before: '', match: 'GPT', after: '' });
	});
});
