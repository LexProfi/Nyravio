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
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import type { AdminCatalogs } from '#lib/admin/catalogs.ts';
	import type { AdminModelResponse } from '#lib/admin/types.ts';
	import { connectionLabel } from '#lib/admin/connection-name.ts';
	import Button from '../Button.svelte';
	let { model, catalogs }: { model: AdminModelResponse; catalogs: AdminCatalogs } = $props();
	let target = $state(''),
		busy = $state(false);
	import ConfirmDialog from '../ConfirmDialog.svelte';
	let confirming = $state(false);
	const selected = $derived(
		catalogs.providers.items.find((c) => String(c.connectionIndex) === target)
	);
	async function move() {
		confirming = false;
		const p = selected;
		if (
			!p?.enabled ||
			busy ||
			!model.providerConnectionId ||
			!catalogs.valid() ||
			(p.allowedModels?.length && !p.allowedModels.includes(model.baseModelId))
		)
			return;
		busy = true;
		try {
			const updated = await adminApi.reassign(
				model.id,
				model.providerConnectionId,
				p.connectionIndex
			);
			if (!catalogs.valid()) return;
			catalogs.saveModel(updated);
			target = '';
			toast.success('Model reassigned');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Unable to change connection');
		} finally {
			busy = false;
		}
	}
</script>

<div class="assignment">
	<label
		>Reassign {model.displayName}{model.deleted ? ' (deleted)' : ''}
		<select class="form-input" bind:value={target} disabled={busy}>
			<option value="">Choose a connection</option>
			{#each catalogs.providers.items.filter((p) => p.enabled && String(p.connectionIndex) !== model.providerConnectionId && (!p.allowedModels?.length || p.allowedModels.includes(model.baseModelId))) as p (p.connectionIndex)}
				<option value={String(p.connectionIndex)}
					>{connectionLabel(p, catalogs.providers.items)}</option
				>
			{/each}
		</select></label
	>
	<Button size="sm" disabled={!selected?.enabled || busy} onclick={() => (confirming = true)}
		>Reassign</Button
	>
</div>
<ConfirmDialog
	open={confirming}
	title="Reassign model?"
	message={'Route future requests for ' +
		model.displayName +
		' to ' +
		(selected ? connectionLabel(selected, catalogs.providers.items) : 'an unavailable connection') +
		'?'}
	confirmLabel="Reassign"
	variant="primary"
	onconfirm={move}
	oncancel={() => (confirming = false)}
/>

<style>
	.assignment {
		display: flex;
		align-items: flex-end;
		gap: var(--space-2);
		flex-wrap: wrap;
		padding-block: var(--space-2);
		font-size: var(--font-size-sm);
	}

	select {
		display: block;
		margin-top: var(--space-1);
		border: 1px solid var(--color-border);
		border-radius: var(--radius-md);
		padding: var(--space-2);
		color: var(--color-text-primary);
		background: var(--color-surface-elevated);
		width: 100%;
		max-width: 100%;
	}
	label {
		flex: 1 1 14rem;
		min-width: 0;
		display: block;
		overflow-wrap: anywhere;
	}
</style>
