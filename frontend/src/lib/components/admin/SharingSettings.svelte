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
	import ConfirmDialog from '../ConfirmDialog.svelte';
	import { registerDraft } from '#lib/admin/drafts.ts';
	import { onMount } from 'svelte';
	import { api } from '#lib/api/client.ts';
	import type { SharingPolicy } from '#lib/chat/types.ts';
	import Button from '../Button.svelte';
	let policy = $state<SharingPolicy>();
	let enabled = $state(false);
	let hours = $state(168);
	let notice = $state('');
	let busy = $state(false);
	function apply(value: SharingPolicy) {
		policy = value;
		enabled = value.shareEnabled;
		hours = value.defaultHours;
	}
	async function load() {
		busy = true;
		try {
			apply(await api.get<SharingPolicy>('/api/admin/sharing'));
		} catch {
			notice = 'Sharing settings unavailable.';
		} finally {
			busy = false;
		}
	}
	onMount(() => {
		void load();
	});
	let confirming = $state(false);
	let review = $state<SharingPolicy>();
	const valid = $derived(Number.isInteger(hours) && hours >= 1 && hours <= 8760);
	const dirty = $derived(
		!!policy && (enabled !== policy.shareEnabled || hours !== policy.defaultHours || !!review)
	);
	registerDraft(
		() => dirty,
		() => save(),
		() => busy || confirming
	);
	async function save(confirmed = false) {
		const base = review ?? policy;
		if (!base || busy || !valid || !dirty) return;
		if (!confirmed && (review || (base.shareEnabled && !enabled))) {
			confirming = true;
			return;
		}
		confirming = false;
		busy = true;
		notice = '';
		try {
			apply(
				await api.put<SharingPolicy>('/api/admin/sharing', {
					shareEnabled: enabled,
					defaultHours: hours,
					revision: base.revision
				})
			);
			review = undefined;
			notice = 'Sharing settings saved.';
		} catch {
			notice = 'Save not confirmed. Your draft is preserved.';
			try {
				const latest = await api.get<SharingPolicy>('/api/admin/sharing');
				if (latest.revision !== base.revision) {
					if (latest.shareEnabled === enabled && latest.defaultHours === hours) {
						apply(latest);
						review = undefined;
						notice = 'Server settings match your draft.';
					} else {
						review = latest;
						notice =
							'Sharing settings changed. Review the server values before applying your draft.';
					}
				}
			} catch {
				notice += ' Could not refresh server values.';
			}
		} finally {
			busy = false;
		}
	}
</script>

{#if policy}
	<label><input type="checkbox" bind:checked={enabled} disabled={busy} /> Allow public links</label>
	<p>Disabling sharing revokes all current links. Turning it back on requires new publications.</p>
	{#if !policy.operatorEnabled}<p>Sharing is unavailable on this server.</p>{/if}
	<label
		>Default lifetime (hours) <input
			type="number"
			min="1"
			max="8760"
			step="1"
			placeholder="168"
			bind:value={hours}
			disabled={busy}
		/></label
	>
	<p>
		1–8760 whole hours. The initial default is 168 hours (7 days). Changes apply to future requests.
	</p>
	<Button variant="primary" size="sm" disabled={busy || !valid || !dirty} onclick={() => save()}
		>{busy ? 'Saving…' : review ? 'Review changes' : 'Save sharing settings'}</Button
	>
{/if}
{#if review}<p>
		Server settings · {review.shareEnabled ? 'Sharing on' : 'Sharing off'} · {review.defaultHours} hours
	</p>
	<Button
		size="sm"
		disabled={busy}
		onclick={() => {
			if (review) apply(review);
			review = undefined;
			notice = '';
		}}>Use server settings</Button
	>{/if}
{#if !policy && !busy}<Button size="sm" onclick={load}>Retry</Button>{/if}
<ConfirmDialog
	open={confirming}
	title={review ? 'Apply your draft?' : 'Disable public sharing?'}
	message={(review
		? 'Replace server settings (' +
			(review.shareEnabled ? 'on' : 'off') +
			', ' +
			review.defaultHours +
			' hours) with your draft (' +
			(enabled ? 'on' : 'off') +
			', ' +
			hours +
			' hours). '
		: '') +
		((review ?? policy)?.shareEnabled && !enabled
			? 'All current public links will be revoked. Turning sharing back on will not restore them.'
			: '')}
	confirmLabel={enabled ? 'Apply changes' : 'Disable sharing'}
	variant={enabled ? 'primary' : 'destructive'}
	onconfirm={() => save(true)}
	oncancel={() => (confirming = false)}
/>
<p role="status">{notice}</p>

<style>
	label {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		flex-wrap: wrap;
		font-size: var(--font-size-sm);
	}
	p {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: var(--space-2) 0 var(--space-3);
	}
	input[type='number'] {
		width: 7rem;
		padding: var(--space-2);
		border: 1px solid var(--color-border);
		border-radius: var(--radius-md);
		color: inherit;
		background: var(--color-surface-sunken);
	}
</style>
