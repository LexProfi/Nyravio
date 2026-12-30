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
	import { approvalStatus } from '#lib/personalToolServers/approvalApi.ts';
	import { eventStore } from '#lib/events/store.svelte.ts';
	import { tick, untrack } from 'svelte';
	import { displayParameter, presentApproval } from '#lib/chat/approval.ts';
	import Button from './Button.svelte';

	let {
		approval,
		queueSize = 1,
		onapprove,
		onreject,
		oncancelall
	}: {
		approval: ApprovalRequest;
		queueSize?: number;
		onapprove: (id: string, trust?: TrustLevel) => void;
		onreject: (id: string) => void;
		oncancelall: () => void;
	} = $props();

	const uid = $props.id();
	const view = $derived(presentApproval(approval));
	const durations = [
		{ value: 'ASK', label: 'Allow once', note: '' },
		{
			value: 'SESSION',
			label: 'Allow for this conversation',
			note: 'For this tool and connection, even with different inputs, for up to 24 hours. Only in this conversation. You can revoke access in Settings.'
		},
		{
			value: 'ALWAYS',
			label: 'Always allow',
			note: 'Allows future calls of this tool on this connection across conversations, even with different inputs. Policy may still require approval.'
		}
	] as const;
	let offset = $state(0);
	let now = $state(Date.now());
	let terminal = $state('');
	let limit = $state<TrustLevel>();
	const ceiling = $derived(limit ?? approval.trustCeiling);
	const options = $derived(
		durations.slice(
			0,
			!view.personal ? 1 : ceiling === 'ALWAYS' ? 3 : ceiling === 'SESSION' ? 2 : 1
		)
	);
	const seconds = $derived(
		approval.expiresAt === undefined
			? undefined
			: Math.max(0, Math.ceil((approval.expiresAt - now - offset) / 1000))
	);
	let refresh = $state<() => void>();
	$effect(() => {
		const { approvalId, expiresAt } = approval;
		terminal = '';
		limit = undefined;
		offset = 0;
		now = Date.now();
		if (!expiresAt) return;
		let revision = 0;
		async function sync() {
			const request = ++revision;
			const start = Date.now();
			const result = await approvalStatus(approvalId).catch(() => null);
			if (request !== revision) return;
			if (!result) {
				limit = 'ASK';
				choosing = false;
				choice = 'ASK';
				return;
			}
			now = Date.now();
			offset = result.serverTime - Math.round((start + now) / 2);
			terminal = result.state === 'PENDING' ? '' : result.state;
			limit = result.ceiling ?? 'ASK';
			if (terminal || limit === 'ASK') choosing = false;
			if (!options.some((o) => o.value === choice)) choice = 'ASK';
		}
		function invalidate() {
			limit = 'ASK';
			choosing = false;
			choice = 'ASK';
			void sync();
		}
		refresh = invalidate;
		const unsubscribe = untrack(() => eventStore.subscribe('tools.policy_changed', invalidate));
		const gap = untrack(() => eventStore.subscribe('system.gap', invalidate));
		void sync();
		window.addEventListener('focus', sync);
		const timer = setInterval(() => (now = Date.now()), 1000);
		return () => {
			revision++;
			refresh = undefined;
			unsubscribe();
			gap();
			clearInterval(timer);
			window.removeEventListener('focus', sync);
		};
	});
	$effect(() => {
		if (approval.decisionError) refresh?.();
	});
	// Mount already checks status. Only a subsequent connection needs another check.
	let awaitingConnection = false;
	$effect(() => {
		const connected = eventStore.connectionState === 'connected';
		if (connected && awaitingConnection) untrack(() => refresh?.());
		awaitingConnection = !connected;
	});
	let choice = $state<TrustLevel>('ASK');
	let choosing = $state(false);
	let override = $state<boolean>();
	let sending = $state(false);
	let panel: HTMLElement;
	let toggle = $state<HTMLButtonElement>();
	const busy = $derived(sending || approval.submitting || seconds === 0 || !!terminal);
	const expanded = $derived(override ?? (!view.summary && !view.rows));
	const question = $derived(view.summary?.question ?? 'Allow an external action?');
	const selected = $derived(options.find((o) => o.value === choice) ?? options[0]);

	$effect.pre(() => {
		void approval.approvalId;
		choice = 'ASK';
		choosing = false;
		override = undefined;
		sending = false;
	});

	function readable(value: string) {
		return value.replace(
			/[\u202a-\u202e\u2066-\u2069]/gu,
			(c) => '\\u' + c.charCodeAt(0).toString(16)
		);
	}

	async function decide(action: 'allow' | 'decline' | 'cancel') {
		if (busy) return;
		const id = approval.approvalId;
		const message = panel.closest('.chat-message');
		const focused = panel.contains(document.activeElement);
		if (focused) panel.focus({ preventScroll: true });
		sending = true;
		try {
			if (action === 'allow')
				await onapprove(id, view.personal && selected.value !== 'ASK' ? selected.value : undefined);
			else if (action === 'decline') await onreject(id);
			else await oncancelall();
		} finally {
			if (id === approval?.approvalId) sending = false;
			await tick();
			if (focused && message?.isConnected && document.activeElement === document.body)
				message.querySelector<HTMLElement>('.approval-panel')?.focus({ preventScroll: true });
		}
	}
</script>

{#snippet arrow(open: boolean)}
	<svg
		class:open
		aria-hidden="true"
		width="14"
		height="14"
		viewBox="0 0 16 16"
		fill="none"
		stroke="currentColor"
		stroke-width="1.6"><path d="m3 6 5 5 5-5" /></svg
	>
{/snippet}
<section
	bind:this={panel}
	class="approval-panel"
	tabindex="-1"
	aria-labelledby={uid + '-question'}
	aria-describedby={uid + '-source'}
	aria-busy={!!(sending || approval.submitting)}
>
	<div class="heading">
		<strong id={uid + '-question'}>{question}</strong>
		<span id={uid + '-source'}
			>{view.personal ? 'Personal service' : 'External service'}{#if view.service}
				· <bdi>{view.service}</bdi>{/if}</span
		>
		{#if seconds !== undefined}
			<span role="timer" aria-live="off"
				>{terminal === 'EXPIRED'
					? 'Approval expired'
					: terminal
						? 'Decision recorded'
						: seconds
							? 'Time to decide ' +
								Math.floor(seconds / 60) +
								':' +
								String(seconds % 60).padStart(2, '0')
							: 'Approval expired'}</span
			>
		{/if}
	</div>
	{#if view.summary}
		<div class="summary">
			{#each view.summary.fields as [label, value], i (label)}
				{#if i}
					·
				{/if}<span>{label}</span> <bdi>{value}</bdi>
			{/each}
		</div>
	{:else if view.rows}
		<div class="operation">Action <bdi>{view.action}</bdi></div>
		{#if view.rows.length}
			<dl>
				{#each view.rows as row (row.key)}
					<dt title={row.key}>{row.label}</dt>
					<dd>
						{#if Array.isArray(row.value)}
							{#if row.value.length}
								<ul>
									{#each row.value as item, i (i)}<li>
											<bdi>{displayParameter(item)}</bdi>
										</li>{/each}
								</ul>
							{:else}[]{/if}
						{:else}<bdi>{displayParameter(row.value)}</bdi>{/if}
					</dd>
				{/each}
			</dl>
		{/if}
	{:else}
		<div>Review the service and its inputs before allowing this action.</div>
	{/if}
	{#if expanded}
		<div class="details" id={uid + '-details'}>
			<div>Tool <bdi>{readable(approval.toolName)}</bdi></div>
			<div>Service <bdi>{readable(approval.serverName)}</bdi></div>
			{#if approval.toolDescription}<div>
					Service description <bdi>{readable(approval.toolDescription)}</bdi>
				</div>{/if}
			Arguments
			<pre>{readable(approval.arguments)}</pre>
		</div>
	{/if}
	{#if approval.decisionError}<div role="alert">{approval.decisionError}</div>{/if}
	{#if choice !== 'ASK' && !choosing}<div id={uid + '-note'}>{selected.note}</div>{/if}
	<div class="actions">
		<div class="grant" class:split={options.length > 1}>
			<Button
				size="sm"
				disabled={busy}
				aria-describedby={choice !== 'ASK' && !choosing ? uid + '-note' : undefined}
				onclick={() => decide('allow')}
				>{sending || approval.submitting ? 'Sending…' : selected.label}</Button
			>
			{#if options.length > 1}
				<button
					type="button"
					bind:this={toggle}
					class="duration"
					aria-label="Permission duration"
					aria-expanded={choosing}
					disabled={busy}
					onclick={async () => {
						choosing = !choosing;
						await tick();
						if (choosing) panel.querySelector<HTMLInputElement>('input:checked')?.focus();
					}}
					onkeydown={(e) => {
						if (e.key === 'Escape') choosing = false;
					}}>{@render arrow(choosing)}</button
				>
			{/if}
		</div>
		<Button size="sm" variant="secondary" disabled={busy} onclick={() => decide('decline')}
			>Decline</Button
		>

		<button type="button" disabled={busy} onclick={() => decide('cancel')}
			>Cancel all{queueSize > 1 ? ' (' + queueSize + ')' : ''}</button
		>
		<button
			type="button"
			class="more"
			aria-expanded={expanded}
			aria-controls={expanded ? uid + '-details' : undefined}
			onclick={() => (override = !expanded)}>Details {@render arrow(expanded)}</button
		>
	</div>
	{#if choosing}
		<div class="options" role="radiogroup" aria-label="Trust level">
			{#each options as option (option.value)}
				<label
					><input
						type="radio"
						name={uid}
						value={option.value}
						bind:group={choice}
						disabled={busy}
						onkeydown={(e) => {
							if (e.key === 'Escape') {
								choosing = false;
								toggle?.focus();
							}
						}}
						aria-label={option.label}
						aria-describedby={option.note ? uid + option.value : undefined}
					/>
					<span
						>{option.label}{#if option.note}<small id={uid + option.value}>{option.note}</small
							>{/if}</span
					></label
				>
			{/each}
		</div>
	{/if}
</section>

<style>
	.approval-panel {
		box-sizing: border-box;
		width: 100%;
		max-width: 38rem;
		min-width: 0;
		container-type: inline-size;
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		padding: 10px 12px;
		font-size: 13px;
		line-height: 1.4;
		color: var(--color-text-secondary);
		overflow-wrap: anywhere;
	}
	.heading,
	.actions,
	.grant,
	button,
	label {
		display: flex;
		align-items: center;
	}
	.heading,
	.actions {
		flex-wrap: wrap;
		gap: 2px 10px;
	}
	.heading {
		justify-content: space-between;
		font-size: 12px;
		margin-bottom: 2px;
	}
	strong,
	label,
	.summary bdi {
		color: var(--color-text-primary);
	}
	strong {
		font-size: 14px;
		font-weight: 600;
	}
	.operation bdi,
	dd {
		color: var(--color-text-primary);
		white-space: pre-wrap;
	}
	dl {
		display: grid;
		grid-template-columns: fit-content(38%) minmax(0, 1fr);
		gap: 2px 14px;
		margin: 4px 0 0;
	}
	dd,
	ul {
		margin: 0;
	}
	ul {
		display: flex;
		flex-wrap: wrap;
		gap: 0 14px;
		list-style: disc inside;
		padding: 0;
	}
	li {
		min-width: 0;
	}
	.summary bdi,
	.details bdi,
	pre {
		white-space: pre-wrap;
	}
	.details,
	.options {
		border-top: 1px solid var(--color-border-default);
		margin-top: 8px;
		padding-top: 6px;
	}
	.details bdi {
		color: var(--color-text-primary);
	}
	pre {
		font-size: 12px;
		margin: 2px 0;
		overflow-wrap: anywhere;
	}
	.actions {
		margin-top: 8px;
		gap: 4px 8px;
	}
	button {
		border: 0;
		background: transparent;
		font: inherit;
		color: inherit;
		cursor: pointer;
		padding: 0 3px;
		min-height: 34px;
		border-radius: var(--radius-md);
		gap: 3px;
	}
	button:enabled:hover {
		background: var(--color-state-hover-bg);
	}
	button:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}
	button:disabled {
		cursor: default;
		opacity: 0.6;
	}
	.more {
		margin-left: auto;
	}
	.open {
		transform: rotate(180deg);
	}
	.split :global(.btn) {
		border-radius: var(--radius-md) 0 0 var(--radius-md);
	}
	.duration {
		background: var(--color-accent);
		color: var(--color-accent-text);
		align-self: stretch;
		border-radius: 0 var(--radius-md) var(--radius-md) 0;
		border-left: 1px solid color-mix(in srgb, currentColor 35%, transparent);
		padding: 0 9px;
	}
	.duration:enabled:hover {
		background: var(--color-accent-hover);
	}
	label {
		cursor: pointer;
		gap: 8px;
		align-items: flex-start;
		padding: 5px 0;
	}
	input {
		accent-color: var(--color-accent);
		margin: 3px 0;
	}
	small {
		display: block;
		font-size: 12px;
		color: var(--color-text-secondary);
	}
	@container (max-width: 340px) {
		.actions {
			gap: 4px;
			font-size: 12px;
		}
		.actions :global(.btn) {
			padding-inline: 7px;
			font-size: 12px;
			white-space: normal;
		}
	}
	@media (pointer: coarse) {
		button,
		.actions :global(.btn) {
			min-height: 44px;
		}
		.duration {
			min-width: 40px;
			justify-content: center;
		}
	}
	@media (prefers-reduced-motion: no-preference) {
		.approval-panel {
			animation: appear 140ms ease-out;
		}
		@keyframes appear {
			from {
				opacity: 0;
				transform: translateY(3px);
			}
		}
	}
</style>
