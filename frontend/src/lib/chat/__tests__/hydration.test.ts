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
import { hydrateToolResults } from '../hydration';
import type { ChatMessage } from '../types';

function makeMsg(overrides: Partial<ChatMessage> & { role: ChatMessage['role'] }): ChatMessage {
	return {
		id: crypto.randomUUID(),
		threadId: 'thread-1',
		content: '',
		createdAt: '2026-10-31T10:00:00Z',
		...overrides
	};
}

const TOOL_CALLS_JSON = JSON.stringify([
	{
		id: 'call_abc',
		type: 'function',
		function: { name: 'generate_image', arguments: '{"prompt":"cat"}' }
	}
]);

const TWO_CALLS_JSON = JSON.stringify([
	{ id: 'call_1', type: 'function', function: { name: 'search', arguments: '{"q":"test"}' } },
	{
		id: 'call_2',
		type: 'function',
		function: { name: 'generate_image', arguments: '{"prompt":"dog"}' }
	}
]);

describe('hydrateToolResults', () => {
	it('passes messages without tool calls through unchanged', () => {
		const messages: ChatMessage[] = [
			makeMsg({ role: 'user', content: 'Hello' }),
			makeMsg({ role: 'assistant', content: 'Hi there!' })
		];

		const result = hydrateToolResults(messages);
		expect(result).toHaveLength(2);
		expect(result[0].role).toBe('user');
		expect(result[1].role).toBe('assistant');
		expect(result[1].content).toBe('Hi there!');
	});

	it('returns empty array for empty input', () => {
		expect(hydrateToolResults([])).toHaveLength(0);
	});

	it('hydrates single tool call iteration', () => {
		const messages: ChatMessage[] = [
			makeMsg({ role: 'user', content: 'Generate a cat image' }),
			makeMsg({
				role: 'assistant',
				toolCalls: TOOL_CALLS_JSON as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({
				role: 'tool',
				toolCallId: 'call_abc',
				content: '{"url":"https://img/cat.png","revisedPrompt":"a cute cat"}'
			}),
			makeMsg({ role: 'assistant', content: 'Here is your cat image!' })
		];

		const result = hydrateToolResults(messages);
		expect(result).toHaveLength(2);
		expect(result[0].role).toBe('user');
		expect(result[1].role).toBe('assistant');
		expect(result[1].content).toBe('Here is your cat image!');
		expect(result[1].toolCalls).toHaveLength(1);
		expect(result[1].toolCalls![0].id).toBe('call_abc');
		expect(result[1].toolCalls![0].name).toBe('generate_image');
		expect(result[1].toolCalls![0].arguments).toBe('{"prompt":"cat"}');
		expect(result[1].toolCalls![0].status).toBe('completed');
		expect(result[1].toolCalls![0].result).toBe(
			'{"url":"https://img/cat.png","revisedPrompt":"a cute cat"}'
		);
	});

	it('handles multiple parallel tool calls in one iteration', () => {
		const messages: ChatMessage[] = [
			makeMsg({ role: 'user', content: 'Search and generate' }),
			makeMsg({
				role: 'assistant',
				toolCalls: TWO_CALLS_JSON as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({ role: 'tool', toolCallId: 'call_1', content: 'search results' }),
			makeMsg({ role: 'tool', toolCallId: 'call_2', content: 'image data' }),
			makeMsg({ role: 'assistant', content: 'Done!' })
		];

		const result = hydrateToolResults(messages);
		expect(result).toHaveLength(2);
		expect(result[1].toolCalls).toHaveLength(2);
		expect(result[1].toolCalls![0].id).toBe('call_1');
		expect(result[1].toolCalls![0].result).toBe('search results');
		expect(result[1].toolCalls![1].id).toBe('call_2');
		expect(result[1].toolCalls![1].result).toBe('image data');
	});

	it('handles multi-iteration tool loop', () => {
		const firstCallJson = JSON.stringify([
			{ id: 'call_a', type: 'function', function: { name: 'search', arguments: '{}' } }
		]);
		const secondCallJson = JSON.stringify([
			{
				id: 'call_b',
				type: 'function',
				function: { name: 'generate_image', arguments: '{"prompt":"x"}' }
			}
		]);

		const messages: ChatMessage[] = [
			makeMsg({ role: 'user', content: 'Do stuff' }),
			makeMsg({
				role: 'assistant',
				toolCalls: firstCallJson as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({ role: 'tool', toolCallId: 'call_a', content: 'found it' }),
			makeMsg({
				role: 'assistant',
				toolCalls: secondCallJson as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({ role: 'tool', toolCallId: 'call_b', content: 'image_url' }),
			makeMsg({ role: 'assistant', content: 'All done.' })
		];

		const result = hydrateToolResults(messages);
		expect(result).toHaveLength(2);
		expect(result[1].toolCalls).toHaveLength(2);
		expect(result[1].toolCalls![0].id).toBe('call_a');
		expect(result[1].toolCalls![0].name).toBe('search');
		expect(result[1].toolCalls![0].result).toBe('found it');
		expect(result[1].toolCalls![1].id).toBe('call_b');
		expect(result[1].toolCalls![1].name).toBe('generate_image');
		expect(result[1].toolCalls![1].result).toBe('image_url');
	});

	it('keeps a rejected search failed after reload regardless of its text', () => {
		const messages = [
			makeMsg({
				role: 'assistant',
				toolCalls: JSON.stringify([
					{ id: 'lookup', function: { name: 'search_memory', arguments: '{}' } }
				]) as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({
				role: 'tool',
				toolCallId: 'lookup',
				content: 'unavailable',
				finishReason: 'error'
			}),
			makeMsg({ role: 'assistant', content: 'Answer' })
		];
		expect(hydrateToolResults(messages)[0].toolCalls?.[0].status).toBe('failed');
	});

	it('handles missing tool result gracefully', () => {
		const messages: ChatMessage[] = [
			makeMsg({ role: 'user', content: 'Do it' }),
			makeMsg({
				role: 'assistant',
				toolCalls: TOOL_CALLS_JSON as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({ role: 'assistant', content: 'Something went wrong' })
		];

		const result = hydrateToolResults(messages);
		expect(result).toHaveLength(2);
		expect(result[1].toolCalls).toHaveLength(1);
		expect(result[1].toolCalls![0].status).toBe('failed');
		expect(result[1].toolCalls![0].result).toBeUndefined();
		expect(result[1].toolCalls![0].error).toBe('Result not available');
	});

	it('handles invalid toolCalls JSON gracefully', () => {
		const messages: ChatMessage[] = [
			makeMsg({ role: 'user', content: 'Hello' }),
			makeMsg({
				role: 'assistant',
				toolCalls: 'not valid json' as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({ role: 'assistant', content: 'Recovery' })
		];

		const result = hydrateToolResults(messages);
		expect(result).toHaveLength(2);
		expect(result[1].toolCalls).toBeUndefined();
	});

	it('filters TOOL messages even without intermediate ASSISTANT', () => {
		const messages: ChatMessage[] = [
			makeMsg({ role: 'user', content: 'Hello' }),
			makeMsg({ role: 'tool', toolCallId: 'orphan', content: 'orphan result' }),
			makeMsg({ role: 'assistant', content: 'Hi!' })
		];

		const result = hydrateToolResults(messages);
		expect(result).toHaveLength(2);
		expect(result[0].role).toBe('user');
		expect(result[1].role).toBe('assistant');
	});

	it('preserves mixed conversation with interleaved tool use', () => {
		const messages: ChatMessage[] = [
			makeMsg({ role: 'user', content: 'First question' }),
			makeMsg({ role: 'assistant', content: 'First answer' }),
			makeMsg({ role: 'user', content: 'Now generate an image' }),
			makeMsg({
				role: 'assistant',
				toolCalls: TOOL_CALLS_JSON as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({
				role: 'tool',
				toolCallId: 'call_abc',
				content: '{"url":"https://example.com/img.png"}'
			}),
			makeMsg({ role: 'assistant', content: 'Here is your image.' })
		];

		const result = hydrateToolResults(messages);
		expect(result).toHaveLength(4);
		expect(result[0].content).toBe('First question');
		expect(result[1].content).toBe('First answer');
		expect(result[1].toolCalls).toBeUndefined();
		expect(result[2].content).toBe('Now generate an image');
		expect(result[3].content).toBe('Here is your image.');
		expect(result[3].toolCalls).toHaveLength(1);
		expect(result[3].toolCalls![0].result).toBe('{"url":"https://example.com/img.png"}');
	});

	it('assigns incrementing index across iterations', () => {
		const firstJson = JSON.stringify([
			{ id: 'c1', type: 'function', function: { name: 'a', arguments: '{}' } },
			{ id: 'c2', type: 'function', function: { name: 'b', arguments: '{}' } }
		]);
		const secondJson = JSON.stringify([
			{ id: 'c3', type: 'function', function: { name: 'c', arguments: '{}' } }
		]);

		const messages: ChatMessage[] = [
			makeMsg({ role: 'user', content: 'go' }),
			makeMsg({
				role: 'assistant',
				toolCalls: firstJson as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({ role: 'tool', toolCallId: 'c1', content: 'r1' }),
			makeMsg({ role: 'tool', toolCallId: 'c2', content: 'r2' }),
			makeMsg({
				role: 'assistant',
				toolCalls: secondJson as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({ role: 'tool', toolCallId: 'c3', content: 'r3' }),
			makeMsg({ role: 'assistant', content: 'final' })
		];

		const result = hydrateToolResults(messages);
		expect(result[1].toolCalls).toHaveLength(3);
		expect(result[1].toolCalls![0].index).toBe(0);
		expect(result[1].toolCalls![1].index).toBe(1);
		expect(result[1].toolCalls![2].index).toBe(2);
	});

	it('does not mutate the original message array', () => {
		const messages: ChatMessage[] = [
			makeMsg({ role: 'user', content: 'Hello' }),
			makeMsg({
				role: 'assistant',
				toolCalls: TOOL_CALLS_JSON as unknown as ChatMessage['toolCalls'],
				finishReason: 'tool_call'
			}),
			makeMsg({ role: 'tool', toolCallId: 'call_abc', content: 'result' }),
			makeMsg({ role: 'assistant', content: 'Done' })
		];
		const originalLength = messages.length;

		hydrateToolResults(messages);

		expect(messages).toHaveLength(originalLength);
	});
});

it('keeps reused provider call IDs local to each turn', () => {
	const messages = ['First', 'Second'].flatMap((content) => [
		makeMsg({ role: 'user', content }),
		makeMsg({
			role: 'assistant',
			toolCalls: TOOL_CALLS_JSON as unknown as ChatMessage['toolCalls'],
			finishReason: 'tool_call'
		}),
		makeMsg({ role: 'tool', toolCallId: 'call_abc', content }),
		makeMsg({ role: 'assistant', content: 'Answer' })
	]);
	const answers = hydrateToolResults(messages).filter((m) => m.role === 'assistant');
	expect(answers.map((m) => m.toolCalls?.[0].result)).toEqual(['First', 'Second']);
});

it.each([
	['stored', 'completed'],
	['no_change', 'completed'],
	['Error: Memory storage limit reached', 'failed']
])('hydrates the actual memory operation result %s', (content, status) => {
	const messages = hydrateToolResults([
		makeMsg({
			role: 'assistant',
			finishReason: 'tool_call',
			toolCalls: TOOL_CALLS_JSON.replace(
				'generate_image',
				'remember'
			) as unknown as ChatMessage['toolCalls']
		}),
		makeMsg({ role: 'tool', toolCallId: 'call_abc', content }),
		makeMsg({ role: 'assistant', content: 'Done' })
	]);
	expect(messages[0].toolCalls).toMatchObject([{ name: 'remember', result: content, status }]);
});

it('keeps provenance on its own answer and leaves legacy durations unknown', () => {
	const provenance = {
		web: [],
		rounds: [{ number: 1, memory: 3, web: [] }],
		activity: [{ operation: 'read_skill', durationMs: 76 }]
	};
	const messages = hydrateToolResults([
		makeMsg({ role: 'assistant', metadata: JSON.stringify({ provenance }) }),
		makeMsg({ role: 'user' }),
		makeMsg({ role: 'assistant', metadata: 'not JSON' }),
		makeMsg({ role: 'assistant', edited: true, metadata: JSON.stringify({ provenance }) })
	]);
	expect(messages.map((m) => m.provenance)).toEqual([provenance, undefined, undefined, undefined]);
});
