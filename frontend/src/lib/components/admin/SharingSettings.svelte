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
	async function save() {
		if (!policy || busy) return;
		busy = true;
		notice = '';
		try {
			apply(
				await api.put<SharingPolicy>('/api/admin/sharing', {
					shareEnabled: enabled,
					defaultHours: hours,
					revision: policy.revision
				})
			);
			notice = 'Sharing settings saved.';
		} catch {
			notice = 'Could not save. Check current settings and try again.';
			await load();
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
	<Button
		variant="primary"
		size="sm"
		disabled={busy || !Number.isInteger(hours) || hours < 1 || hours > 8760}
		onclick={save}>Save sharing settings</Button
	>
{/if}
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
