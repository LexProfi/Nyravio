<!--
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
 -->
<script lang="ts">
	import { errorStore } from '#lib/errors/store.svelte.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';

	let politeMessage = $state('');
	let assertiveMessage = $state('');

	let prevIsStreaming = false;
	let prevThinking = false;
	let prevToolCallCount = 0;
	let prevErrorMessage = '';
	let prevApprovalCount = 0;
	let prevActiveThreadId: string | null = null;

	$effect(() => {
		const streaming = chatStore.isStreaming;
		const thinking = chatStore.streamingThinking;
		const toolCalls = chatStore.streamingToolCalls.filter((call) => call.status !== 'pending');
		const error = chatStore.streamingError;
		const approvals = chatStore.pendingApprovals;
		const messages = chatStore.messages;
		const threadId = chatStore.activeThreadId;

		const switched = threadId !== prevActiveThreadId;
		const started = streaming && (!prevIsStreaming || switched);
		if (switched || started) {
			politeMessage = '';
			assertiveMessage = '';
			if (started) politeMessage = 'Assistant is responding';
			else if (threadId && messages.length > 0) {
				const title = chatStore.threads.find((t) => t.id === threadId)?.title ?? 'Untitled';
				politeMessage = `Conversation: ${title}. ${messages.length} messages.`;
			}
		}
		if (!switched && error) {
			politeMessage = '';
			if (error.message !== prevErrorMessage) assertiveMessage = `Error: ${error.message}`;
		} else if (!switched && !streaming && prevIsStreaming) {
			politeMessage = '';
			assertiveMessage = '';
			if (chatStore.streamStoppedByUser) assertiveMessage = 'Generation stopped';
			else if (errorStore.isRateLimited) assertiveMessage = 'Rate limit reached';
			else politeMessage = 'Response complete';
		} else if (streaming) {
			if (thinking && (!prevThinking || started)) politeMessage = 'Assistant is thinking';
			else if (!thinking && prevThinking && !started)
				politeMessage = 'Reasoning complete. Answer follows.';
			if (toolCalls.length > (started ? 0 : prevToolCallCount)) {
				const name = toolCalls.at(-1)?.name ?? 'tool';
				politeMessage = `Using ${name}`;
			}
			if (approvals.length > (started ? 0 : prevApprovalCount)) {
				const name = approvals.at(-1)?.toolName ?? 'tool';
				assertiveMessage = `Tool ${name} requires approval`;
			}
		}
		prevIsStreaming = streaming;
		prevThinking = Boolean(thinking);
		prevToolCallCount = toolCalls.length;
		prevErrorMessage = error?.message ?? '';
		prevApprovalCount = approvals.length;
		prevActiveThreadId = threadId;
	});
</script>

<div class="aria-announcer">
	<div role="status" aria-live="polite" aria-atomic="true" class="sr-only">
		{politeMessage}
	</div>
	<div role="alert" aria-live="assertive" aria-atomic="true" class="sr-only">
		{assertiveMessage}
	</div>
</div>

<style>
	.aria-announcer {
		position: absolute;
		width: 0;
		height: 0;
		overflow: hidden;
	}

	.sr-only {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		margin: -1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border-width: 0;
	}
</style>
