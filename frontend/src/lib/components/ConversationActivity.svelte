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
	import Spinner from './Spinner.svelte';
	import type { ConversationActivity } from '#lib/chat/store.svelte.ts';
	let { state }: { state: ConversationActivity } = $props();
	const labels = {
		approval: 'Approval required',
		running: 'Generating response',
		error: 'Generation failed',
		unread: 'Unread response'
	};
</script>

{#if state}
	<span
		class="conversation-activity"
		data-activity={state}
		role="img"
		aria-label={labels[state]}
		title={labels[state]}
	>
		{#if state === 'running'}<span aria-hidden="true"><Spinner size="xs" /></span>
		{:else if state === 'unread'}<span class="dot"></span>
		{:else}
			<svg
				width="14"
				height="14"
				viewBox="0 0 16 16"
				stroke="currentColor"
				stroke-width="1.5"
				stroke-linecap="round"
				fill="none"
				aria-hidden="true"
			>
				{#if state === 'approval'}<path d="M8 1.5 15 14H1Z" />{:else}<circle
						cx="8"
						cy="8"
						r="6.5"
					/>{/if}
				<path d="M8 6v2.5M8 11v.1" />
			</svg>
		{/if}
	</span>
{/if}

<style>
	.conversation-activity {
		flex: none;
		display: grid;
		place-items: center;
		width: 14px;
		height: 14px;
		color: var(--color-accent);
		line-height: 0;
	}
	.dot {
		width: 7px;
		height: 7px;
		border-radius: 50%;
		background: currentColor;
	}
	[data-activity='approval'] {
		color: var(--color-feedback-warning-fg);
	}
	[data-activity='error'] {
		color: var(--color-feedback-error-fg);
	}
</style>
