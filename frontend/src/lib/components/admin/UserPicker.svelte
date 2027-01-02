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
	import Button from '../Button.svelte';
	import { adminApi } from '#lib/admin/api.ts';
	import type { UserAdminPage } from '#lib/admin/types.ts';
	let { onselect }: { onselect: (id: string) => void } = $props();
	let query = $state(''),
		page = $state(0),
		results = $state<UserAdminPage>(),
		error = $state(false);
	$effect(() => {
		const q = query.trim(),
			index = page;
		let active = true;
		results = undefined;
		error = false;
		const timer = setTimeout(async () => {
			try {
				const data = await adminApi.listUsers({ query: q, page: index, size: 15 });
				if (active) results = data;
			} catch {
				if (active) error = true;
			}
		}, 180);
		return () => {
			active = false;
			clearTimeout(timer);
		};
	});
</script>

<div class="picker">
	<label
		>Search by name or email<input
			class="form-input"
			type="search"
			bind:value={query}
			oninput={() => {
				page = 0;
				onselect('');
			}}
		/></label
	>
	{#if error}<span role="alert">Unable to load users</span>
	{:else if results}
		<select aria-label="User" class="form-input" onchange={(e) => onselect(e.currentTarget.value)}>
			<option value="">{results.content.length ? 'Select a user' : 'No matching users'}</option>
			{#each results.content as user (user.id)}<option value={user.id}
					>{user.displayName} · {user.email}</option
				>{/each}
		</select>
		{#if results.totalElements > 15}<div class="pages">
				<Button
					size="sm"
					variant="ghost"
					type="button"
					disabled={!page}
					onclick={() => {
						page--;
						onselect('');
					}}>Previous</Button
				>
				<span>Page {page + 1} of {results.totalPages}</span><Button
					size="sm"
					variant="ghost"
					disabled={(page + 1) * 15 >= results.totalElements}
					onclick={() => {
						page++;
						onselect('');
					}}>Next</Button
				>
			</div>
		{/if}
	{:else}<span role="status">Loading users…</span>{/if}
</div>

<style>
	.picker {
		min-width: 0;
		width: 100%;
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
	}
	.pages {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-2);
		align-items: center;
		justify-content: flex-end;
		font-size: var(--font-size-xs);
	}

	input,
	select {
		display: block;
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border);
		border-radius: var(--radius-md);
		color: var(--color-text-primary);
		width: 100%;
		max-width: 100%;
		margin-block: var(--space-2);
	}
</style>
