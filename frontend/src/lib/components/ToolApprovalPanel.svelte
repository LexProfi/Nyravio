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
	import type { ApprovalRequest, TrustLevel } from '#lib/personalToolServers/types.ts';
	import Button from './Button.svelte';

	let {
		approval,
		onapprove,
		onreject,
		oncancelall
	}: {
		approval: ApprovalRequest;
		onapprove: (approvalId: string, trustLevel?: TrustLevel) => void;
		onreject: (approvalId: string) => void;
		oncancelall: () => void;
	} = $props();

	let selectedTrust = $state<TrustLevel>('ASK');
	let submitting = $state(false);
	let argsExpanded = $state(false);

	const formattedArgs = $derived.by(() => {
		try {
			return JSON.stringify(JSON.parse(approval.arguments), null, 2);
		} catch {
			return approval.arguments;
		}
	});

	const argsLong = $derived(formattedArgs.length > 200);
	const displayName = $derived(
		approval.toolName.startsWith('personal::')
			? approval.toolName.slice('personal::'.length)
			: approval.toolName
	);

	async function handleApprove() {
		if (submitting) return;
		submitting = true;
		try {
			const trust = selectedTrust === 'ASK' ? undefined : selectedTrust;
			onapprove(approval.approvalId, trust);
		} finally {
			submitting = false;
		}
	}

	async function handleReject() {
		if (submitting) return;
		submitting = true;
		try {
			onreject(approval.approvalId);
		} finally {
			submitting = false;
		}
	}

	function handleKeydown(e: KeyboardEvent) {
		if (e.key === 'Enter' && (e.metaKey || e.ctrlKey)) {
			e.preventDefault();
			handleApprove();
		}
	}
</script>

<!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
<div
	class="approval-panel"
	role="region"
	aria-label="Tool approval required for {displayName}"
	onkeydown={handleKeydown}
>
	<div class="approval-header">
		<svg
			class="shield-icon"
			width="16"
			height="16"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
		</svg>
		<span class="approval-title">Approval required</span>
		{#if approval.isPersonal}
			<span class="personal-badge">Personal tool</span>
		{/if}
	</div>

	<div class="approval-details">
		<div class="detail-row">
			<span class="detail-key">Tool</span>
			<span class="detail-value tool-name-value">{displayName}</span>
		</div>
		<div class="detail-row">
			<span class="detail-key">Server</span>
			<span class="detail-value">{approval.serverName}</span>
		</div>
		{#if approval.toolDescription}
			<div class="detail-row">
				<span class="detail-key">Description</span>
				<span class="detail-value">{approval.toolDescription}</span>
			</div>
		{/if}
		{#if formattedArgs}
			<div class="detail-row detail-row-block">
				<span class="detail-key">
					Arguments
					{#if argsLong}
						<button
							type="button"
							class="expand-toggle"
							onclick={() => (argsExpanded = !argsExpanded)}
						>
							{argsExpanded ? 'Collapse' : 'Expand'}
						</button>
					{/if}
				</span>
				<pre class="args-block" class:collapsed={argsLong && !argsExpanded}>{formattedArgs}</pre>
			</div>
		{/if}
	</div>

	<div class="trust-selector" role="radiogroup" aria-label="Trust level">
		<label class="trust-option">
			<input
				type="radio"
				name="trust-{approval.approvalId}"
				value="ASK"
				bind:group={selectedTrust}
			/>
			<span class="trust-label">This time only</span>
		</label>
		<label class="trust-option">
			<input
				type="radio"
				name="trust-{approval.approvalId}"
				value="SESSION"
				bind:group={selectedTrust}
			/>
			<span class="trust-label">This conversation</span>
		</label>
		<label class="trust-option">
			<input
				type="radio"
				name="trust-{approval.approvalId}"
				value="ALWAYS"
				bind:group={selectedTrust}
			/>
			<span class="trust-label">Always allow</span>
		</label>
	</div>

	<div class="approval-actions">
		<Button variant="primary" size="sm" onclick={handleApprove} disabled={submitting}>
			Approve
		</Button>
		<Button variant="secondary" size="sm" onclick={handleReject} disabled={submitting}>
			Reject
		</Button>
		<button type="button" class="cancel-all-link" onclick={oncancelall} disabled={submitting}>
			Cancel all
		</button>
	</div>
</div>

<style>
	.approval-panel {
		border: 1px solid var(--color-feedback-warning-border, var(--color-border-default));
		border-radius: var(--radius-md);
		padding: var(--space-3);
		background: var(--color-feedback-warning-bg, var(--color-surface-sunken));
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.approval-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.shield-icon {
		color: var(--color-feedback-warning-fg, var(--color-text-secondary));
		flex-shrink: 0;
	}

	.approval-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.personal-badge {
		font-size: var(--font-size-xs);
		color: var(--color-accent);
		background: var(--color-accent-subtle-bg);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		font-weight: var(--font-weight-medium);
		flex-shrink: 0;
	}

	.approval-details {
		display: flex;
		flex-direction: column;
		gap: var(--space-1_5);
	}

	.detail-row {
		display: flex;
		align-items: baseline;
		gap: var(--space-2);
	}

	.detail-row-block {
		flex-direction: column;
		gap: var(--space-1);
	}

	.detail-key {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wide);
		flex-shrink: 0;
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.detail-value {
		font-size: var(--font-size-xs);
		color: var(--color-text-primary);
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.tool-name-value {
		font-family: var(--font-mono);
		font-weight: var(--font-weight-medium);
	}

	.expand-toggle {
		border: none;
		background: none;
		font-size: var(--font-size-xs);
		color: var(--color-accent);
		cursor: pointer;
		padding: 0;
		text-transform: none;
		letter-spacing: normal;
		font-weight: var(--font-weight-normal);
	}

	.expand-toggle:hover {
		text-decoration: underline;
	}

	.expand-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.args-block {
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
		line-height: var(--line-height-relaxed);
		color: var(--color-text-primary);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
		padding: var(--space-2);
		margin: 0;
		overflow-x: auto;
		white-space: pre-wrap;
		word-break: break-word;
	}

	.args-block.collapsed {
		max-height: 4.5rem;
		overflow: hidden;
		mask-image: linear-gradient(to bottom, black 60%, transparent 100%);
		-webkit-mask-image: linear-gradient(to bottom, black 60%, transparent 100%);
	}

	.trust-selector {
		display: flex;
		gap: var(--space-3);
		flex-wrap: wrap;
	}

	.trust-option {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		cursor: pointer;
	}

	.trust-option input[type='radio'] {
		accent-color: var(--color-accent);
		margin: 0;
	}

	.trust-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		white-space: nowrap;
	}

	.approval-actions {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.cancel-all-link {
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		cursor: pointer;
		padding: var(--space-1) var(--space-2);
		border-radius: var(--radius-sm);
		margin-left: auto;
	}

	.cancel-all-link:hover:not(:disabled) {
		color: var(--color-text-secondary);
		text-decoration: underline;
	}

	.cancel-all-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.cancel-all-link:disabled {
		color: var(--color-text-disabled);
		cursor: not-allowed;
	}

	@media (prefers-reduced-motion: reduce) {
		.args-block {
			mask-image: none;
			-webkit-mask-image: none;
		}
	}
</style>
