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
	import GenerationMask from './GenerationMask.svelte';
	import type { ToolCallInfo } from '#lib/chat/types.ts';

	let {
		toolCalls = [],
		isStreaming = false
	}: { toolCalls?: ToolCallInfo[]; isStreaming?: boolean } = $props();

	const TOOL_LABELS: Record<string, string> = {
		web_search: 'Searching the web',
		code_execution: 'Running code',
		code_interpreter: 'Running code',
		file_search: 'Searching files',
		retrieval: 'Searching knowledge base',
		image_generation: 'Generating image'
	};

	const activeLabel = $derived.by(() => {
		const running = toolCalls.filter((tc) => tc.status === 'running' || tc.status === 'pending');
		if (running.length === 0) return null;
		const last = running[running.length - 1];
		const baseName = last.name?.replace(/^personal::/, '') ?? '';
		return TOOL_LABELS[baseName] ?? `Using ${baseName || 'tool'}`;
	});
</script>

{#if isStreaming && activeLabel === 'Generating image'}<GenerationMask
		compact
		label={activeLabel}
	/>{:else if isStreaming && activeLabel}
	<div class="status-indicator" role="status" aria-live="polite">
		<svg
			class="spinner-icon"
			width="14"
			height="14"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			aria-hidden="true"
		>
			<circle cx="12" cy="12" r="10" stroke-dasharray="31.4 31.4" stroke-linecap="round" />
		</svg>
		<span class="status-label">{activeLabel}...</span>
	</div>
{/if}

<style>
	.status-indicator {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1) 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		animation: fadeIn var(--duration-normal) var(--ease-out);
	}

	.spinner-icon {
		flex-shrink: 0;
		animation: spin 1s linear infinite;
	}

	.status-label {
		font-style: italic;
	}

	@keyframes spin {
		from {
			transform: rotate(0deg);
		}
		to {
			transform: rotate(360deg);
		}
	}

	@keyframes fadeIn {
		from {
			opacity: 0;
		}
		to {
			opacity: 1;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.spinner-icon {
			animation: none;
		}

		.status-indicator {
			animation: none;
		}
	}
</style>
