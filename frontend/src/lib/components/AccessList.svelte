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
	import { api } from '#lib/api/client.ts';
	import { deleteFact } from '#lib/memory/api.ts';
	import type { PageResponse } from '#lib/api/types.ts';
	import Button from './Button.svelte';
	let { collection }: { collection?: string } = $props();
	type Grant = { id: string; name: string; archived: boolean };
	type Fact = { id: string; version: number; createdAt: string };
	let rows = $state<(Grant | Fact)[]>([]);
	let busy = $state(false),
		error = $state(false),
		index = $state(0),
		pages = $state(0);
	async function load(n: number) {
		busy = true;
		error = false;
		try {
			const path = collection
				? '/api/corpora/' + encodeURIComponent(collection) + '/project-access'
				: '/api/memory/facts/unavailable';
			const result = await api.get<PageResponse<Grant | Fact>>(path + '?page=' + n + '&size=10');
			if (n > 0 && result.content.length === 0) {
				await load(n - 1);
				return;
			}
			rows = result.content;
			pages = result.totalPages;
			index = n;
		} catch {
			rows = [];
			error = true;
		} finally {
			busy = false;
		}
	}
	async function remove(row: Grant | Fact) {
		if (busy) return;
		if ('version' in row && !window.confirm('Forget this personal memory permanently?')) return;
		busy = true;
		try {
			if ('version' in row) await deleteFact(row.id, row.version);
			else if (collection)
				await api.delete(
					'/api/projects/' +
						encodeURIComponent(row.id) +
						'/corpus-bindings/' +
						encodeURIComponent(collection) +
						'/project-use'
				);
			await load(index);
		} catch {
			error = true;
		} finally {
			busy = false;
		}
	}
</script>

<details
	ontoggle={(e) => {
		if (e.currentTarget.open && !busy) void load(0);
	}}
>
	<summary>{collection ? 'Project access' : 'Unavailable project memories'}</summary>
	<p>
		{collection
			? 'These projects have permission to search current and future documents. You can revoke permission even while access is paused.'
			: 'Your memories from projects you cannot access. Only the creation date is shown. Forgetting a memory is permanent.'}
	</p>
	{#if busy}<p role="status">Updating…</p>
	{:else if error}<p role="alert">
			Could not update this list. <Button size="sm" variant="secondary" onclick={() => load(index)}
				>Reload</Button
			>
		</p>
	{:else}
		{#each rows as row (row.id)}
			<div>
				<span
					>{#if 'version' in row}Memory · {new Date(
							row.createdAt
						).toLocaleString()}{:else}{row.name}{row.archived ? ' · Archived' : ''}{/if}</span
				>
				<Button variant="secondary" size="sm" onclick={() => remove(row)}
					>{collection ? 'Revoke access' : 'Forget'}</Button
				>
			</div>
		{:else}<p>{collection ? 'No project permissions.' : 'No unavailable memories.'}</p>{/each}
		{#if pages > 1}<div>
				<Button size="sm" disabled={index === 0} onclick={() => load(index - 1)}>Previous</Button
				>{index + 1} / {pages}<Button
					size="sm"
					disabled={index + 1 >= pages}
					onclick={() => load(index + 1)}>Next</Button
				>
			</div>{/if}
	{/if}
</details>

<style>
	details {
		padding: var(--space-3) 0;
		border-bottom: 1px solid var(--color-border-subtle);
		font-size: var(--font-size-sm);
		max-height: 45vh;
		overflow: auto;
		flex-shrink: 0;
	}
	summary {
		cursor: pointer;
		font-weight: 500;
	}
	p {
		color: var(--color-text-secondary);
		margin: var(--space-2) 0;
	}
	div {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-2);
		flex-wrap: wrap;
		padding: var(--space-2) 0;
	}
	span {
		overflow-wrap: anywhere;
	}
</style>
