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
	import { resolve } from '$app/paths';
	import { page } from '$app/state';
	import { api } from '#lib/api/client.ts';
	import type { PageResponse } from '#lib/api/types.ts';
	import type { ProjectSummary } from '#lib/projects/types.ts';
	import Button from '#lib/components/Button.svelte';
	let archived = $state(false),
		index = $state(0);
	const pending = $derived(page.url.searchParams.get('view') === 'pending');
	const path = $derived(pending ? '/deletion-requests' : archived ? '/archived' : '');
	const list = $derived(
		api.get<PageResponse<ProjectSummary>>('/api/projects' + path + '?page=' + index + '&size=20')
	);
</script>

<div class="directory">
	<h1>{pending ? 'Project deletion requests' : 'Projects'}</h1>
	{#if pending}<p>
			Review the owner’s request in project settings. Permanent deletion cannot be undone.
		</p>
	{:else}<nav aria-label="Project status">
			{#each ['Active', 'Archived'] as label, i (label)}
				<Button
					size="sm"
					aria-pressed={archived === Boolean(i)}
					variant={archived === Boolean(i) ? 'primary' : 'secondary'}
					onclick={() => {
						archived = Boolean(i);
						index = 0;
					}}>{label}</Button
				>
			{/each}
		</nav>{/if}
	{#await list}<p role="status">Loading projects…</p>
	{:then data}
		{#each data.content as project (project.id)}
			<a href={resolve('/(app)/projects/[id]', { id: project.id })}
				>{project.name}{#if project.deletionRequested}<span>Deletion pending</span>{/if}</a
			>
		{:else}<p>{pending ? 'No pending requests.' : 'No projects here.'}</p>{/each}
		{#if data.totalPages > 1 || index > 0}<nav aria-label="Pages">
				<Button size="sm" disabled={index === 0} onclick={() => index--}>Previous</Button>{index +
					1} / {data.totalPages}<Button
					size="sm"
					disabled={index + 1 >= data.totalPages}
					onclick={() => index++}>Next</Button
				>
			</nav>{/if}
	{:catch}<p role="alert">Cannot load projects.</p>{/await}
</div>

<style>
	.directory {
		padding: var(--space-6);
		overflow: auto;
		width: 100%;
		max-width: 52rem;
		margin-inline: auto;
	}
	nav,
	a {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		flex-wrap: wrap;
		padding: var(--space-3) 0;
	}
	a {
		color: inherit;
		justify-content: space-between;
		overflow-wrap: anywhere;
		border-bottom: 1px solid var(--color-border-subtle);
	}
	p,
	span {
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
	}
</style>
