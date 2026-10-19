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
import { parseCapabilities, filterModels, sortModels, type ModelInfo } from '../types.ts';

function makeModel(overrides: Partial<ModelInfo> = {}): ModelInfo {
	return {
		id: 'model-1',
		displayName: 'GPT-4o',
		shortDescription: 'Fast multimodal model',
		baseModelId: 'gpt-4o',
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
		makeModel({ id: '2', displayName: 'Claude Sonnet' }),
		makeModel({ id: '3', displayName: 'Gemini Pro' })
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
});
