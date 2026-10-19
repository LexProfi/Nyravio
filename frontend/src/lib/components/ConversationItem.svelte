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
	import type { ThreadSummary } from '#lib/chat/types.ts';

	let {
		thread,
		active = false,
		onclick
	}: {
		thread: ThreadSummary;
		active?: boolean;
		onclick: () => void;
	} = $props();

	const displayTitle = $derived(thread.title || 'New conversation');

	const relativeTime = $derived(formatRelative(thread.updatedAt));

	function formatRelative(isoString: string): string {
		const date = new Date(isoString);
		const now = new Date();
		const diffMs = now.getTime() - date.getTime();
		const diffMin = Math.floor(diffMs / 60000);

		if (diffMin < 1) return 'just now';
		if (diffMin < 60) return `${diffMin}m`;
		const diffHr = Math.floor(diffMin / 60);
		if (diffHr < 24) return `${diffHr}h`;
		const diffDays = Math.floor(diffHr / 24);
		if (diffDays < 7) return `${diffDays}d`;
		return date.toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
	}
</script>

<button
	type="button"
	class="conversation-item"
	class:active
	{onclick}
	aria-current={active ? 'page' : undefined}
>
	<span class="conv-title">{displayTitle}</span>
	<time class="conv-time" datetime={thread.updatedAt}>{relativeTime}</time>
</button>

<style>
	.conversation-item {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		width: 100%;
		padding: var(--space-2_5) var(--space-3);
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		text-align: left;
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	.conversation-item:hover {
		background: var(--color-state-hover-bg);
	}

	.conversation-item.active {
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-text);
	}

	.conversation-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.conv-title {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.conv-time {
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.active .conv-time {
		color: var(--color-accent-text);
		opacity: 0.7;
	}
</style>
