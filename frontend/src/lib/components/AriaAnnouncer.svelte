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
	import { chatStore } from '#lib/chat/store.svelte.ts';

	let politeMessage = $state('');
	let assertiveMessage = $state('');

	let prevIsStreaming = $state(false);
	let prevThinking = $state('');
	let prevToolCallCount = $state(0);
	let prevErrorMessage = $state('');

	$effect(() => {
		const streaming = chatStore.isStreaming;
		const thinking = chatStore.streamingThinking;
		const toolCalls = chatStore.streamingToolCalls;
		const error = chatStore.streamingError;

		if (streaming && !prevIsStreaming) {
			politeMessage = 'Assistant is responding';
		} else if (!streaming && prevIsStreaming) {
			politeMessage = 'Response complete';
		}

		if (thinking && !prevThinking) {
			politeMessage = 'Assistant is thinking';
		}

		if (toolCalls.length > prevToolCallCount) {
			const latest = toolCalls[toolCalls.length - 1];
			const name = latest?.name ?? 'tool';
			politeMessage = `Using ${name}`;
		}

		if (error && error.message !== prevErrorMessage) {
			assertiveMessage = `Error: ${error.message}`;
		}

		prevIsStreaming = streaming;
		prevThinking = thinking;
		prevToolCallCount = toolCalls.length;
		prevErrorMessage = error?.message ?? '';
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
