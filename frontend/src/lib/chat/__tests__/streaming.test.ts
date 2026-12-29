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

import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { parseSseLine, dispatchChunk, type StreamCallbacks } from '../streaming';
import type { StreamChunk } from '../types';

function makeCallbacks(): StreamCallbacks & {
	contentParts: string[];
	thinkingParts: string[];
	finishReasons: string[];
	errors: Error[];
	usages: Array<{ promptTokens?: number; completionTokens?: number }>;
	toolCalls: Array<{
		index: number;
		id: string | undefined;
		name: string | undefined;
		args: string | undefined;
	}>;
} {
	const contentParts: string[] = [];
	const thinkingParts: string[] = [];
	const finishReasons: string[] = [];
	const errors: Error[] = [];
	const usages: Array<{ promptTokens?: number; completionTokens?: number }> = [];
	const toolCalls: Array<{
		index: number;
		id: string | undefined;
		name: string | undefined;
		args: string | undefined;
	}> = [];

	return {
		contentParts,
		thinkingParts,
		finishReasons,
		errors,
		usages,
		toolCalls,
		onContent(text: string) {
			contentParts.push(text);
		},
		onThinking(text: string) {
			thinkingParts.push(text);
		},
		onToolCall(
			index: number,
			id: string | undefined,
			name: string | undefined,
			args: string | undefined
		) {
			toolCalls.push({ index, id, name, args });
		},
		onUsage(usage: { promptTokens?: number; completionTokens?: number }) {
			usages.push(usage);
		},
		onFinish(reason: string) {
			finishReasons.push(reason);
		},
		onError(error: Error) {
			errors.push(error);
		}
	};
}

describe('parseSseLine', () => {
	it('parses a content delta line', () => {
		const line =
			'data: {"choices":[{"delta":{"content":"Hello"},"index":0}],"id":"chatcmpl-1","object":"chat.completion.chunk"}';
		const chunk = parseSseLine(line);
		expect(chunk).not.toBeNull();
		expect(chunk!.choices![0].delta.content).toBe('Hello');
	});

	it('parses data lines without an optional space', () => {
		const chunk = parseSseLine('data:{"choices":[{"delta":{"content":"Hello"},"index":0}]}');
		expect(chunk?.choices?.[0].delta.content).toBe('Hello');
	});

	it('returns null for [DONE] sentinel', () => {
		expect(parseSseLine('data: [DONE]')).toBeNull();
	});

	it('returns null for non-data lines', () => {
		expect(parseSseLine(': keepalive')).toBeNull();
		expect(parseSseLine('event: message')).toBeNull();
		expect(parseSseLine('')).toBeNull();
	});

	it('returns null for empty data', () => {
		expect(parseSseLine('data: ')).toBeNull();
	});

	it('parses thinking delta', () => {
		const line = 'data: {"choices":[{"delta":{"reasoning_content":"Let me think"},"index":0}]}';
		const chunk = parseSseLine(line);
		expect(chunk!.choices![0].delta.reasoning_content).toBe('Let me think');
	});

	it('parses usage report', () => {
		const line = 'data: {"usage":{"prompt_tokens":100,"completion_tokens":50},"choices":[]}';
		const chunk = parseSseLine(line);
		expect(chunk!.usage!.prompt_tokens).toBe(100);
		expect(chunk!.usage!.completion_tokens).toBe(50);
	});

	it('parses finish reason', () => {
		const line = 'data: {"choices":[{"delta":{},"index":0,"finish_reason":"stop"}]}';
		const chunk = parseSseLine(line);
		expect(chunk!.choices![0].finish_reason).toBe('stop');
	});

	it('parses error event', () => {
		const line = 'data: {"error":{"message":"Rate limit exceeded","type":"rate_limit_error"}}';
		const chunk = parseSseLine(line);
		expect(chunk!.error!.message).toBe('Rate limit exceeded');
	});
});

describe('dispatchChunk', () => {
	it('dispatches content delta', () => {
		const cb = makeCallbacks();
		const chunk: StreamChunk = {
			choices: [{ delta: { content: 'Hello' }, index: 0 }]
		};
		const result = dispatchChunk(chunk, cb);
		expect(result).toBe(true);
		expect(cb.contentParts).toEqual(['Hello']);
	});

	it('dispatches thinking delta', () => {
		const cb = makeCallbacks();
		const chunk: StreamChunk = {
			choices: [{ delta: { reasoning_content: 'Hmm' }, index: 0 }]
		};
		dispatchChunk(chunk, cb);
		expect(cb.thinkingParts).toEqual(['Hmm']);
	});

	it('dispatches tool call', () => {
		const cb = makeCallbacks();
		const chunk: StreamChunk = {
			choices: [
				{
					delta: {
						tool_calls: [{ index: 0, id: 'tc-1', type: 'function', function: { name: 'search' } }]
					},
					index: 0
				}
			]
		};
		dispatchChunk(chunk, cb);
		expect(cb.toolCalls).toHaveLength(1);
		expect(cb.toolCalls[0].name).toBe('search');
	});

	it('forwards partial and empty usage without filling missing counters', () => {
		const cb = makeCallbacks();
		dispatchChunk({ usage: { completion_tokens: 7 } }, cb);
		dispatchChunk({ usage: { prompt_tokens: 0 } }, cb);
		dispatchChunk({ usage: {} }, cb);
		expect(cb.usages).toEqual([{ completionTokens: 7 }, { promptTokens: 0 }, {}]);
	});

	it('dispatches usage report', () => {
		const cb = makeCallbacks();
		const chunk: StreamChunk = {
			usage: { prompt_tokens: 150, completion_tokens: 75 }
		};
		dispatchChunk(chunk, cb);
		expect(cb.usages[0].promptTokens).toBe(150);
		expect(cb.usages[0].completionTokens).toBe(75);
	});

	it('dispatches finish and returns true to allow usage chunk', () => {
		const cb = makeCallbacks();
		const chunk: StreamChunk = {
			choices: [{ delta: {}, index: 0, finish_reason: 'stop' }]
		};
		const result = dispatchChunk(chunk, cb);
		expect(result).toBe(true);
		expect(cb.finishReasons).toEqual(['stop']);
	});

	it('dispatches content and finish in same chunk', () => {
		const cb = makeCallbacks();
		const chunk: StreamChunk = {
			choices: [{ delta: { content: 'done' }, index: 0, finish_reason: 'stop' }]
		};
		dispatchChunk(chunk, cb);
		expect(cb.contentParts).toEqual(['done']);
		expect(cb.finishReasons).toEqual(['stop']);
	});

	it('dispatches error and returns false', () => {
		const cb = makeCallbacks();
		const chunk: StreamChunk = {
			error: { message: 'Server error', type: 'server_error' }
		};
		const result = dispatchChunk(chunk, cb);
		expect(result).toBe(false);
		expect(cb.errors).toHaveLength(1);
		expect(cb.errors[0].message).toBe('Server error');
	});

	it('distinguishes an exhausted output budget from a broken connection', () => {
		const cb = makeCallbacks();
		expect(dispatchChunk({ choices: [{ delta: {}, index: 0, finish_reason: 'length' }] }, cb)).toBe(
			false
		);
		expect(cb.finishReasons).toEqual([]);
		expect(cb.errors[0].message).toContain('output token limit');
	});
	it('treats provider content filtering as a failed generation', () => {
		const cb = makeCallbacks();
		const result = dispatchChunk(
			{ choices: [{ delta: {}, index: 0, finish_reason: 'content_filter' }] },
			cb
		);
		expect(result).toBe(false);
		expect(cb.finishReasons).toEqual([]);
		expect(cb.errors).toHaveLength(1);
		expect(cb.errors[0].message).toContain('blocked');
	});

	it('reports execution limits as failures instead of persisting ghost replies', () => {
		const cb = makeCallbacks();
		const result = dispatchChunk(
			{
				limit_detail: 'Tool loop reached 10 iterations',
				choices: [{ delta: {}, index: 0, finish_reason: 'limit_reached' }]
			},
			cb
		);
		expect(result).toBe(false);
		expect(cb.finishReasons).toEqual([]);
		expect(cb.errors[0].message).toContain('10 iterations');
	});

	it('returns true for empty choices', () => {
		const cb = makeCallbacks();
		const chunk: StreamChunk = { choices: [] };
		expect(dispatchChunk(chunk, cb)).toBe(true);
	});

	it('handles usage with reasoning tokens', () => {
		const cb = makeCallbacks();
		const chunk: StreamChunk = {
			usage: {
				prompt_tokens: 100,
				completion_tokens: 50,
				reasoning_tokens: 25,
				cache_read_tokens: 40,
				cache_write_tokens: 0
			}
		};
		dispatchChunk(chunk, cb);
		expect(cb.usages[0]).toEqual({
			promptTokens: 100,
			completionTokens: 50,
			reasoningTokens: 25,
			cacheReadTokens: 40,
			cacheWriteTokens: 0
		});
	});

	it('dispatches approval_required event when callback is provided', () => {
		const cb = makeCallbacks();
		const approvals: Array<{
			approvalId: string;
			toolName: string;
			toolDescription: string | null;
			arguments: string;
			serverName: string;
			isPersonal: boolean;
		}> = [];
		cb.onApprovalRequired = (req) => approvals.push(req);

		const chunk: StreamChunk = {
			approval_required: {
				approval_id: 'apr-123',
				tool_name: 'personal::Gmail::send_email',
				tool_description: 'Send email',
				arguments: '{"to":"user@test.com"}',
				server_name: 'Gmail',
				is_personal: true
			}
		};
		const result = dispatchChunk(chunk, cb);
		expect(result).toBe(true);
		expect(approvals).toHaveLength(1);
		expect(approvals[0].approvalId).toBe('apr-123');
		expect(approvals[0].toolName).toBe('personal::Gmail::send_email');
		expect(approvals[0].isPersonal).toBe(true);
	});

	it('only reports server-confirmed registrations, ignoring the requested model', () => {
		const cb = makeCallbacks();
		const resolvedModels: string[] = [];
		cb.onModelResolved = (modelId: string) => resolvedModels.push(modelId);

		const chunk: StreamChunk = {
			model: 'gpt-4o',
			choices: [{ delta: { content: 'Hi' }, index: 0 }]
		};
		dispatchChunk({ resolved_model_id: 'authorized', choices: [] }, cb);
		dispatchChunk(chunk, cb);
		expect(resolvedModels).toEqual(['authorized']);
		expect(cb.contentParts).toEqual(['Hi']);
	});

	it('does not call onModelResolved when model is absent', () => {
		const cb = makeCallbacks();
		const resolvedModels: string[] = [];
		cb.onModelResolved = (modelId: string) => resolvedModels.push(modelId);

		const chunk: StreamChunk = {
			choices: [{ delta: { content: 'Hi' }, index: 0 }]
		};
		dispatchChunk(chunk, cb);
		expect(resolvedModels).toEqual([]);
	});

	it('skips onModelResolved when callback is not provided', () => {
		const cb = makeCallbacks();
		const chunk: StreamChunk = {
			resolved_model_id: 'claude-sonnet',
			choices: [{ delta: { content: 'Hi' }, index: 0 }]
		};
		expect(() => dispatchChunk(chunk, cb)).not.toThrow();
		expect(cb.contentParts).toEqual(['Hi']);
	});

	it('ignores approval_required when callback is not provided', () => {
		const cb = makeCallbacks();
		delete (cb as Partial<StreamCallbacks>).onApprovalRequired;

		const chunk: StreamChunk = {
			approval_required: {
				approval_id: 'apr-456',
				tool_name: 'personal::Slack::send_message',
				tool_description: null,
				arguments: '{}',
				server_name: 'Slack',
				is_personal: true
			}
		};
		const result = dispatchChunk(chunk, cb);
		expect(result).toBe(true);
		expect(cb.errors).toHaveLength(0);
	});

	it('dispatches tool_result to onToolResult callback', () => {
		const cb = makeCallbacks();
		const toolResults: Array<{ toolCallId: string; content: string }> = [];
		cb.onToolResult = (toolCallId: string, content: string) => {
			toolResults.push({ toolCallId, content });
		};

		const chunk: StreamChunk = {
			tool_result: {
				tool_call_id: 'call_abc123',
				content: '{"status":"success","imageCount":1,"images":[]}'
			}
		};
		const result = dispatchChunk(chunk, cb);
		expect(result).toBe(true);
		expect(toolResults).toHaveLength(1);
		expect(toolResults[0].toolCallId).toBe('call_abc123');
		expect(toolResults[0].content).toContain('"success"');
	});

	it('delivers a failed tool result without inferring status from its text', () => {
		const cb = makeCallbacks();
		const statuses: (boolean | undefined)[] = [];
		cb.onToolResult = (_id, _content, failed) => statuses.push(failed);
		dispatchChunk(
			{ tool_result: { tool_call_id: 'lookup', content: 'unavailable', failed: true } },
			cb
		);
		expect(statuses).toEqual([true]);
	});

	it('ignores tool_result when onToolResult callback is not provided', () => {
		const cb = makeCallbacks();

		const chunk: StreamChunk = {
			tool_result: {
				tool_call_id: 'call_xyz',
				content: 'some result'
			}
		};
		const result = dispatchChunk(chunk, cb);
		expect(result).toBe(true);
		expect(cb.errors).toHaveLength(0);
	});

	it('dispatches memory recalled event to onMemoryEvent callback', () => {
		const cb = makeCallbacks();
		const events: Array<{ type: string; count: number }> = [];
		cb.onMemoryEvent = (event) => {
			events.push(event);
		};

		const chunk: StreamChunk = {
			memory: {
				type: 'recalled',
				count: 5,
				summary: undefined
			}
		};
		const result = dispatchChunk(chunk, cb);
		expect(result).toBe(true);
		expect(events).toHaveLength(1);
		expect(events[0].type).toBe('recalled');
		expect(events[0].count).toBe(5);
	});

	it('dispatches memory stored event to onMemoryEvent callback', () => {
		const cb = makeCallbacks();
		const events: Array<{ type: string; count: number; summary?: string }> = [];
		cb.onMemoryEvent = (event) => {
			events.push(event);
		};

		const chunk: StreamChunk = {
			memory: {
				type: 'stored',
				count: 1,
				summary: 'User prefers dark mode'
			}
		};
		const result = dispatchChunk(chunk, cb);
		expect(result).toBe(true);
		expect(events).toHaveLength(1);
		expect(events[0].summary).toBe('User prefers dark mode');
	});

	it('ignores memory event when onMemoryEvent callback is not provided', () => {
		const cb = makeCallbacks();

		const chunk: StreamChunk = {
			memory: { type: 'recalled', count: 3 }
		};
		const result = dispatchChunk(chunk, cb);
		expect(result).toBe(true);
		expect(cb.errors).toHaveLength(0);
	});
});

describe('streamCompletion', () => {
	let fetchMock: ReturnType<typeof vi.fn>;

	beforeEach(() => {
		fetchMock = vi.fn();
		vi.stubGlobal('fetch', fetchMock);
	});

	afterEach(() => {
		vi.unstubAllGlobals();
		vi.resetModules();
	});

	function makeReadableStream(lines: string[]): ReadableStream<Uint8Array> {
		const encoder = new TextEncoder();
		const combined = lines.join('\n') + '\n';
		return new ReadableStream({
			start(controller) {
				controller.enqueue(encoder.encode(combined));
				controller.close();
			}
		});
	}

	it.each([true, false])(
		'reconnect cancels an interrupted turn only while its signal is live (%s)',
		async (abort) => {
			const { streamCompletion } = await import('../streaming');
			const { api } = await import('#lib/api/client.ts');
			const post = vi.spyOn(api, 'post').mockResolvedValue(undefined);
			const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false);
			try {
				const controller = new AbortController();
				const cb = makeCallbacks();
				fetchMock.mockResolvedValue({
					ok: true,
					body: new ReadableStream({
						start(stream) {
							stream.error(new TypeError('Connection lost'));
						}
					})
				});
				await streamCompletion(
					{
						messages: [],
						stream: true,
						auxiliary_fields: {
							managed_history: 'true',
							request_id: 'interrupted'
						}
					},
					cb,
					controller.signal
				);
				expect(cb.errors).toHaveLength(1);
				expect(post).not.toHaveBeenCalled();
				if (abort) controller.abort();
				window.dispatchEvent(new Event('online'));
				window.dispatchEvent(new Event('online'));
				expect(post).toHaveBeenCalledTimes(abort ? 0 : 1);
				if (!abort) expect(post).toHaveBeenCalledWith('/api/chat/turns/interrupted/cancel', {});
				expect(fetchMock).toHaveBeenCalledTimes(1);
			} finally {
				post.mockRestore();
				online.mockRestore();
			}
		}
	);

	it('streams content deltas to callback', async () => {
		const { streamCompletion } = await import('../streaming');
		const cb = makeCallbacks();
		const sseData = [
			'data: {"choices":[{"delta":{"content":"Hello "},"index":0}]}',
			'data: {"choices":[{"delta":{"content":"world"},"index":0}]}',
			'data: {"choices":[{"delta":{},"index":0,"finish_reason":"stop"}]}',
			'data: [DONE]'
		];

		fetchMock.mockResolvedValue({
			ok: true,
			status: 200,
			body: makeReadableStream(sseData)
		});

		const controller = new AbortController();
		await streamCompletion(
			{ messages: [{ role: 'user', content: 'Hi' }], stream: true },
			cb,
			controller.signal
		);

		expect(cb.contentParts).toEqual(['Hello ', 'world']);
		expect(cb.finishReasons).toEqual(['stop']);
	});

	it('recognizes a terminal marker without an optional space', async () => {
		const { streamCompletion } = await import('../streaming');
		const cb = makeCallbacks();
		fetchMock.mockResolvedValue({
			ok: true,
			status: 200,
			body: makeReadableStream([
				'data:{"choices":[{"delta":{"content":"OK"},"index":0}]}',
				'data:{"choices":[{"delta":{},"index":0,"finish_reason":"stop"}]}',
				'data:[DONE]'
			])
		});
		await streamCompletion({ messages: [], stream: true }, cb, new AbortController().signal);
		expect(cb.contentParts).toEqual(['OK']);
		expect(cb.finishReasons).toEqual(['stop']);
		expect(cb.errors).toHaveLength(0);
	});

	it('does not equate a model finish reason with persistence acknowledgement', async () => {
		const { streamCompletion } = await import('../streaming');
		const cb = makeCallbacks();
		fetchMock.mockResolvedValue({
			ok: true,
			status: 200,
			body: makeReadableStream([
				'data: {"choices":[{"delta":{"content":"Partial"},"finish_reason":"stop","index":0}]}'
			])
		});
		await streamCompletion({ messages: [], stream: true }, cb, new AbortController().signal);
		expect(cb.finishReasons).toEqual(['stop']);
		expect(cb.errors).toHaveLength(1);
	});

	it('reports a truncated stream rather than displaying an incomplete answer as final', async () => {
		const { streamCompletion } = await import('../streaming');
		const cb = makeCallbacks();
		fetchMock.mockResolvedValue({
			ok: true,
			status: 200,
			body: makeReadableStream(['data: {"choices":[{"delta":{"content":"Partial"},"index":0}]}'])
		});
		await streamCompletion({ messages: [], stream: true }, cb, new AbortController().signal);
		expect(cb.contentParts).toEqual(['Partial']);
		expect(cb.errors).toHaveLength(1);
		expect(cb.errors[0].message).toContain('interrupted');
	});

	it('calls onError for non-ok response', async () => {
		const { streamCompletion } = await import('../streaming');
		const cb = makeCallbacks();

		fetchMock.mockResolvedValue({
			ok: false,
			status: 429,
			statusText: 'Too Many Requests',
			headers: new Headers(),
			json: () => Promise.resolve({ message: 'Rate limited' })
		});

		const controller = new AbortController();
		await streamCompletion({ messages: [], stream: true }, cb, controller.signal);

		expect(cb.errors).toHaveLength(1);
		expect(cb.errors[0].name).toBe('RateLimitError');
		expect(cb.errors[0].message).toBe('Rate limited');
	});

	it('parses Retry-After header on 429 response', async () => {
		const { streamCompletion } = await import('../streaming');
		const cb = makeCallbacks();

		fetchMock.mockResolvedValue({
			ok: false,
			status: 429,
			statusText: 'Too Many Requests',
			headers: new Headers({ 'Retry-After': '30' }),
			json: () => Promise.resolve({ message: 'Rate limited' })
		});

		const controller = new AbortController();
		await streamCompletion({ messages: [], stream: true }, cb, controller.signal);

		expect(cb.errors).toHaveLength(1);
		expect(cb.errors[0].name).toBe('RateLimitError');
		expect((cb.errors[0] as unknown as { retryAfterMs: number }).retryAfterMs).toBe(30000);
	});

	it('calls onError with HttpError for 500 response', async () => {
		const { streamCompletion } = await import('../streaming');
		const cb = makeCallbacks();

		fetchMock.mockResolvedValue({
			ok: false,
			status: 500,
			statusText: 'Internal Server Error',
			headers: new Headers(),
			json: () => Promise.resolve({ message: 'Server error', correlationId: 'corr-123' })
		});

		const controller = new AbortController();
		await streamCompletion({ messages: [], stream: true }, cb, controller.signal);

		expect(cb.errors).toHaveLength(1);
		expect(cb.errors[0].name).toBe('HttpError');
		expect(cb.errors[0].message).toBe('Server error');
	});

	it('calls onError for network failure', async () => {
		const { streamCompletion } = await import('../streaming');
		const cb = makeCallbacks();

		fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

		const controller = new AbortController();
		await streamCompletion({ messages: [], stream: true }, cb, controller.signal);

		expect(cb.errors).toHaveLength(1);
	});

	it('silently returns on abort', async () => {
		const { streamCompletion } = await import('../streaming');
		const cb = makeCallbacks();

		const controller = new AbortController();
		controller.abort();

		fetchMock.mockRejectedValue(new DOMException('Aborted', 'AbortError'));

		await streamCompletion({ messages: [], stream: true }, cb, controller.signal);

		expect(cb.errors).toHaveLength(0);
	});

	it('handles error event in stream', async () => {
		const { streamCompletion } = await import('../streaming');
		const cb = makeCallbacks();
		const sseData = ['data: {"error":{"message":"Provider error","type":"provider_error"}}'];

		fetchMock.mockResolvedValue({
			ok: true,
			status: 200,
			body: makeReadableStream(sseData)
		});

		const controller = new AbortController();
		await streamCompletion({ messages: [], stream: true }, cb, controller.signal);

		expect(cb.errors).toHaveLength(1);
		expect(cb.errors[0].message).toBe('Provider error');
	});
});

it('consumes structured document evidence independently of model text and web results', () => {
	const cb = makeCallbacks();
	const received: string[] = [];
	const proof = { web: [], rounds: [], activity: [], limited: false };
	dispatchChunk(
		{
			provenance: proof,
			choices: [
				{
					index: 0,
					delta: {
						citations: [
							{ source_type: 'document', locator: 'signed', label: 'Plan' },
							{ source_type: 'web', locator: 'unverified', label: 'Other' }
						]
					}
				}
			]
		},
		{
			...cb,
			onCitation: (c) => received.push(c.locator),
			onProvenance: (p) => expect(p).toEqual(proof)
		}
	);
	expect(received).toEqual(['signed']);
	expect(cb.contentParts).toEqual([]);
});
