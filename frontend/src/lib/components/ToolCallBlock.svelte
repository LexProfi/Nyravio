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
</script>

{#if toolCall.status === 'awaiting_approval'}
	{#if approval && onapprove && onreject && oncancelall}
		<ToolApprovalPanel {queueSize} {approval} {onapprove} {onreject} {oncancelall} />
	{:else}<small>Awaiting approval…</small>{/if}
{:else if imageResult}
	<GeneratedImageBlock
		images={imageResult.images}
		onregenerate={onregenerateprompt}
		oneditregenerate={oneditregenerateprompt}
	/>
{:else if toolCall.status === 'failed' || outcome?.failure}
	<small class="failure" role="alert"
		>{outcome?.failure ??
			(toolCall.error === 'Rejected by user'
				? 'Action declined.'
				: toolCall.error === 'Cancelled by user'
					? 'Action cancelled.'
					: 'An action could not be completed.')}</small
	>
{:else if outcome?.label === 'Clarification needed'}
	<small>Clarification needed</small>
{/if}

<style>
	.failure {
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
	}
</style>
