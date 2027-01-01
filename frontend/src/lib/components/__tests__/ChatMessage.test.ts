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
import ChatMessage from '../ChatMessage.svelte';
import type { ChatMessage as ChatMessageType } from '#lib/chat/types.ts';
import type { ApprovalRequest } from '#lib/personalToolServers/types.ts';

beforeEach(() => {
	Object.assign(navigator, {
		clipboard: { writeText: vi.fn().mockResolvedValue(undefined) }
	});
});

function makeMessage(overrides: Partial<ChatMessageType> = {}): ChatMessageType {
	return {
		id: 'msg-1',
		threadId: 'thread-1',
		role: 'assistant',
		content: 'Hello, world!',
		createdAt: new Date().toISOString(),
		...overrides
	};
}

describe('ChatMessage', () => {
	it('keeps one live mask for queued images and none for interrupted history', async () => {
		const toolCalls = [0, 1].map((index) => ({
			index,
			id: 'img-' + index,
			name: 'generate_image',
			arguments: '{}',
			status: 'running' as const,
			startedAt: Date.now()
		}));
		const { container, rerender } = render(ChatMessage, {
			isStreaming: true,
			streamingToolCalls: toolCalls
		});
		expect(container.querySelectorAll('.image-placeholder.loading')).toHaveLength(1);
		expect(container.querySelector('.streaming-cursor')).toBeNull();
		await rerender({ isStreaming: false, message: makeMessage({ toolCalls }) });
		expect(container.querySelector('.image-placeholder.loading')).toBeNull();
	});
	it('waits above attribution without creating a blank paragraph or cursor', () => {
		const { container } = render(ChatMessage, { isStreaming: true, streamingModelId: 'model' });
		expect(container.querySelector('.streaming-cursor')).toBeNull();
		expect(container.querySelector('.message-content')).toBeNull();
		expect(screen.getByText('Waiting for model...')).toBeTruthy();
		expect(
			container
				.querySelector('.message-meta')
				?.previousElementSibling?.classList.contains('streaming-wait')
		).toBe(true);
	});
	it('does not show a cursor or wait indicator during reasoning', () => {
		const { container } = render(ChatMessage, {
			isStreaming: true,
			streamingThinking: 'Reasoning'
		});
		expect(container.querySelector('.streaming-cursor, .streaming-wait')).toBeNull();
	});

	it('replaces each live phase in place and releases the cursor on completion', async () => {
		const { container, rerender } = render(ChatMessage, {
			isStreaming: true,
			responsePhase: 'slow'
		});
		expect(screen.getByText(/Still waiting/)).toBeTruthy();
		await rerender({ isStreaming: true, responsePhase: 'artifact' });
		expect(screen.getByText(/Generating artifact/)).toBeTruthy();
		expect(container.querySelector('.streaming-cursor')).toBeNull();
		for (const [streamingContent, selector] of [
			['First\n\nLast', 'p'],
			['- one\n- two', 'li'],
			['```java\nint x;\n```', '.code-block']
		]) {
			await rerender({ isStreaming: true, responsePhase: 'text', streamingContent });
			expect(container.querySelectorAll('.streaming-cursor')).toHaveLength(1);
			expect(container.querySelector(selector + '.streaming-cursor')).toBeTruthy();
			expect(container.querySelector('.streaming-wait')).toBeNull();
		}
		await rerender({ isStreaming: false, message: makeMessage() });
		expect(container.querySelector('.streaming-cursor, .streaming-wait')).toBeNull();
	});

	it.each(['', ' \n', '```xml\n\n```'])(
		'keeps only response actions for an artifact with residual text %j',
		(content) => {
			const { container } = render(ChatMessage, {
				message: makeMessage({ content }),
				artifacts: [
					{
						id: 'a',
						artifactId: 'a',
						threadId: 'thread-1',
						messageId: 'msg-1',
						type: 'code',
						title: 'Example',
						language: 'java',
						version: 1,
						createdAt: new Date().toISOString()
					}
				]
			});
			expect(container.querySelector('.message-content')).toBeNull();
			expect(container.querySelector('.artifact-ref-card')).toBeTruthy();
			expect(screen.queryByLabelText('Edit response')).toBeNull();
			expect(screen.queryByLabelText('Copy message')).toBeNull();
			expect(container.querySelector('.message-actions')).toBeTruthy();
		}
	);
	it('renders user message with user class', () => {
		const msg = makeMessage({ role: 'user', content: 'Hi there' });
		const { container } = render(ChatMessage, { message: msg });
		const el = container.querySelector('.chat-message');
		expect(el?.classList.contains('user')).toBe(true);
		expect(screen.getByText('Hi there')).toBeTruthy();
	});

	it('renders assistant message with assistant class', () => {
		const msg = makeMessage({ role: 'assistant', content: 'I can help' });
		const { container } = render(ChatMessage, { message: msg });
		const el = container.querySelector('.chat-message');
		expect(el?.classList.contains('assistant')).toBe(true);
	});

	it('renders markdown content', () => {
		const msg = makeMessage({ content: '**bold text**' });
		const { container } = render(ChatMessage, { message: msg });
		const strong = container.querySelector('strong');
		expect(strong?.textContent).toBe('bold text');
	});

	it('shows thinking block when thinkingContent is present', () => {
		const msg = makeMessage({ thinkingContent: 'Let me think...' });
		render(ChatMessage, { message: msg });
		expect(screen.getByText('Thinking')).toBeTruthy();
	});

	it('does not show thinking block without thinking content', () => {
		const msg = makeMessage({ content: 'just text' });
		render(ChatMessage, { message: msg });
		expect(screen.queryByText('Thinking')).toBeNull();
	});

	it('renders streaming content instead of message content', () => {
		const msg = makeMessage({ content: 'old content' });
		render(ChatMessage, {
			message: msg,
			isStreaming: true,
			streamingContent: 'new streaming text'
		});
		expect(screen.getByText('new streaming text')).toBeTruthy();
		expect(screen.queryByText('old content')).toBeNull();
	});

	it('shows streaming cursor during streaming', () => {
		const { container } = render(ChatMessage, {
			isStreaming: true,
			streamingContent: 'typing...'
		});
		expect(container.querySelector('.streaming-cursor')).toBeTruthy();
	});

	it('does not show streaming cursor when not streaming', () => {
		const msg = makeMessage({ content: 'done' });
		const { container } = render(ChatMessage, { message: msg });
		expect(container.querySelector('.streaming-cursor')).toBeNull();
	});

	it('keeps historical calls out of the transcript', () => {
		const msg = makeMessage({
			toolCalls: [
				{
					index: 0,
					id: 'tc-0',
					name: 'search_web',
					arguments: '{"q":"test"}',
					status: 'completed',
					startedAt: Date.now() - 1000,
					completedAt: Date.now()
				}
			]
		});
		render(ChatMessage, { message: msg });
		expect(screen.queryByText('search_web')).toBeNull();
		expect(msg.toolCalls?.[0].arguments).toContain('test');
	});

	it('renders streaming tool calls during streaming', () => {
		render(ChatMessage, {
			isStreaming: true,
			streamingContent: 'working...',
			streamingToolCalls: [
				{
					index: 0,
					id: 'tc-0',
					name: 'calculate',
					arguments: '',
					status: 'running',
					startedAt: Date.now() - 500
				}
			]
		});
		expect(screen.queryByText('calculate')).toBeNull();
		expect(screen.getByText('Running an action…')).toBeTruthy();
	});

	it('shows edited indicator when message is edited', () => {
		const msg = makeMessage({ edited: true, content: 'Updated text' });
		render(ChatMessage, { message: msg });
		expect(screen.getByText('(edited)')).toBeTruthy();
	});

	it('does not show edited indicator for non-edited messages', () => {
		const msg = makeMessage({ content: 'Normal text' });
		render(ChatMessage, { message: msg });
		expect(screen.queryByText('(edited)')).toBeNull();
	});

	it('hides MessageActions in readonly mode', () => {
		const msg = makeMessage({ content: 'Read-only content' });
		const { container } = render(ChatMessage, { message: msg, readonly: true });
		expect(container.querySelector('.message-actions')).toBeNull();
	});

	it('shows MessageActions for non-streaming assistant message with content', () => {
		const msg = makeMessage({ content: 'response text' });
		const { container } = render(ChatMessage, { message: msg });
		expect(container.querySelector('.message-actions')).toBeTruthy();
	});

	it('does not show MessageActions during streaming', () => {
		const { container } = render(ChatMessage, {
			isStreaming: true,
			streamingContent: 'still typing'
		});
		expect(container.querySelector('.message-actions')).toBeNull();
	});

	describe('tool approval wiring', () => {
		const approvalFixture: ApprovalRequest = {
			approvalId: 'apr-1',
			toolName: 'personal::Gmail::send_email',
			toolDescription: 'Send an email via Gmail',
			arguments: '{"to":"user@example.com"}',
			serverName: 'Gmail',
			isPersonal: true
		};

		it('renders ToolApprovalPanel when approval matches tool call', () => {
			render(ChatMessage, {
				isStreaming: true,
				streamingContent: '',
				streamingToolCalls: [
					{
						index: 0,
						id: 'tc-0',
						name: 'personal::Gmail::send_email',
						arguments: '{"to":"user@example.com"}',
						status: 'awaiting_approval',
						startedAt: Date.now()
					}
				],
				pendingApprovals: [approvalFixture],
				onapprove: vi.fn(),
				onreject: vi.fn(),
				oncancelall: vi.fn()
			});
			expect(screen.getByText('Send an email?')).toBeTruthy();
		});

		it('shows fallback when no approval matches tool call', () => {
			render(ChatMessage, {
				isStreaming: true,
				streamingContent: '',
				streamingToolCalls: [
					{
						index: 0,
						id: 'tc-0',
						name: 'other_tool',
						arguments: '{}',
						status: 'awaiting_approval',
						startedAt: Date.now()
					}
				],
				pendingApprovals: [approvalFixture],
				onapprove: vi.fn(),
				onreject: vi.fn(),
				oncancelall: vi.fn()
			});
			expect(screen.queryByText('Send an email?')).toBeNull();
			expect(screen.getByText('Awaiting approval…')).toBeTruthy();
		});

		it('calls onapprove callback when Approve is clicked', async () => {
			const onapprove = vi.fn();
			render(ChatMessage, {
				isStreaming: true,
				streamingContent: '',
				streamingToolCalls: [
					{
						index: 0,
						id: 'tc-0',
						name: 'personal::Gmail::send_email',
						arguments: '{"to":"user@example.com"}',
						status: 'awaiting_approval',
						startedAt: Date.now()
					}
				],
				pendingApprovals: [approvalFixture],
				onapprove,
				onreject: vi.fn(),
				oncancelall: vi.fn()
			});
			await fireEvent.click(screen.getByText('Allow once'));
			expect(onapprove).toHaveBeenCalledWith('apr-1', undefined);
		});

		it('calls onreject callback when Reject is clicked', async () => {
			const onreject = vi.fn();
			render(ChatMessage, {
				isStreaming: true,
				streamingContent: '',
				streamingToolCalls: [
					{
						index: 0,
						id: 'tc-0',
						name: 'personal::Gmail::send_email',
						arguments: '{"to":"user@example.com"}',
						status: 'awaiting_approval',
						startedAt: Date.now()
					}
				],
				pendingApprovals: [approvalFixture],
				onapprove: vi.fn(),
				onreject,
				oncancelall: vi.fn()
			});
			await fireEvent.click(screen.getByText('Decline'));
			expect(onreject).toHaveBeenCalledWith('apr-1');
		});

		it('calls oncancelall callback when Cancel all is clicked', async () => {
			const oncancelall = vi.fn();
			render(ChatMessage, {
				isStreaming: true,
				streamingContent: '',
				streamingToolCalls: [
					{
						index: 0,
						id: 'tc-0',
						name: 'personal::Gmail::send_email',
						arguments: '{"to":"user@example.com"}',
						status: 'awaiting_approval',
						startedAt: Date.now()
					}
				],
				pendingApprovals: [approvalFixture],
				onapprove: vi.fn(),
				onreject: vi.fn(),
				oncancelall
			});
			await fireEvent.click(screen.getByText('Details'));
			await fireEvent.click(screen.getByText('Cancel all'));
			expect(oncancelall).toHaveBeenCalledOnce();
		});
	});
});

it('activates only attributed assistant markers when sources arrive after text', async () => {
	const text = 'Source [1] and section [42].';
	const message = makeMessage({ content: text });
	const calls = [
		{
			index: 0,
			id: 'search',
			name: 'web_search',
			status: 'completed' as const,
			arguments: '{}',
			startedAt: 0,
			result: '[1] Example\nURL: https://example.com\nResult'
		}
	];
	const { container, rerender } = render(ChatMessage, {
		message,
		isStreaming: true,
		streamingContent: text,
		streamingToolCalls: []
	});
	expect(container.querySelector('.citation-marker')).toBeNull();
	await rerender({ message, isStreaming: true, streamingContent: text, streamingToolCalls: calls });
	expect(container.querySelector('.citation-marker')).toBeNull();
	expect(container.querySelector('.message-content')?.textContent).toContain(text);
	await rerender({ isStreaming: false, message: { ...message, toolCalls: calls } });
	expect(container.querySelectorAll('.citation-marker')).toHaveLength(1);
	expect(container.querySelector('[data-citation="1"]')).toBeTruthy();
	await rerender({ isStreaming: false, message: { ...message, role: 'user', toolCalls: calls } });
	expect(container.querySelector('.citation-marker')).toBeNull();
});
