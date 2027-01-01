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
	import { memoryOutcome } from '#lib/memory/outcome.ts';
	import type { ToolCallInfo } from '#lib/chat/types.ts';
	import type { ApprovalRequest, TrustLevel } from '#lib/personalToolServers/types.ts';
	import { GENERATE_IMAGE_TOOL, parseImageToolResult } from '#lib/imagegen/types.ts';
	import ToolApprovalPanel from './ToolApprovalPanel.svelte';
	import GeneratedImageBlock from './GeneratedImageBlock.svelte';

	let {
		toolCall,
		approval = undefined,
		queueSize = 1,
		onapprove = undefined,
		onreject = undefined,
		oncancelall = undefined,
		onregenerateprompt = undefined,
		oneditregenerateprompt = undefined
	}: {
		toolCall: ToolCallInfo;
		approval?: ApprovalRequest;
		queueSize?: number;
		onapprove?: (approvalId: string, trustLevel?: TrustLevel) => void;
		onreject?: (approvalId: string) => void;
		oncancelall?: () => void;
		onregenerateprompt?: (prompt: string) => void;
		oneditregenerateprompt?: (prompt: string) => void;
	} = $props();

	const outcome = $derived(memoryOutcome(toolCall));
	const imageResult = $derived(
		toolCall.name === GENERATE_IMAGE_TOOL && toolCall.result
			? parseImageToolResult(toolCall.result)
			: null
	);
	const imageFailure = $derived(
		/UNKNOWN:/.test(toolCall.error ?? toolCall.result ?? '')
			? 'Image outcome unknown. Charges may apply.'
			: /exceeds the local (download|file) limit/i.test(toolCall.error ?? toolCall.result ?? '')
				? 'Image exceeds the local size limit. Charges may apply.'
				: /could not be stored/i.test(toolCall.error ?? toolCall.result ?? '')
					? 'Image could not be saved. Charges may apply.'
					: /limit reached|exceeds the configured quota/i.test(
								toolCall.error ?? toolCall.result ?? ''
						  )
						? 'Image limit reached.'
						: 'Image unavailable.'
	);
</script>

{#if toolCall.status === 'awaiting_approval'}
	{#if approval && onapprove && onreject && oncancelall}
		<ToolApprovalPanel {queueSize} {approval} {onapprove} {onreject} {oncancelall} />
	{:else}<small>Awaiting approval…</small>{/if}
{:else if toolCall.name === GENERATE_IMAGE_TOOL && (imageResult || toolCall.status === 'pending' || toolCall.status === 'running')}
	{#if imageResult?.status === 'partial'}<small
			>Partial result · {imageResult.imageCount}
			{imageResult.imageCount === 1 ? 'image' : 'images'} returned.</small
		>{/if}
	<GeneratedImageBlock
		images={imageResult?.images ?? []}
		onregenerate={onregenerateprompt}
		oneditregenerate={oneditregenerateprompt}
	/>
{:else if toolCall.name === GENERATE_IMAGE_TOOL}
	<small class="failure" role="alert">{imageFailure}</small>
{:else if toolCall.status === 'failed' || outcome?.failure}
	<small class="failure" role="alert"
		>{outcome?.failure ?? 'An action could not be completed.'}</small
	>
{:else if outcome?.label === 'Clarification needed'}
	<small>Clarification needed</small>
{/if}

<style>
	.failure {
		display: block;
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
	}
</style>
