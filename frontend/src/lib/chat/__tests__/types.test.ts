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
	isStreamError,
	getFinishReason,
	getContentDelta,
	getThinkingDelta,
	type StreamChunk,
	type ToolCallInfo,
	type UsageInfo
} from '../types';

describe('isStreamError', () => {
	it('returns true when error field present', () => {
		const chunk: StreamChunk = { error: { message: 'fail', type: 'error' } };
		expect(isStreamError(chunk)).toBe(true);
	});

	it('returns false when no error field', () => {
		const chunk: StreamChunk = { choices: [{ delta: { content: 'hi' }, index: 0 }] };
		expect(isStreamError(chunk)).toBe(false);
	});
});

describe('getFinishReason', () => {
	it('returns finish_reason from first choice', () => {
		const chunk: StreamChunk = {
			choices: [{ delta: {}, index: 0, finish_reason: 'stop' }]
		};
		expect(getFinishReason(chunk)).toBe('stop');
	});

	it('returns null when no choices', () => {
		expect(getFinishReason({})).toBeNull();
	});

	it('returns null when finish_reason absent', () => {
		const chunk: StreamChunk = { choices: [{ delta: { content: 'x' }, index: 0 }] };
		expect(getFinishReason(chunk)).toBeNull();
	});
});

describe('getContentDelta', () => {
	it('returns content from delta', () => {
		const chunk: StreamChunk = {
			choices: [{ delta: { content: 'Hello' }, index: 0 }]
		};
		expect(getContentDelta(chunk)).toBe('Hello');
	});

	it('returns null when no content', () => {
		const chunk: StreamChunk = { choices: [{ delta: {}, index: 0 }] };
		expect(getContentDelta(chunk)).toBeNull();
	});
});

describe('getThinkingDelta', () => {
	it('returns reasoning_content from delta', () => {
		const chunk: StreamChunk = {
			choices: [{ delta: { reasoning_content: 'Thinking...' }, index: 0 }]
		};
		expect(getThinkingDelta(chunk)).toBe('Thinking...');
	});

	it('returns null when no reasoning_content', () => {
		const chunk: StreamChunk = { choices: [{ delta: { content: 'x' }, index: 0 }] };
		expect(getThinkingDelta(chunk)).toBeNull();
	});
});

describe('ToolCallInfo', () => {
	it('can be constructed with required fields', () => {
		const tc: ToolCallInfo = {
			index: 0,
			id: 'tc-0',
			name: 'search',
			arguments: '{"q":"test"}',
			status: 'running',
			startedAt: 1000
		};
		expect(tc.name).toBe('search');
		expect(tc.completedAt).toBeUndefined();
	});
});

describe('UsageInfo', () => {
	it('totalTokens equals prompt + completion', () => {
		const usage = {
			promptTokens: 100,
			completionTokens: 50,
			totalTokens: 150
		} satisfies UsageInfo;
		expect(usage.totalTokens).toBe(usage.promptTokens + usage.completionTokens);
	});
});
