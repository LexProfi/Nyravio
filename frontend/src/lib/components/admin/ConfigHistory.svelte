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
	import { adminApi } from '#lib/admin/api.ts';
	import ConfirmDialog from '../ConfirmDialog.svelte';

	import Button from '../Button.svelte';
	import { toast } from 'svelte-sonner';
	let confirmation = $state<'reset' | 'replace'>();
	let {
		section,
		dirty,
		reload,
		saveReviewed,
		version
	}: {
		section: string;
		dirty: boolean;
		reload: () => Promise<void>;
		version: string;
		saveReviewed: (revision: string) => Promise<void>;
	} = $props();
	let entries = $state<Awaited<ReturnType<typeof adminApi.history>>>(),
		busy = $state(false);
	let review = $state<{ text: string; revision: string }>();
	$effect(() => {
		if (!dirty) review = undefined;
	});
	async function compare() {
		if (busy) return;
		busy = true;
		try {
			const current = await adminApi.getConfig(section);
			review = {
				text: JSON.stringify(current.value, null, 2),
				revision: current.version ?? 'absent'
			};
		} catch (error) {
			if (error && typeof error === 'object' && 'status' in error && error.status === 404)
				review = { text: 'No saved override', revision: 'absent' };
			else toast.error('Could not load saved settings');
		} finally {
			busy = false;
		}
	}

	async function applyReviewed() {
		if (busy || !review || !dirty) return;
		const { revision } = review;
		review = undefined;
		busy = true;
		try {
			await saveReviewed(revision);
		} finally {
			busy = false;
		}
	}

	async function perform(reset = false) {
		if (busy) return;
		if (reset && dirty) return;
		busy = true;
		try {
			if (reset) {
				await adminApi.resetConfig(section, version);
				await reload();
				toast.success('Server defaults restored');
				entries = undefined;
			} else entries = await adminApi.history(section);
		} catch (e) {
			toast.error(e instanceof Error ? e.message : 'Could not load configuration');
		} finally {
			busy = false;
		}
	}
</script>

<div class="history">
	<div class="actions">
		<Button
			size="sm"
			variant="ghost"
			disabled={busy}
			onclick={() => (entries ? (entries = undefined) : perform())}
			>{entries ? 'Hide history' : 'Change history'}</Button
		>
		{#if ['web_search', 'speech_to_text', 'image_generation', 'background-tasks', 'personal-memory'].includes(section) && version !== 'absent'}
			<Button
				size="sm"
				variant="ghost"
				disabled={busy || dirty}
				onclick={() => (confirmation = 'reset')}>Reset saved settings</Button
			>
		{/if}
		{#if dirty}
			<Button
				size="sm"
				variant="ghost"
				disabled={busy}
				onclick={() => (review ? (review = undefined) : compare())}
				>{review ? 'Hide saved settings' : 'Review saved settings'}</Button
			>
		{/if}
	</div>
	{#if dirty && review}
		<p>Saved snapshot. Review the differences and edit your draft before saving.</p>
		<pre>{review.text}</pre>
		{#if review.revision !== version}
			<Button size="sm" disabled={busy} onclick={() => (confirmation = 'replace')}
				>Save draft against reviewed version</Button
			>
		{/if}
	{/if}
	{#if entries}<div class="entries">
			{#each entries as item (item)}<p>
					{new Date(item.timestamp).toLocaleString()} · {item.action} · {item.actorName ??
						'Former or system account'}
				</p>{:else}<p>No recorded changes</p>{/each}
		</div>
	{/if}
</div>

<ConfirmDialog
	open={!!confirmation}
	title={confirmation === 'reset' ? 'Restore server defaults?' : 'Replace saved settings?'}
	message={confirmation === 'reset'
		? 'This removes the saved override for this section.'
		: 'This draft will replace the version you reviewed, including changes by other administrators.'}
	confirmLabel={confirmation === 'reset' ? 'Restore defaults' : 'Replace settings'}
	oncancel={() => (confirmation = undefined)}
	onconfirm={() => {
		const action = confirmation;
		confirmation = undefined;
		if (action === 'reset') void perform(true);
		else if (action === 'replace') void applyReviewed();
	}}
/>

<style>
	.history {
		min-width: 0;
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
	}
	.actions {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1);
		justify-content: flex-end;
	}
	.entries,
	pre {
		max-height: 15rem;
		overflow: auto;
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
		font-size: var(--font-size-xs);
		margin-block: var(--space-2);
	}
	.entries p {
		padding: var(--space-2) 0;
		margin: 0;
	}
	.entries p + p {
		border-top: 1px solid var(--color-border);
	}

	pre {
		white-space: pre-wrap;
		overflow-wrap: anywhere;
	}
</style>
