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

import { it, expect } from 'vitest';
import {
	modelDraft,
	parseCapabilities,
	isValidJsonOrEmpty,
	buildCreateRequest,
	buildUpdateRequest
} from './model-draft';

it('omits empty optionals, hidden groups and edit-only flags from the create payload', () => {
	const draft = modelDraft();
	draft.displayName = '  Chat  ';
	draft.baseModelId = ' model ';
	draft.accessGroupIds = 'group-1';
	draft.parameterOverrides = '   ';
	draft.pinned = true;
	expect(JSON.parse(JSON.stringify(buildCreateRequest(draft, new Set())))).toEqual({
		displayName: 'Chat',
		baseModelId: 'model',
		promptProfile: 'GENERAL',
		visibility: 'TENANT_WIDE'
	});
});

it('preserves zero prices, group restrictions and ordered capabilities on edit', () => {
	const draft = modelDraft();
	draft.visibility = 'GROUP_RESTRICTED';
	draft.accessGroupIds = ' a,b ';
	draft.pricingInputPerM = '0';
	draft.pricingOutputPerM = '2.25';
	draft.contextWindow = '8192';
	draft.locked = true;
	draft.displayOrder = 'invalid';
	expect(() => buildUpdateRequest(draft, new Set())).toThrow();
	draft.displayOrder = '0';
	const selected = new Set(parseCapabilities(' VISION_INPUT,,TEXT_OUTPUT, VISION_INPUT'));
	expect(buildUpdateRequest(draft, selected)).toMatchObject({
		visibility: 'GROUP_RESTRICTED',
		accessGroupIds: '["a","b"]',
		capabilities: 'VISION_INPUT,TEXT_OUTPUT',
		pricingInputPerM: 0,
		pricingOutputPerM: 2.25,
		contextWindow: 8192,
		locked: true,
		pinned: false,
		displayOrder: 0
	});
});

it('accepts blank or valid JSON without allowing malformed input', () => {
	expect(isValidJsonOrEmpty('  ')).toBe(true);
	expect(isValidJsonOrEmpty(' {"x":1} ')).toBe(true);
	expect(isValidJsonOrEmpty('{')).toBe(false);
});

it('keeps edited prompt text separate from a selected built-in profile', () => {
	const draft = modelDraft();
	draft.promptProfile = '';
	draft.customSystemPrompt = 'Keep diagrams concise.';
	const request = buildUpdateRequest(draft, new Set());
	expect(request.promptProfile).toBeUndefined();
	expect(request.customSystemPrompt).toBe('Keep diagrams concise.');
	draft.promptProfile = 'RESEARCH';
	const restored = buildUpdateRequest(draft, new Set());
	expect(restored.promptProfile).toBe('RESEARCH');
	expect(restored.customSystemPrompt).toBeUndefined();
});

it('round trips unknown flags, clears the last override and protects legacy objects', () => {
	const draft = modelDraft();
	draft.originalCapabilities = ' local_top_k, Future, LOCAL_TOP_K ';
	const flags = new Set(parseCapabilities(draft.originalCapabilities));
	expect([...flags]).toEqual(['LOCAL_TOP_K', 'FUTURE']);
	expect(buildUpdateRequest(draft, flags).capabilities).toBe(draft.originalCapabilities);
	flags.delete('LOCAL_TOP_K');
	expect(buildUpdateRequest(draft, flags).capabilities).toBe('FUTURE');
	flags.clear();
	expect(buildUpdateRequest(draft, flags).capabilities).toBe('');
	draft.originalCapabilities = '{"knowledgeRetrievalMode":"HYBRID"}';
	expect(buildUpdateRequest(draft, flags).capabilities).toBeUndefined();
});

it('explicitly clears only formerly populated values and the last access group', () => {
	const draft = modelDraft();
	draft.populated = ['contextWindow', 'pricingInputPerM'];
	draft.pricingInputPerM = '0';
	draft.visibility = 'GROUP_RESTRICTED';
	expect(buildUpdateRequest(draft, new Set())).toMatchObject({
		clearFields: ['contextWindow'],
		pricingInputPerM: 0,
		accessGroupIds: '[]'
	});
});
