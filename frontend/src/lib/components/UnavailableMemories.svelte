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
	import { HttpError } from '#lib/api/types.ts';
	import { memoryChanged, observeMemory } from '#lib/memory/outcome.ts';
	import Button from './Button.svelte';
	const path = '/api/memory/facts/unavailable';
	type Review = { count: number; confirmation: string };
	let review = $state<Review>();
	let busy = $state(false);
	let confirming = $state(false);
	let retry = $state(false);
	let notice = $state('');
	async function load(message = '') {
		if (busy) return;
		busy = true;
		confirming = false;
		retry = false;
		notice = message;
		try {
			const next = await api.get<Review>(path);
			review = next.count > 0 && next.confirmation ? next : undefined;
		} catch {
			review = undefined;
			notice = 'Could not verify access to project memories.';
		} finally {
			busy = false;
		}
	}
	onMount(() => {
		void load();
		return observeMemory(() => {
			if (!retry) void load();
		});
	});
	async function forget() {
		if (!review || busy || !confirming) return;
		busy = true;
		try {
			await api.post(path + '/forget', { confirmation: review.confirmation });
		} catch (error) {
			busy = false;
			if (error instanceof HttpError && error.status === 409) {
				await load(
					'Memories or permissions changed, or confirmation expired. Review the current count.'
				);
			} else {
				retry = true;
				notice = 'Could not confirm removal. Retry the same request or refresh to check access.';
			}
			return;
		}
		busy = false;
		memoryChanged(false);
		await load();
	}
</script>

{#if review || notice}
	<section aria-label="Unavailable project memories">
		{#if review}
			<strong>Unavailable project memories</strong>
			<p>
				{review.count}
				{review.count === 1 ? 'memory' : 'memories'} from projects you can no longer access. These memories
				are not used while access is unavailable.
			</p>
		{/if}
		{#if notice}<p role="status">{notice}</p>{/if}
		{#if review && confirming}
			<p>
				Permanently forget {review.count === 1 ? 'this memory' : 'these memories'}? Your other
				memories will stay.
			</p>
			<div>
				<Button
					size="sm"
					variant="secondary"
					disabled={busy}
					onclick={() => (retry ? load() : (confirming = false))}
					>{retry ? 'Refresh' : 'Cancel'}</Button
				>
				<Button size="sm" variant="destructive" disabled={busy} onclick={forget}
					>{retry
						? 'Retry removal'
						: 'Forget ' + review.count + (review.count === 1 ? ' memory' : ' memories')}</Button
				>
			</div>
		{:else if review}
			<Button
				size="sm"
				variant="secondary"
				disabled={busy}
				onclick={() => {
					confirming = true;
					notice = '';
				}}>Forget all</Button
			>
		{:else}<Button size="sm" variant="secondary" disabled={busy} onclick={() => load()}
				>Refresh</Button
			>{/if}
	</section>
{/if}

<style>
	section {
		padding: var(--space-3) 0;
		border-bottom: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-sm);
	}
	p {
		margin: var(--space-2) 0;
		color: var(--color-text-secondary);
	}
	div {
		display: flex;
		gap: var(--space-2);
		flex-wrap: wrap;
	}
</style>
